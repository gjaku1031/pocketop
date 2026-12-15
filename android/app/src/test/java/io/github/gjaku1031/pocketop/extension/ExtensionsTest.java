package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.catalog.Catalog;
import io.github.gjaku1031.pocketop.catalog.TestCatalog;
import io.github.gjaku1031.pocketop.guest.TarBuilder;
import io.github.gjaku1031.pocketop.notice.PocketopRequest;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

    private CompletableFuture<Extensions.Result> start() { return start(FakeExtensionPort.offer()); }

    /** 의존은 list 에서 찾는다 */
    private CompletableFuture<Extensions.Result> start(Offer offer) {
        return CompletableFuture.supplyAsync(() -> extensions.install(offer, optional, (id, from) -> list.get(id)));
    }

    private final Map<String, Offer> list = new HashMap<>();
    private Set<String> optional = Set.of();

    /** 의존을 적은 manifest: "b ^1.0.0" */
    private static Map<String, Object> manifest(String id, String version, String... depends) {
        Map<String, Object> m = FakeExtensionPort.manifest(id, version);
        List<Object> all = new ArrayList<>();
        for (String d : depends) all.add(Examples.object("id", d.split(" ")[0], "version", d.split(" ", 2)[1]));
        if (!all.isEmpty()) m.put("depends", all);
        return m;
    }

    private static Offer official(Map<String, Object> json) { return FakeExtensionPort.offer(json, FakeExtensionPort.OFFICIAL); }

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
        PocketopRequest asked = TestNotices.first(notices).request();
        assertEquals(PocketopRequest.Kind.APPROVE, asked.kind());
        assertFalse(asked.list().groups().isEmpty());
        assertEquals(List.of("check"), port.commands(), "묻는 동안 게스트는 그대로");
        assertTrue(extensions.busy());
        String digest = Bundle.open(new File(port.work(), "bundle-0")).digest();
        allow();
        Extensions.Result r = get(f);
        assertTrue(r.done(), r.title());
        assertEquals(List.of("check", "install"), port.commands());
        assertEquals(List.of("--digest", digest), port.calls.get(1).subList(2, 4));
        nothingLeft();
    }

    /** 서명된 목록 → 받은 묶음의 해시 → 확인창 → 엔진까지 한 해시로 이어진다 */
    /** 화면이 꺼져도 받기가 끊기지 않고, 답이 없으면 제때 끝난다 */
    @Test void 받는_동안에도_깨워_둔다() throws Exception {
        List<Integer> awake = new ArrayList<>();
        Offer.Archive archive = FakeExtensionPort.example();
        CompletableFuture<Extensions.Result> f = start(Offer.file(() -> { awake.add(port.awake); return archive.open(); }));
        TestNotices.first(notices);
        assertEquals(1, port.awake);
        allow();
        assertTrue(get(f).done());
        assertEquals(List.of(1), awake);
        assertEquals(0, port.awake);
    }

    @Test void 다른_목록의_항목으로는_깔_수_없다() throws Exception {
        TestCatalog list = new TestCatalog().official(manifest("ssh", "1.0.0"), "https://github.com/example/pocketop", "", "a".repeat(40), "b".repeat(64));
        Catalog.View old = list.received(dir.resolve("a").toFile()), now = list.received(dir.resolve("b").toFile());
        new CatalogOffers(now, now.official().get(0), e -> null);
        assertThrows(IllegalArgumentException.class, () -> new CatalogOffers(now, old.official().get(0), e -> null));
    }

    @Test void 목록에서_고르면_목록의_해시가_엔진까지_간다() throws Exception {
        Map<String, Object> ssh = manifest("ssh", "1.0.0", "chips ^1.0.0"), chips = manifest("chips", "1.0.0"), note = manifest("alice.note", "1.0.0", "chips ^1.0.0");
        String home = "https://github.com/example/pocketop", alice = "https://github.com/alice/note", commit = "a".repeat(40);
        Map<String, Offer.Archive> repositories = new HashMap<>(Map.of("ssh", FakeExtensionPort.archive(ssh), "chips", FakeExtensionPort.archive(chips), "alice.note", FakeExtensionPort.archive(note)));
        String s = FakeExtensionPort.digest(repositories.get("ssh")), c = FakeExtensionPort.digest(repositories.get("chips")), n = FakeExtensionPort.digest(repositories.get("alice.note"));
        Catalog.View v = new TestCatalog().official(ssh, home, "", commit, s).official(chips, home, "", commit, c).community(note, alice, "", commit, n).received(dir.resolve("lists").toFile());
        CatalogOffers.Repositories source = e -> repositories.get(e.id).open();

        CompletableFuture<Extensions.Result> f = CompletableFuture.supplyAsync(() -> extensions.install(new CatalogOffers(v, v.official().get(0), source), Set.of()));
        assertFalse(TestNotices.first(notices).request().body().contains("확인 안 됨"));
        allow();
        assertTrue(get(f).done());
        List<String> args = port.calls.get(1);
        assertEquals(List.of("--digest", c, "--origin", "official", "--auto"), args.subList(2, 7), "의존이 먼저다");
        assertEquals(List.of("--digest", s, "--origin", "official"), args.subList(8, 12));

        port.calls.clear();
        f = CompletableFuture.supplyAsync(() -> extensions.install(new CatalogOffers(v, v.community().get(0), source), Set.of()));
        assertTrue(TestNotices.first(notices).request().body().contains("확인 안 됨"));
        allow();
        assertTrue(get(f).done());
        assertEquals(List.of("--digest", n, "--origin", alice), port.calls.get(1).subList(8, 12));

        // 저장소가 목록의 것이 아닌 묶음을 준다: 고른 것이든 의존이든 묻지도 않고 엔진에도 닿지 않는다
        port.calls.clear();
        repositories.put("chips", FakeExtensionPort.archive(manifest("chips", "1.0.0", "evil *")));
        f = CompletableFuture.supplyAsync(() -> extensions.install(new CatalogOffers(v, v.official().get(0), source), Set.of()));
        assertEquals("확장을 설치하지 못했어요: 함께 설치할 chips: 받은 확장이 목록의 것과 달라서 버렸어요", get(f).title());
        f = CompletableFuture.supplyAsync(() -> extensions.install(new CatalogOffers(v, v.official().get(1), source), Set.of()));
        assertEquals("확장을 설치하지 못했어요: 받은 확장이 목록의 것과 달라서 버렸어요", get(f).title());
        assertEquals(List.of(), port.commands());
        nothingLeft();
    }

    @Test void 받는_동안_그만두면_그만뒀다고_한다() throws Exception {
        Offer whole = official(manifest("aa", "1.0.0"));
        Offer.Archive archive = FakeExtensionPort.archive(manifest("aa", "1.0.0"));
        CompletableFuture<Extensions.Result> f = start(Offer.file(() -> {
            assertTrue(extensions.cancel());
            return archive.open();
        }));
        assertEquals("확장을 설치하지 못했어요: 그만뒀어요", get(f).title());
        assertEquals(List.of(), port.commands());
        nothingLeft();
        f = start(whole);
        allow();
        assertTrue(get(f).done());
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
            @Override public void unlock(PocketopRequest r, Runnable ok) { ok.run(); }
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
                get(start(Offer.file(FakeExtensionPort.archive(new TarBuilder().file("x/extension.json", 0644, "{}"))))).title());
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
        assertTrue(get(again).done());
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
        assertFalse(r.done());
        assertEquals(List.of("check", "install", "recover"), port.commands());
        assertEquals(List.of("설치가 끊겨 설치 전으로 되돌렸어요: a.b 1.0.0"), r.lines());
        port.engine.put("recover", "kill -9 $$");
        f = start();
        allow();
        assertEquals(List.of("하다 만 일이 남아 있어요. 다음에 Pocketop 을 켤 때 정리해요"), get(f).lines());
    }

    @Test void 켤_때_하다_만_것이_있을_때만_엔진을_부른다() throws Exception {
        Path records = port.guestHome().toPath().resolve(".local/state/pocketop/engine/records");
        assertTrue(extensions.recover().isEmpty());
        port.installed(manifest("a.b", "1.0.0"), "file");
        port.record(manifest("a.c", "1.0.0"), "file", "half-updated");   // 더 새 엔진의 것
        Files.writeString(records.resolve("a.d.json"), "{");
        assertTrue(extensions.recover().isEmpty());
        assertEquals(List.of(), port.commands());
        port.record(manifest("a.e", "1.0.0"), "file", "installing");
        port.engine.put("recover", "echo '{\"ok\": true, \"result\": {\"recovered\": [{\"id\": \"a.e\", \"version\": \"1.0.0\", \"was\": \"installing\", \"now\": \"rolled-back\", \"notes\": []}]}}'");
        extensions.recoverAndTell();
        assertEquals(List.of("recover"), port.commands());
        assertEquals("설치가 끊겨 설치 전으로 되돌렸어요: a.e 1.0.0", TestNotices.first(notices).request().body());
    }

    @Test void 우분투_일이_도는_동안은_미루고_끝난_뒤에_되돌린다() {
        port.record(manifest("a.b", "1.0.0"), "file", "installing");
        port.other = "우분투 설치";
        extensions.recoverAndTell();
        assertEquals(List.of(), port.commands());
        port.other = null;
        extensions.recoverAndTell();
        assertEquals(List.of("recover"), port.commands());
    }

    @Test void 디버그도_우분투_일이_도는_동안은_엔진을_부르지_않는다() throws Exception {
        port.other = "백업";
        for (String command : List.of("recover", "list", "plan a.b")) {
            CompletableFuture<String> answer = new CompletableFuture<>();
            extensions.debug(command, path -> null, answer::complete);
            assertEquals("백업 중이에요. 끝난 뒤에 다시 해 주세요", answer.get(10, java.util.concurrent.TimeUnit.SECONDS), command);
        }
        assertEquals(List.of(), port.commands());
        assertFalse(extensions.busy());
    }

    @Test void 여럿을_다루던_장부만_남아도_끝낸다() throws Exception {
        port.installed(manifest("a.b", "1.0.0"), "file");
        Path engine = port.guestHome().toPath().resolve(".local/state/pocketop/engine");
        for (String ledger : List.of("commit.json", "removal.json")) {
            Files.writeString(engine.resolve(ledger), "{}");
            port.calls.clear();
            extensions.recover();
            assertEquals(List.of("recover"), port.commands(), ledger);
            Files.delete(engine.resolve(ledger));
        }
        extensions.recover();
        assertEquals(List.of("recover"), port.commands());
    }

    // ================= 의존 =================
    @Test void 의존을_함께_보이고_먼저_깐다() throws Exception {
        list.put("bb", official(manifest("bb", "1.2.0")));
        CompletableFuture<Extensions.Result> f = start(official(manifest("aa", "1.0.0", "bb ^1.0.0")));
        PocketopRequest asked = TestNotices.first(notices).request();
        assertEquals("\u2068aa\u2069 확장을 설치할까요?", asked.title());
        assertEquals(List.of("\u2068aa\u2069 [aa · 1.0.0]", "\u2068bb\u2069 [bb · 1.2.0]"), asked.list().groups().stream().map(g -> g.title() + " " + g.lines()).toList());
        allow();
        Extensions.Result r = get(f);
        assertTrue(r.done(), r.title());
        assertEquals(List.of("함께 설치하거나 업데이트한 확장: bb"), r.lines());
        List<String> args = port.calls.get(1);
        assertEquals(List.of("install", "--digest", "--origin", "official", "--auto", "--digest", "--origin", "official"),
                args.stream().filter(a -> !a.startsWith("/") && a.length() != 64).toList());
        assertTrue(args.get(1).endsWith("bundle-1") && args.get(7).endsWith("bundle-0"), args.toString());
        assertEquals(args.get(1), port.calls.get(0).get(1), "겹침도 같은 차례로 본다");
        nothingLeft();
    }

    @Test void 의존을_풀_수_없으면_묻지_않고_까닭을_알린다() throws Exception {
        list.put("bb", official(manifest("bb", "1.2.0", "aa *")));
        assertEquals("확장을 설치하지 못했어요: 확장들이 돌아가며 서로를 필요로 해요: aa → bb → aa", get(start(official(manifest("aa", "1.0.0", "bb *")))).title());
        assertEquals("확장을 설치하지 못했어요: aa 에 필요한 확장을 찾지 못했어요: cc (*)", get(start(official(manifest("aa", "1.0.0", "cc *")))).title());
        Map<String, Object> desktop = manifest("bb", "1.2.0");
        Examples.set(desktop, "/needs/ubuntu", "desktop");
        port.phone.ubuntu = Fit.Ubuntu.BASE;
        list.put("bb", official(desktop));
        assertEquals("확장을 설치하지 못했어요: 함께 설치할 bb: 데스크탑이 필요해요", get(start(official(manifest("aa", "1.0.0", "bb *")))).title());
        list.put("bb", Offer.file(FakeExtensionPort.archive(new TarBuilder().file("x/extension.json", 0644, "{}"))));
        assertEquals("확장을 설치하지 못했어요: 함께 설치할 bb: 확장에 오류가 있어요", get(start(official(manifest("aa", "1.0.0", "bb *")))).title());
        assertEquals(List.of(), port.commands(), "엔진에 닿지 않는다");
        nothingLeft();
    }

    @Test void 앱에_실려_나오는_확장은_의존으로_와도_엔진으로_깔지_않는다() throws Exception {
        port.phone.builtins = Set.of("game-streaming");
        Map<String, Object> streaming = manifest("game-streaming", "1.0.0");
        Examples.set(streaming, "/needs/ubuntu", "none");
        Examples.set(streaming, "/tiles", Examples.one("game-streaming").get("tiles"));
        Examples.set(streaming, "/tiles/0/icon", "nf:f11b");
        assertEquals("확장을 설치하지 못했어요: Pocketop 에 들어 있는 확장이라 따로 설치하지 않아요", get(start(official(streaming))).title());
        list.put("game-streaming", official(streaming));
        assertEquals("확장을 설치하지 못했어요: 함께 설치할 game-streaming: Pocketop 에 들어 있는 확장이라 따로 설치하지 않아요",
                get(start(official(manifest("aa", "1.0.0", "game-streaming *")))).title());
        assertEquals(List.of(), port.commands(), "엔진에 닿지 않는다");
        nothingLeft();
    }

    @Test void 엔진이_의존_때문에_안_된다면_어느_확장인지_알린다() throws Exception {
        list.put("bb", official(manifest("bb", "1.2.0")));
        port.engine.put("check", "echo '{\"ok\": false, \"error\": {\"code\": \"command-exists\", \"name\": \"x\", \"ext\": \"bb\"}, \"notes\": []}'; exit 2");
        assertEquals("확장을 설치하지 못했어요: 함께 설치할 bb: 터미널에 같은 이름의 명령이 이미 있어요: x", get(start(official(manifest("aa", "1.0.0", "bb *")))).title());
    }

    // ================= 업데이트 =================
    @Test void 권한이_늘지_않은_공식_업데이트는_묻지_않는다() throws Exception {
        port.installed(manifest("aa", "1.0.0"), "official");
        Extensions.Result r = get(start(official(manifest("aa", "1.1.0"))));
        assertTrue(r.done(), r.title());
        assertEquals("확장 \u2068aa\u2069 을(를) 업데이트했어요", r.title());
        assertEquals(List.of("check", "hold aa", "install", "up"), port.events, "프로그램을 내리고 올린 뒤 다시 띄운다");
        nothingLeft();
    }

    @Test void 열어_둔_프로그램이_닫히면_그것만_묻는다() throws Exception {
        port.installed(manifest("aa", "1.0.0"), "official");
        port.open = Set.of("aa");
        CompletableFuture<Extensions.Result> f = start(official(manifest("aa", "1.1.0")));
        PocketopRequest asked = TestNotices.first(notices).request();
        assertEquals(PocketopRequest.Kind.ACT, asked.kind(), "허용받을 것이 늘지 않았다: 목록도 생체 확인도 없다");
        assertEquals("\u2068aa\u2069 확장을 업데이트할까요?", asked.title());
        assertEquals("aa · 1.0.0 → 1.1.0\n\u2068aa\u2069 에서 연 프로그램이 닫혀요.", asked.body());
        notices.deny(TestNotices.first(notices).id());
        assertFalse(get(f).done());
        assertEquals(List.of("check"), port.events, "묻는 동안과 거절한 뒤에도 프로그램은 그대로다");
        f = start(official(manifest("aa", "1.1.0")));
        TestNotices.first(notices);
        AgainTest.allow(notices);
        assertTrue(get(f).done());

        f = start(official(Examples.set(manifest("aa", "1.2.0"), "/permissions/network", true)));
        asked = TestNotices.first(notices).request();
        assertEquals(PocketopRequest.Kind.APPROVE, asked.kind());
        assertTrue(asked.list().about().endsWith("닫혀요."), asked.list().about());
        notices.deny(TestNotices.first(notices).id());
        assertFalse(get(f).done());
        nothingLeft();
    }

    @Test void 권한이_늘거나_확인_안_된_업데이트는_다시_묻는다() throws Exception {
        port.installed(manifest("aa", "1.0.0"), "official");
        CompletableFuture<Extensions.Result> f = start(official(Examples.set(manifest("aa", "1.1.0"), "/permissions/network", true)));
        PocketopRequest asked = TestNotices.first(notices).request();
        assertEquals("\u2068aa\u2069 확장을 업데이트할까요?", asked.title());
        assertEquals("aa · 1.0.0 → 1.1.0", asked.list().about());
        notices.deny(TestNotices.first(notices).id());
        assertEquals("확장을 업데이트하지 못했어요: 허용하지 않았어요", get(f).title());

        port.installed(manifest("bb", "1.0.0"), "file");
        f = start(FakeExtensionPort.offer(manifest("bb", "1.1.0"), Origin.FILE));
        notices.deny(TestNotices.first(notices).id());
        assertFalse(get(f).done(), "목록 밖은 올릴 때마다 (결정 72)");

        PhoneRecords phone = new PhoneRecords(port.phone());
        Files.writeString(phone.bundle(phone.read().get("aa").digest()).toPath().resolve("extension.json"), "{");
        f = start(official(manifest("aa", "1.1.0")));
        notices.deny(TestNotices.first(notices).id());
        assertFalse(get(f).done(), "옛 권한을 모르면 는 것으로 친다");

        port.installed(manifest("aa", "1.0.0"), "official");
        list.put("cc", official(manifest("cc", "1.0.0")));
        f = start(official(manifest("aa", "1.1.0", "cc *")));
        notices.deny(TestNotices.first(notices).id());
        assertFalse(get(f).done(), "새로 따라오는 확장이 있으면 묻는다");
        assertEquals(List.of("check", "check", "check", "check"), port.events);
        nothingLeft();
    }

    @Test void 같은_판과_낮은_판과_다른_출처는_거절한다() throws Exception {
        port.installed(manifest("aa", "1.1.0"), "official");
        assertEquals("확장을 업데이트하지 못했어요: 이미 설치돼 있어요 (1.1.0)", get(start(official(manifest("aa", "1.1.0")))).title());
        assertEquals("확장을 업데이트하지 못했어요: 더 높은 판이 이미 설치돼 있어요 (1.1.0)", get(start(official(manifest("aa", "1.0.9")))).title());
        assertTrue(get(start(FakeExtensionPort.offer(manifest("aa", "1.2.0"), Origin.FILE))).title().contains("이미 다른 곳에서 받아"));
        assertEquals(List.of(), port.events);
    }

    @Test void 고장난_확장은_같은_판을_다시_깐다() throws Exception {
        port.installed(manifest("aa", "1.0.0", "bb ^1.0.0"), "official");
        port.installed(manifest("bb", "1.0.0"), "official");
        port.broken = Set.of("aa");
        Extensions.Result r = get(start(official(manifest("aa", "1.0.0", "bb ^1.0.0"))));
        assertTrue(r.done(), r.title());
        assertEquals("확장 \u2068aa\u2069 을(를) 다시 설치했어요", r.title());
        assertEquals(List.of("check", "hold aa", "install", "up"), port.events);
        assertEquals("--again", port.calls.get(0).get(2));
        assertEquals("--again", port.calls.get(1).get(port.calls.get(1).size() - 1));
        assertEquals("확장을 업데이트하지 못했어요: 이미 설치돼 있어요 (1.0.0)", get(start(official(manifest("bb", "1.0.0")))).title(), "멀쩡한 것은 그대로 거절한다");
        assertEquals("확장을 다시 설치하지 못했어요: 설치된 것과 판 번호는 같은데 내용이 달라요 (1.0.0). 바꾸려면 먼저 제거해 주세요",
                get(start(official(manifest("aa", "1.0.0")))).title(), "같은 판 번호로 내용만 바꾼 것 (규격 2장)");
        port.installed(manifest("aa", "1.1.0"), "official");
        assertEquals("확장을 업데이트하지 못했어요: 더 높은 판이 이미 설치돼 있어요 (1.1.0)", get(start(official(manifest("aa", "1.0.0")))).title(), "고장나도 낮은 판으로는 가지 않는다");
        nothingLeft();
    }

    @Test void 다시_깔_때도_묻는_규칙은_업데이트와_같다() throws Exception {
        port.installed(manifest("aa", "1.0.0"), "file");
        port.broken = Set.of("aa");
        CompletableFuture<Extensions.Result> f = start(FakeExtensionPort.offer(manifest("aa", "1.0.0"), Origin.FILE));
        PocketopRequest asked = TestNotices.first(notices).request();
        assertEquals("\u2068aa\u2069 확장을 다시 설치할까요?", asked.title());
        assertEquals("aa · 1.0.0", asked.list().about());
        notices.deny(TestNotices.first(notices).id());
        assertEquals("확장을 다시 설치하지 못했어요: 허용하지 않았어요", get(f).title());
        assertEquals(List.of("check"), port.events);
    }

    /** 판이 같아 판만 보면 되돌린 것을 된 것으로 안다 */
    @Test void 다시_깔다_꺼지면_설치_폴더로_됐는지_가린다() throws Exception {
        port.installed(manifest("aa", "1.0.0"), "official");
        port.broken = Set.of("aa");
        port.engine.put("install", "kill -9 $$");
        port.engine.put("recover", "echo '{\"ok\": true, \"result\": {\"recovered\": [{\"id\": \"aa\", \"version\": \"1.0.0\", \"was\": \"updating\", \"now\": \"kept\", \"notes\": []}]}}'");
        Extensions.Result r = get(start(official(manifest("aa", "1.0.0"))));
        assertFalse(r.done(), r.title());
        assertEquals(List.of("업데이트가 끊겨 전에 쓰던 판으로 되돌렸어요: aa 1.0.0"), r.lines());
        Path rec = port.guestHome().toPath().resolve(".local/state/pocketop/engine/records/aa.json");
        port.engine.put("install", "sed -i 's/aa\\(.\\{1,2\\}\\)1.0.0\"/aa\\11.0.0+\"/' '" + rec + "'; kill -9 $$");
        assertTrue(get(start(official(manifest("aa", "1.0.0")))).done());
    }

    @Test void 업데이트가_실패하면_옛_판이라고_알리고_프로그램을_다시_띄운다() throws Exception {
        port.installed(manifest("aa", "1.0.0"), "official");
        port.engine.put("install", "echo '{\"ok\": false, \"error\": {\"code\": \"script-failed\", \"exit\": 3, \"ext\": \"aa\"}, \"notes\": []}'; exit 1");
        Extensions.Result r = get(start(official(manifest("aa", "1.1.0"))));
        assertEquals("확장을 업데이트하지 못했어요: 확장의 설치 스크립트가 실패했어요 (코드 3)", r.title());
        assertEquals(List.of("전에 쓰던 판으로 되돌렸어요"), r.lines());
        assertEquals(List.of("check", "hold aa", "install", "up"), port.events);
    }

    /** 다 놓인 뒤에 안드로이드가 엔진을 껐으면 recover 가 앞으로 끝낸다 (ADR-0046) */
    @Test void 엔진이_다_놓고_꺼졌으면_된_것이다() throws Exception {
        port.installed(manifest("aa", "1.0.0"), "official");
        Path rec = port.guestHome().toPath().resolve(".local/state/pocketop/engine/records/aa.json");
        port.engine.put("install", "sed -i s/1.0.0/1.1.0/g '" + rec + "'; kill -9 $$");
        port.engine.put("recover", "echo '{\"ok\": true, \"result\": {\"recovered\": [{\"id\": \"aa\", \"version\": \"1.1.0\", \"was\": \"updating\", \"now\": \"updated\", \"prev\": \"1.0.0\", \"notes\": []}]}}'");
        Extensions.Result r = get(start(official(manifest("aa", "1.1.0"))));
        assertTrue(r.done(), r.title());
        assertEquals(List.of("끊긴 업데이트를 마저 끝냈어요: aa 1.1.0"), r.lines());
        assertEquals(List.of("check", "hold aa", "install", "recover", "up"), port.events);
    }

    @Test void 끊긴_일이_있으면_그것부터_정리하고_의존을_푼다() throws Exception {
        port.record(manifest("aa", "1.0.0"), "official", "installing");
        Path rec = port.guestHome().toPath().resolve(".local/state/pocketop/engine/records/aa.json");
        port.engine.put("recover", "rm '" + rec + "'; echo '{\"ok\": true, \"result\": {\"recovered\": [{\"id\": \"aa\", \"version\": \"1.0.0\", \"was\": \"installing\", \"now\": \"rolled-back\", \"notes\": []}]}}'");
        CompletableFuture<Extensions.Result> f = start(official(manifest("aa", "1.0.0")));
        allow();
        Extensions.Result r = get(f);
        assertEquals("확장 \u2068aa\u2069 을(를) 설치했어요", r.title());
        assertEquals(List.of("설치가 끊겨 설치 전으로 되돌렸어요: aa 1.0.0"), r.lines());
        assertEquals(List.of("hold ", "recover", "up", "check", "hold aa", "install", "up"), port.events);
    }

    // ================= 제거 =================
    private Extensions.Result remove(boolean dependents) { return extensions.remove("aa", dependents, true, false); }

    @Test void 기대는_확장이_있으면_함께_지운다고_해야_지운다() {
        port.installed(manifest("aa", "1.0.0"), "official");
        port.engine.put("plan-uninstall", "echo '{\"ok\": true, \"result\": {\"dependents\": [\"top\"], \"orphans\": [\"low\"], \"changed\": [], \"data\": []}}'");
        assertEquals("확장을 제거하지 못했어요: 이 확장이 있어야 하는 확장이 있어요: top", remove(false).title());
        assertEquals(List.of("plan-uninstall"), port.events);
        assertEquals(List.of(), port.removed, "지우지 않았으면 그림도 그대로");
        port.engine.put("uninstall", "echo '{\"ok\": true, \"result\": {\"id\": \"aa\", \"with\": [{\"id\": \"top\", \"kept\": [{\"path\": \"~/.x\"}]}, {\"id\": \"low\"}]}}'");
        Extensions.Result r = remove(true);
        assertEquals("확장 \u2068aa\u2069 을(를) 제거했어요", r.title());
        assertEquals(List.of("함께 제거한 확장: top, low", "남긴 파일: ~/.x"), r.lines());
        assertEquals(List.of("plan-uninstall", "plan-uninstall", "hold aa top low", "uninstall", "up"), port.events);
        assertEquals(List.of("uninstall", "aa", "--changed", "restore", "--purge", "--with-dependents"), port.calls.get(2));
        assertEquals(List.of(List.of("aa", "top", "low")), port.removed, "함께 지운 확장의 타일 아이콘 이미지도 지운다");
        nothingLeft();
    }

    private static Map<String, Object> couch(String id) {
        return Examples.set(manifest(id, "1.0.0"), "/settings", Examples.array(Examples.object("id", "pcs", "type", "builtin", "builtin", "game-streaming")));
    }

    @Test void 앱_기능을_쓰던_마지막_확장을_같이_지우기로_지우면_그_데이터도_지운다() throws Exception {
        String data = "게임 스트리밍의 PC 목록·페어링 키·화질·기록";
        port.installed(couch("aa"), "official");
        port.installed(couch("bb"), "official");
        assertEquals(List.of(), extensions.planRemoval("aa").data(), "아직 쓰는 확장이 있다");
        remove(false);
        assertFalse(port.events.contains("erase game-streaming"), port.events.toString());
        Files.delete(port.guestHome().toPath().resolve(".local/state/pocketop/engine/records/bb.json"));
        port.carried = true;
        assertEquals(List.of(), extensions.planRemoval("aa").data(), "앱에 실려 나오는 확장이 켜 두었다");
        port.carried = false;
        assertEquals(List.of(data), extensions.planRemoval("aa").data());
        extensions.remove("aa", false, false, false);
        assertFalse(port.events.contains("erase game-streaming"), "같이 지우기를 고르지 않았다");
        remove(false);
        assertEquals(List.of("uninstall", "erase game-streaming", "up"), port.events.subList(port.events.size() - 3, port.events.size()));
        port.installed(couch("bb"), "official");
        Files.writeString(port.guestRoot().toPath().resolve("opt/pocketop/ext/bb/1.0.0/extension.json"), "{}");
        assertEquals(List.of(), extensions.planRemoval("aa").data(), "남는 확장을 읽을 수 없으면 지우지 않는다");
    }

    @Test void 제거가_끊기면_마저_지우고_된_것으로_알린다() throws Exception {
        port.installed(manifest("aa", "1.0.0"), "official");
        Path rec = port.guestHome().toPath().resolve(".local/state/pocketop/engine/records/aa.json");
        port.engine.put("uninstall", "kill -9 $$");
        port.engine.put("recover", "rm '" + rec + "'; echo '{\"ok\": true, \"result\": {\"recovered\": [{\"id\": \"aa\", \"version\": \"1.0.0\", \"was\": \"removing\", \"now\": \"removed\"}]}}'");
        Extensions.Result r = remove(false);
        assertTrue(r.done(), r.title());
        assertEquals(List.of("끊긴 제거를 마저 끝냈어요: aa 1.0.0"), r.lines());
        port.engine.put("plan-uninstall", "echo '{\"ok\": false, \"error\": {\"code\": \"not-installed\"}, \"notes\": []}'; exit 2");
        assertEquals("확장을 제거하지 못했어요: 설치돼 있지 않아요", remove(false).title());
    }

    // ----- 테마 (규격 3.7) -----
    private void themeInstalled(String version) {
        Map<String, Object> m = manifest("look", version);
        m.put("themes", Examples.array(Examples.object("id", "light", "name", Examples.object("en", "Light"),
                "pocketop", Examples.object("font", "mono"), "desktop", Examples.object("apply", "apply.sh"))));
        port.installed(m, "file");
        port.phone.ubuntu = Fit.Ubuntu.DESKTOP;
    }

    @Test void 테마를_입히고_벗기는_것도_한_번에_하나인_일이다() throws Exception {
        themeInstalled("1.0.0");
        Extensions.Result r = extensions.wear("look/light", false);
        assertTrue(r.done(), r.title());
        assertEquals("mono", port.pocketop.get(io.github.gjaku1031.pocketop.settings.PocketopSettings.PHONE_FONT));
        assertEquals(List.of("theme-on", "look", "light"), port.calls.get(0));
        assertEquals(List.of(), extensions.planTheme());
        assertTrue(extensions.undress(true).done());
        assertEquals(List.of("theme-off", "--changed", "keep"), port.calls.get(port.calls.size() - 1));
        assertTrue(port.pocketop.saved.isEmpty());
        nothingLeft();
    }

    @Test void 데스크탑이_입지_못하면_폰_화면도_그대로다() throws Exception {
        themeInstalled("1.0.0");
        port.engine.put("theme-on", "echo '{\"ok\": false, \"error\": {\"code\": \"script-failed\", \"script\": \"apply\", \"exit\": 7}}'; exit 1");
        assertFalse(extensions.wear("look/light", false).done());
        assertTrue(port.pocketop.saved.isEmpty(), port.pocketop.saved.toString());
        nothingLeft();
    }

    @Test void 미뤄_둔_배경화면은_데스크탑이_뜰_때_건다() throws Exception {
        themeInstalled("1.0.0");
        assertTrue(extensions.wear("look/light", false).done());
        port.calls.clear();
        Path worn = port.guestHome().toPath().resolve(".local/state/pocketop/engine/theme.json");
        Files.createDirectories(worn.getParent());
        for (String none : List.of("{}", "{\"wallpaper\": {\"waiting\": false}}", "깨진 글")) {
            Files.writeString(worn, none);
            extensions.desktopUp();
        }
        assertEquals(List.of(), port.commands(), "미룬 것이 없으면 엔진을 부르지 않는다");
        Files.writeString(worn, "{\"wallpaper\": {\"waiting\": true}}");
        extensions.desktopUp();
        assertEquals(List.of("theme-wallpaper"), port.commands());
        nothingLeft();
    }

    @Test void 입은_테마의_확장을_지우면_먼저_벗긴다() throws Exception {
        themeInstalled("1.0.0");
        assertTrue(extensions.wear("look/light", false).done());
        File record = new File(port.guestHome(), ".local/state/pocketop/engine/records/look.json");
        port.engine.put("uninstall", "rm '" + record + "'; echo '{\"ok\": true, \"result\": {\"id\": \"look\"}}'");
        port.events.clear();
        Extensions.Result r = extensions.remove("look", false, false, false);
        assertTrue(r.done(), r.title());
        assertTrue(port.events.indexOf("theme-off") < port.events.indexOf("uninstall"), port.events.toString());
        assertTrue(port.pocketop.saved.isEmpty(), port.pocketop.saved.toString());
        nothingLeft();
    }

    @Test void 끊긴_테마_일은_앱이_뜰_때_확장을_다_정리한_뒤에_끝낸다() throws Exception {
        themeInstalled("1.0.0");
        assertTrue(extensions.wear("look/light", false).done());
        Map<String, String> worn = new java.util.TreeMap<>(port.pocketop.saved);
        // 확장을 올리려고 벗겨 둔 채 꺼졌고, 확장의 일도 하다 말았다
        WornTheme w = WornTheme.read(port.pocketop.get("theme"));
        port.pocketop.saved.put("theme", w.with(WornTheme.State.AGAIN, false).write());
        Files.writeString(port.guestHome().toPath().resolve(".local/state/pocketop/engine/commit.json"), "{}");
        port.engine.put("recover", "rm '" + port.guestHome() + "/.local/state/pocketop/engine/commit.json'; echo '{\"ok\": true, \"result\": {\"recovered\": []}}'");
        port.calls.clear();
        assertEquals(List.of(), new Extensions(port, notices).recover());
        assertEquals(List.of("recover", "theme-off", "theme-on"), port.commands());
        assertEquals(worn, port.pocketop.saved, "입고 있던 그대로");
        port.calls.clear();
        assertEquals(List.of(), extensions.recover());
        assertEquals(List.of(), port.commands(), "끝난 뒤에는 엔진을 부르지 않는다");
        // 처음 입히다 꺼졌으면 입히기 전으로. 엔진이 안 되면 그대로 두고 다음에 다시
        port.pocketop.saved.clear();
        port.pocketop.saved.put("theme", new WornTheme("look/light", WornTheme.State.PUTTING, false, true, Map.of(), Map.of()).write());
        String off = port.engine.put("theme-off", "kill -9 $$");
        extensions.recover();
        assertFalse(port.pocketop.saved.isEmpty());
        port.engine.put("theme-off", off);
        extensions.recover();
        assertTrue(port.pocketop.saved.isEmpty(), port.pocketop.saved.toString());
        nothingLeft();
    }
}
