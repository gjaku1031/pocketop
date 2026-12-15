package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.catalog.TestCatalog;
import io.github.gjaku1031.pocketop.guest.TarBuilder;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.TestNotices;
import io.github.gjaku1031.pocketop.notice.UnlockSkip;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.widget.Widget;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** 우분투 없는 폰에 확장을 깔고, 테마를 입히고, 우분투가 생기면 그리로 옮긴다 (#43, 규격 3.2 의 none, ADR-0051) */
@Timeout(30)
class BareInstallTest {
    @TempDir Path dir;
    private FakeExtensionPort port;
    private final Notices notices = TestNotices.make();
    private Extensions extensions;
    /** 앱이 쥔 목록: 폰에서는 일이 끝날 때마다 새로 읽는다 */
    private Declared declared;

    @BeforeEach void make() {
        port = new FakeExtensionPort(dir.toFile());
        port.phone.ubuntu = Fit.Ubuntu.NONE;
        port.pocketop.saved.put(PocketopSettings.PHONE_COLOR, "black");
        extensions = new Extensions(port, notices);
        declared = new Declared(new Declared.Port() {
            @Override public Map<String, Records.Entry> records() { return new PhoneRecords(port.phone()).with(Records.read(port.guestHome())); }
            @Override public PhoneRecords phone() { return new PhoneRecords(port.phone()); }
            @Override public Fit.Ubuntu ubuntu() { return port.phone.ubuntu; }
            @Override public File guestRoot() { return port.guestRoot(); }
            @Override public byte[] schema() { return port.schema(); }
        });
    }

    @AfterEach void 깨워_둔_채_끝나지_않는다() { assertEquals(0, port.awake); }

    private static Map<String, Object> look(String version, String font) {
        Map<String, Object> m = FakeExtensionPort.manifest("look", version);
        m.put("needs", Examples.object("ubuntu", "none"));
        m.put("themes", Examples.array(Examples.object("id", "light", "name", Examples.object("en", "Light", "ko", "밝게"),
                "pocketop", Examples.object("font", font, "colors", Examples.object("background", "#ececec")), "desktop", Examples.object("apply", "apply.sh"))));
        return m;
    }

    private static Map<String, Object> plain(String id, String... depends) {
        Map<String, Object> m = FakeExtensionPort.manifest(id, "1.0.0");
        m.put("needs", Examples.object("ubuntu", "none"));
        if (depends.length > 0) m.put("depends", java.util.Arrays.stream(depends).map(d -> (Object) Examples.object("id", d, "version", "^1.0.0")).toList());
        return m;
    }

    private static final String REPOSITORY = FakeExtensionPort.OFFICIAL.repository().toString();

    private static Offer.Archive archive(Map<String, Object> m) {
        return FakeExtensionPort.archive(new TarBuilder().file("example-a/extension.json", 0644, new JSONObject(m).toString()).file("example-a/apply.sh", 0755, "#!/bin/sh\n"));
    }

    private static Offer offer(Map<String, Object> m) {
        Offer.Archive a = archive(m);
        try { return Offer.listed(TestCatalog.entry(true, m, REPOSITORY, "", FakeExtensionPort.digest(a)), a); } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    private CompletableFuture<Extensions.Result> start(Supplier<Extensions.Result> work) throws Exception {
        CompletableFuture<Extensions.Result> f = CompletableFuture.supplyAsync(work);
        while (notices.waiting().isEmpty() && !f.isDone()) Thread.sleep(2);
        assertFalse(f.isDone(), () -> "묻지 않고 끝남: " + f.join());
        return f;
    }

    private void allow() throws InterruptedException {
        UnlockSkip skip = new UnlockSkip(true);
        skip.set(true);
        assertEquals(Notices.Allow.DONE, notices.allow(TestNotices.first(notices).id(), TestNotices.locked(skip)));
    }

    private Extensions.Result install(Map<String, Object> m, Map<String, Map<String, Object>> others) throws Exception {
        CompletableFuture<Extensions.Result> f = start(() -> extensions.install(offer(m), Set.of(), (id, from) -> others.containsKey(id) ? offer(others.get(id)) : null));
        allow();
        Extensions.Result r = f.get(20, TimeUnit.SECONDS);
        assertTrue(r.done(), r.toString());
        declared.refresh();
        return r;
    }

    private List<String> names() { return declared.now().stream().map(i -> i.id() + " " + i.manifest().version()).toList(); }
    private int bundles() { String[] all = new File(port.phone(), "bundles").list(); return all == null ? 0 : all.length; }

    @Test void 테마를_깔고_입히고_벗기고_지우면_처음과_같다() throws Exception {
        Map<String, String> before = new TreeMap<>(port.pocketop.saved);
        install(look("1.0.0", "mono"), Map.of());
        assertEquals(List.of("look 1.0.0"), names());
        assertTrue(Theme.of(declared).get(0).label().contains("밝게"));
        assertEquals(before, port.pocketop.saved, "깐다고 입혀지지 않는다");

        assertTrue(extensions.wear("look/light", false).done());
        assertEquals("#ececec", port.pocketop.get(PocketopSettings.PHONE_COLOR));
        assertEquals(List.of(), extensions.planTheme());
        assertTrue(extensions.undress(false).done());
        assertEquals(before, port.pocketop.saved);

        assertTrue(extensions.wear("look/light", false).done());
        Extensions.Removal plan = extensions.planRemoval("look");
        assertEquals(List.of(), plan.changed());
        assertTrue(extensions.remove("look", false, false, false).done());
        declared.refresh();
        assertEquals(List.of(), names());
        assertEquals(before, port.pocketop.saved, "지우면 벗긴다");
        assertEquals(0, bundles());
        assertEquals(List.of(), port.calls, "엔진은 우분투에 있다");
    }

    @Test void 허용하지_않으면_폰에도_남지_않는다() throws Exception {
        CompletableFuture<Extensions.Result> f = start(() -> extensions.install(offer(look("1.0.0", "mono")), Set.of(), (id, from) -> null));
        notices.deny(TestNotices.first(notices).id());
        assertFalse(f.get(20, TimeUnit.SECONDS).done());
        declared.refresh();
        assertEquals(List.of(), names());
        assertEquals(0, bundles());
    }

    @Test void 올리면_입은_테마도_새_판이_된다() throws Exception {
        install(look("1.0.0", "mono"), Map.of());
        assertTrue(extensions.wear("look/light", false).done());
        Extensions.Result r = extensions.install(offer(look("1.1.0", "system")), Set.of(), (id, from) -> null);
        assertTrue(r.done(), "권한이 늘지 않은 공식 업데이트라 묻지 않는다: " + r);
        assertEquals("system", port.pocketop.get(PocketopSettings.PHONE_FONT));
        assertEquals(1, bundles(), "앞 판의 묶음은 치운다");
        assertEquals("확장을 업데이트하지 못했어요: 이미 설치돼 있어요 (1.1.0)", extensions.install(offer(look("1.1.0", "system")), Set.of(), (id, from) -> null).title());
        assertTrue(extensions.undress(false).done());
        assertEquals(Map.of(PocketopSettings.PHONE_COLOR, "black"), port.pocketop.saved);
    }

    @Test void 마켓도_폰에_깐_것을_깔린_것으로_본다() throws Exception {
        install(look("1.0.0", "mono"), Map.of());
        TestCatalog list = new TestCatalog();
        Map<String, Object> next = look("1.1.0", "system");
        list.official(next, REPOSITORY, "", "a".repeat(40), FakeExtensionPort.digest(archive(next)));
        Market.Item i = extensions.market(list.received(dir.resolve("list").toFile())).find(Market.Tab.OFFICIAL, "look");
        assertEquals(Market.Mark.UPDATE, i.mark, i.why);
        assertEquals(List.of(Market.Act.UPDATE, Market.Act.REMOVE), i.acts);
    }

    @Test void 의존은_함께_깔리고_함께_지워진다() throws Exception {
        assertEquals(List.of("함께 설치하거나 업데이트한 확장: dep"), install(plain("top", "dep"), Map.of("dep", plain("dep"))).lines());
        assertEquals(List.of("dep 1.0.0", "top 1.0.0"), names());
        assertEquals(List.of("top"), extensions.planRemoval("dep").dependents());
        assertEquals("확장을 제거하지 못했어요: 이 확장이 있어야 하는 확장이 있어요: top", extensions.remove("dep", false, false, false).title());
        assertEquals(List.of("dep"), extensions.planRemoval("top").orphans());
        assertEquals(List.of("함께 제거한 확장: dep"), extensions.remove("top", false, false, false).lines());
        declared.refresh();
        assertEquals(List.of(), names());
    }

    @Test void 게임_스트리밍을_쓰던_마지막_확장이면_같이_지우기가_그_데이터도_지운다() throws Exception {
        port.phone.builtins = Set.of("game-streaming");
        Map<String, Object> m = plain("pad");
        m.put("permissions", Examples.object("network", true));
        m.put("tiles", Examples.array(Examples.object("id", "play", "icon", "nf:f11b", "label", Examples.object("en", "Play"), "action", Examples.object("builtin", "game-streaming"))));
        install(m, Map.of());
        assertEquals(List.of(AppFeatures.Feature.GAME_STREAMING.data()), extensions.planRemoval("pad").data());
        assertTrue(extensions.remove("pad", false, false, false).done());
        assertFalse(port.events.contains("erase game-streaming"), "같이 지우기를 고르지 않았다");
        install(m, Map.of());
        assertTrue(extensions.remove("pad", false, true, false).done());
        assertTrue(port.events.contains("erase game-streaming"), port.events.toString());
    }

    @Test void 깨진_장부는_치워_두고_다시_깔_수_있다() throws Exception {
        install(plain("old"), Map.of());
        File list = new File(port.phone(), PhoneRecords.LIST);
        java.nio.file.Files.writeString(list.toPath(), "{");
        assertEquals(1, bundles());
        install(plain("pad"), Map.of());
        assertEquals(List.of("pad 1.0.0"), names());
        assertEquals("{", java.nio.file.Files.readString(new File(port.phone(), PhoneRecords.SPOILED).toPath()));
    }

    @Test void 우분투의_명령을_쓰는_위젯은_쉬고_앱의_값은_보인다() throws Exception {
        Map<String, Object> m = plain("pack");
        m.put("widgets", Examples.array(
                Examples.object("id", "load", "slot", "phone-side", "shape", "text", "source", Examples.object("cmd", Examples.array("uptime"))),
                Examples.object("id", "now", "slot", "phone-side", "shape", "text", "source", Examples.object("builtin", "clock"))));
        install(m, Map.of());
        assertEquals(List.of(new Widget.Builtin(""), new Widget.Builtin("clock")), DeclaredWidgets.of(declared).stream().map(Widget::source).toList());
    }

    @Test void 우분투가_생기면_묻고_옮기고_데스크탑까지_입힌다() throws Exception {
        Map<String, Object> m = look("1.0.0", "mono");
        install(m, Map.of());
        assertTrue(extensions.wear("look/light", false).done());
        Map<String, String> worn = new TreeMap<>(port.pocketop.saved);
        assertNull(extensions.again());

        port.freshUbuntu(false);
        port.phone.ubuntu = Fit.Ubuntu.DESKTOP;
        extensions = new Extensions(port, notices);
        CompletableFuture<Extensions.Result> f = start(extensions::again);
        declared.refresh();
        assertEquals(List.of("look 1.0.0"), names(), "옮기기 전에도 테마는 그대로 있다");
        assertEquals(worn, port.pocketop.saved);
        port.installed(m, "official");   // 가짜 엔진은 기록을 쓰지 않는다
        allow();
        Extensions.Result r = f.get(20, TimeUnit.SECONDS);
        assertTrue(r.done(), r.toString());
        assertEquals(List.of("install", "theme-on"), port.commands().stream().filter(c -> c.matches("install|theme-on")).toList());
        assertTrue(WornTheme.read(port.pocketop.get(PocketopSettings.THEME)).desktop());
        assertEquals(List.of("theme-off", "--changed", "restore"), undressed());
        assertEquals(Map.of(PocketopSettings.PHONE_COLOR, "black"), port.pocketop.saved);
    }

    private List<String> undressed() {
        assertTrue(extensions.undress(false).done());
        return port.calls.get(port.calls.size() - 1);
    }

    @Test void 옮기기를_거절해도_폰의_테마는_쓸_수_있다() throws Exception {
        Map<String, Object> m = look("1.0.0", "mono");
        install(m, Map.of());
        port.freshUbuntu(false);
        port.phone.ubuntu = Fit.Ubuntu.BASE;
        extensions = new Extensions(port, notices);
        CompletableFuture<Extensions.Result> f = start(extensions::again);
        notices.deny(TestNotices.first(notices).id());
        f.get(20, TimeUnit.SECONDS);
        assertEquals(Set.of("look"), extensions.broken().keySet());
        TestCatalog list = new TestCatalog();
        list.official(m, REPOSITORY, "", "a".repeat(40), FakeExtensionPort.digest(archive(m)));
        Market.Item i = extensions.market(list.received(dir.resolve("list").toFile())).find(Market.Tab.INSTALLED, "look");
        assertEquals(Market.Mark.INSTALLED, i.mark, "폰에서 쓸 수 있는 것을 고장이라고 하지 않는다");
        assertEquals("폰에서는 쓸 수 있지만 우분투에는 아직 설치되지 않았어요", i.why);
        assertEquals(List.of(Market.Act.AGAIN, Market.Act.REMOVE), i.acts);
        assertTrue(extensions.wear("look/light", false).done());
        assertTrue(extensions.undress(false).done());
        assertTrue(extensions.remove("look", false, false, false).done());
        declared.refresh();
        assertEquals(List.of(), names());
    }
}
