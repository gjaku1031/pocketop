package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.guest.TarBuilder;
import io.github.gjaku1031.pocketop.notice.DeckRequest;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.TestNotices;
import io.github.gjaku1031.pocketop.notice.UnlockSkip;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** 확장을 까는 차례 (규격 5.1): 사람이 허용하기 전에는 게스트에 아무것도 하지 않는다 */
@Timeout(30)
class ExtensionsTest {
    @TempDir Path dir;
    private FakeExtensionPort port;
    private final Notices notices = TestNotices.make();
    private Extensions extensions;

    @BeforeEach void make() {
        port = new FakeExtensionPort(dir.toFile());
        extensions = new Extensions(port, notices);
    }

    private CompletableFuture<Extensions.Result> start() { return CompletableFuture.supplyAsync(() -> extensions.install(FakeExtensionPort.example(), Origin.FILE)); }

    private static Extensions.Result get(CompletableFuture<Extensions.Result> f) throws Exception { return f.get(20, TimeUnit.SECONDS); }

    private void allow() throws InterruptedException {
        UnlockSkip skip = new UnlockSkip(true);
        skip.set(true);
        assertEquals(Notices.Allow.DONE, notices.allow(TestNotices.first(notices).id(), TestNotices.locked(skip)));
    }

    private void until(java.util.function.BooleanSupplier b) throws InterruptedException { while (!b.getAsBoolean()) Thread.sleep(2); }

    private void nothingLeft() {
        assertFalse(extensions.busy());
        assertFalse(port.work().exists(), "풀어 둔 묶음이 남음");
        assertEquals(0, port.awake);
        assertTrue(notices.waiting().isEmpty());
    }

    @Test void 허용한_뒤에만_그_묶음을_깐다() throws Exception {
        CompletableFuture<Extensions.Result> f = start();
        DeckRequest asked = TestNotices.first(notices).request();
        assertEquals(DeckRequest.Kind.APPROVE, asked.kind());
        assertFalse(asked.list().groups().isEmpty());
        assertEquals(List.of("check"), port.commands(), "묻는 동안 게스트는 그대로");
        assertTrue(extensions.busy());
        String digest = Bundle.open(new File(port.work(), "bundle")).digest();
        allow();
        Extensions.Result r = get(f);
        assertTrue(r.installed(), r.title());
        assertEquals(List.of("check", "install"), port.commands());
        assertEquals(List.of("--digest", digest), port.calls.get(1).subList(2, 4));
        nothingLeft();
    }

    @Test void 거절하면_깔지_않는다() throws Exception {
        CompletableFuture<Extensions.Result> f = start();
        notices.deny(TestNotices.first(notices).id());
        assertEquals("확장을 설치하지 못했어요: 허용하지 않았어요", get(f).title());
        assertEquals(List.of("check"), port.commands());
        nothingLeft();
    }

    @Test void 화면_잠금이_없는_폰에서는_거절이고_까닭을_알린다() throws Exception {
        UnlockSkip skip = new UnlockSkip(true);
        skip.set(true);
        CompletableFuture<Extensions.Result> f = start();
        assertEquals(Notices.Allow.NO_LOCK, notices.allow(TestNotices.first(notices).id(), new Notices.Gate() {
            @Override public boolean skip() { return skip.on(); }
            @Override public boolean secure() { return false; }
            @Override public void unlock(DeckRequest r, Runnable ok) { ok.run(); }
        }));
        assertTrue(get(f).title().contains("화면 잠금을 설정해야"), get(f).title());
        assertEquals(List.of("check"), port.commands());
    }

    @Test void 안_되는_것은_묻기_전에_거절한다() throws Exception {
        port.phone.ubuntu = Fit.Ubuntu.NONE;
        assertEquals("확장을 설치하지 못했어요: 우분투가 필요해요", get(start()).title());
        port.phone.ubuntu = Fit.Ubuntu.BASE;
        port.other = "백업";
        assertEquals("확장을 설치하지 못했어요: 백업 중이에요. 끝난 뒤에 다시 해 주세요", get(start()).title());
        port.other = null;
        assertEquals("확장을 설치하지 못했어요: 확장에 오류가 있어요",
                extensions.install(FakeExtensionPort.archive(new TarBuilder().file("extension.json", 0644, "{}")), Origin.FILE).title());
        assertEquals(List.of(), port.commands(), "엔진에 닿지 않는다");
        port.engine.put("check", "echo '{\"ok\": false, \"error\": {\"code\": \"already-installed\", \"version\": \"0.9.0\"}, \"notes\": []}'; exit 2");
        assertEquals("확장을 설치하지 못했어요: 이미 설치돼 있어요 (0.9.0)", get(start()).title());
        assertEquals(List.of("check"), port.commands());
        nothingLeft();
    }

    @Test void 한_번에_하나다() throws Exception {
        CompletableFuture<Extensions.Result> f = start();
        long id = TestNotices.first(notices).id();
        assertTrue(get(start()).title().contains("다른 확장 일이"));
        assertTrue(extensions.recover().isEmpty());
        assertTrue(extensions.busy());
        notices.deny(id);
        get(f);
        nothingLeft();
    }

    @Test void 묻는_동안_그만두면_확인창을_거둔다() throws Exception {
        assertFalse(extensions.cancel());
        CompletableFuture<Extensions.Result> f = start();
        TestNotices.first(notices);
        assertTrue(extensions.cancel());
        assertEquals("확장을 설치하지 못했어요: 그만뒀어요", get(f).title());
        assertEquals(List.of("check"), port.commands());
        nothingLeft();
        CompletableFuture<Extensions.Result> again = start();   // 그만둔 것이 다음 설치에 남지 않는다
        allow();
        assertTrue(get(again).installed());
    }

    @Test void 겹침을_보는_동안_그만두면_묻지_않고_그만뒀다고_한다() throws Exception {
        File started = dir.resolve("started").toFile();
        port.engine.put("check", "touch '" + started + "'; while :; do sleep 0.05; done");
        CompletableFuture<Extensions.Result> f = start();
        until(started::exists);
        assertTrue(extensions.cancel());
        assertEquals("확장을 설치하지 못했어요: 그만뒀어요", get(f).title());
        assertEquals(List.of("check"), port.commands());
        nothingLeft();
    }

    /** 그만두기는 SIGTERM 이고, 엔진이 되돌린 뒤에 한 답을 잃지 않는다 */
    @Test void 까는_동안_그만두면_엔진의_답을_기다린다() throws Exception {
        File started = dir.resolve("started").toFile();
        port.engine.put("install", "trap 'sleep 0.3; echo \"{\\\"ok\\\": false, \\\"error\\\": {\\\"code\\\": \\\"cancelled\\\"}, \\\"notes\\\": [{\\\"code\\\": \\\"undeclared-left\\\", \\\"path\\\": \\\"/home/ubuntu/left\\\"}]}\"; exit 1' TERM; touch '"
                + started + "'; while :; do sleep 0.05; done");
        CompletableFuture<Extensions.Result> f = start();
        allow();
        until(started::exists);
        assertTrue(extensions.cancel());
        Extensions.Result r = get(f);
        assertEquals("확장을 설치하지 못했어요: 그만뒀어요", r.title());
        assertEquals(List.of("우분투를 설치 전으로 되돌렸어요", "남긴 파일: /home/ubuntu/left"), r.lines());
        assertEquals(List.of("check", "install"), port.commands());
        nothingLeft();
    }

    @Test void 엔진이_답_없이_죽으면_바로_되돌린다() throws Exception {
        port.engine.put("install", "kill -9 $$");
        port.engine.put("recover", "echo '{\"ok\": true, \"result\": {\"recovered\": [{\"id\": \"a.b\", \"version\": \"1.0.0\", \"was\": \"installing\", \"now\": \"rolled-back\", \"notes\": []}]}}'");
        CompletableFuture<Extensions.Result> f = start();
        allow();
        Extensions.Result r = get(f);
        assertFalse(r.installed());
        assertEquals(List.of("check", "install", "recover"), port.commands());
        assertEquals(List.of("설치가 끊겨 설치 전으로 되돌렸어요: a.b 1.0.0"), r.lines());
        port.engine.put("recover", "kill -9 $$");
        f = start();
        allow();
        assertEquals(List.of("하다 만 설치가 남아 있어요. 다음에 Pocketop 을 켤 때 되돌려요"), get(f).lines());
    }

    @Test void 켤_때_하다_만_것이_있을_때만_엔진을_부른다() throws Exception {
        Path records = dir.resolve("home/.local/state/pocketop/engine/records");
        assertTrue(extensions.recover().isEmpty());
        Files.createDirectories(records);
        Files.writeString(records.resolve("a.b.json"), "{\"state\": \"installed\"}");
        Files.writeString(records.resolve("a.c.json"), "{\"state\": \"half-updated\"}");   // 더 새 엔진의 것
        Files.writeString(records.resolve("a.d.json"), "{");
        assertTrue(extensions.recover().isEmpty());
        assertEquals(List.of(), port.commands());
        Files.writeString(records.resolve("a.e.json"), "{\"state\": \"installing\"}");
        port.engine.put("recover", "echo '{\"ok\": true, \"result\": {\"recovered\": [{\"id\": \"a.e\", \"version\": \"1.0.0\", \"was\": \"installing\", \"now\": \"rolled-back\", \"notes\": []}]}}'");
        extensions.recoverAndTell();
        assertEquals(List.of("recover"), port.commands());
        assertEquals("설치가 끊겨 설치 전으로 되돌렸어요: a.e 1.0.0", TestNotices.first(notices).request().body());
    }
}
