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
import io.github.gjaku1031.pocketop.widget.BuiltinWidgets;
import io.github.gjaku1031.pocketop.widget.Widget;
import io.github.gjaku1031.pocketop.widget.WidgetLayout;

import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** 위젯 묶음을 깔고 지운다 (#160, 규격 3.6 의 widgetLayout). 우분투 없는 폰에서: 배치는 어디서나 같은 길이다 */
@Timeout(30)
class WidgetPresetsTest {
    private static final String REPOSITORY = FakeExtensionPort.OFFICIAL.repository().toString();
    private static final String FIRST = WidgetLayout.FIRST.with(BuiltinWidgets.own()).save();

    @TempDir Path dir;
    private FakeExtensionPort port;
    private final Notices notices = TestNotices.make();
    private Extensions extensions;

    @BeforeEach void make() {
        port = new FakeExtensionPort(dir.toFile());
        port.phone.ubuntu = Fit.Ubuntu.NONE;
        port.pocketop.saved.put(PocketopSettings.WIDGETS, FIRST);
        extensions = new Extensions(port, notices);
    }

    private static Map<String, Object> pack(String id, String version, String... side) {
        Map<String, Object> m = FakeExtensionPort.manifest(id, version);
        m.put("needs", Examples.object("ubuntu", "none"));
        m.put("minAppVersion", "0.5.0");
        m.put("widgetLayout", Examples.object("phone-side", Examples.array((Object[]) side)));
        return m;
    }

    private static Offer offer(Map<String, Object> m) throws Exception {
        Offer.Archive a = FakeExtensionPort.archive(new TarBuilder().file("example-a/extension.json", 0644, new JSONObject(m).toString()));
        return Offer.listed(TestCatalog.entry(true, m, REPOSITORY, "", FakeExtensionPort.digest(a)), a);
    }

    private List<String> install(Map<String, Object> m) throws Exception {
        Offer o = offer(m);
        CompletableFuture<Extensions.Result> f = CompletableFuture.supplyAsync(() -> extensions.install(o, Set.of(), (id, from) -> null));
        while (notices.waiting().isEmpty() && !f.isDone()) Thread.sleep(2);
        if (!f.isDone()) {
            UnlockSkip skip = new UnlockSkip(true);
            skip.set(true);
            assertEquals(Notices.Allow.DONE, notices.allow(TestNotices.first(notices).id(), TestNotices.locked(skip)));
        }
        Extensions.Result r = f.get(20, TimeUnit.SECONDS);
        assertTrue(r.done(), r.toString());
        return r.lines();
    }

    private List<String> remove(String id) {
        Extensions.Result r = extensions.remove(id, false, false, false);
        assertTrue(r.done(), r.toString());
        return r.lines();
    }

    private String saved() { return port.pocketop.get(PocketopSettings.WIDGETS); }
    /** 알림 목록(#195)은 늘 켜져 끝에 붙는다: 묶음과 상관없어 뺀다 */
    private List<String> side() {
        return WidgetLayout.of(saved()).shown(Widget.Slot.PHONE_SIDE, BuiltinWidgets.own()).stream().map(w -> w.id().replace("pocketop/", "")).filter(id -> !id.equals("alerts")).toList();
    }
    private void turn(String id, boolean on) { port.pocketop.saved.put(PocketopSettings.WIDGETS, WidgetLayout.of(saved()).turn(id, on).save()); }

    /** 저장소의 공식 확장(스타터)의 위젯 묶음 그대로 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> official() throws Exception {
        Map<String, Object> starter = (Map<String, Object>) StrictJson.parse(Files.readAllBytes(new File("../../extensions/starter/extension.json").toPath()));
        Map<String, Object> m = pack("widget-pack", "1.0.0");   // 스타터는 데스크탑이 있어야 깔린다: 그 위젯 묶음만 우분투 없는 폰에서
        m.put("widgetLayout", starter.get("widgetLayout"));
        return m;
    }

    @Test void 공식_위젯_묶음을_깔면_예전_폰_화면이_되고_지우면_글까지_같다() throws Exception {
        assertEquals(List.of("clock", "battery"), side());
        assertEquals(List.of("위젯 배치를 바꿨어요. 이 확장을 지우면 전의 배치로 돌아와요"), install(official()));
        assertEquals(List.of("clock", "battery", "usage", "usage-detail"), side());
        assertEquals(1, remove("widget-pack").size());
        assertEquals(FIRST, saved());
        assertNull(port.pocketop.get(PocketopSettings.WIDGET_PRESETS));
    }

    @Test void 사람이_그_사이에_바꾼_것은_남는다() throws Exception {
        install(official());
        turn("pocketop/battery", false);
        turn("pocketop/bar-mic", false);
        remove("widget-pack");
        assertEquals(List.of("clock"), side());
        assertTrue(saved().contains("-pocketop/bar-mic"));
    }

    @Test void 올릴_때는_배치를_바꾸지_않고_지우면_처음_깔기_전으로() throws Exception {
        install(pack("pack", "1.0.0", "pocketop/usage"));
        turn("pocketop/usage", false);
        String now = saved();
        install(pack("pack", "1.1.0", "pocketop/usage", "pocketop/usage-detail"));
        assertEquals(now, saved());
        turn("pocketop/usage", true);
        remove("pack");
        assertEquals(FIRST, saved());
    }

    @Test void 묶음이_둘이면_어느_것을_먼저_지워도_남은_것이_보이고_끝에는_처음이다() throws Exception {
        for (List<String> order : List.of(List.of("one", "two"), List.of("two", "one"))) {
            install(pack("one", "1.0.0", "pocketop/usage", "pocketop/battery"));
            install(pack("two", "1.0.0", "pocketop/usage-detail", "pocketop/usage"));
            assertEquals(List.of("usage-detail", "usage", "battery", "clock"), side());
            remove(order.get(0));
            assertEquals(order.get(0).equals("one") ? Set.of("usage-detail", "usage", "clock", "battery") : Set.of("usage", "clock", "battery"), Set.copyOf(side()));
            remove(order.get(1));
            assertEquals(FIRST, saved(), order.toString());
        }
    }

    @Test void 위젯을_정한_테마를_입고_있으면_벗은_뒤에_보인다() throws Exception {
        Map<String, Object> look = FakeExtensionPort.manifest("look", "1.0.0");
        look.put("needs", Examples.object("ubuntu", "none"));
        look.put("themes", Examples.array(Examples.object("id", "t", "name", Examples.object("en", "T"), "pocketop",
                Examples.object("widgets", Examples.object("phone-side", Examples.array("pocketop/clock"))))));
        install(look);
        assertTrue(extensions.wear("look/t", false).done());
        assertEquals(List.of("지금은 테마의 위젯 배치가 보여요. 테마를 해제하면 새 배치가 보여요"), install(official()));
        assertEquals(List.of("clock"), side());
        assertTrue(extensions.undress(false).done());
        assertEquals(List.of("clock", "battery", "usage", "usage-detail"), side());
        assertTrue(extensions.wear("look/t", false).done());
        remove("widget-pack");
        assertEquals(List.of("clock"), side(), "보이는 것은 테마의 것");
        assertTrue(extensions.undress(false).done());
        assertEquals(FIRST, saved());
    }

    @Test void 오른쪽_칸을_끈_사람에게_알린다() throws Exception {
        port.pocketop.saved.put(PocketopSettings.SIDE_COLUMN, "off");
        assertEquals(2, install(official()).size());
    }

    @Test void 설정을_옮길_때는_깔기_전의_배치다() throws Exception {
        install(official());
        Map<String, Object> out = WornTheme.without(new TreeMap<>(port.pocketop.saved));
        assertEquals(FIRST, out.get(PocketopSettings.WIDGETS));
        assertFalse(out.containsKey(PocketopSettings.WIDGET_PRESETS));
    }

    @Test void 깨진_기록이면_배치를_건드리지_않는다() throws Exception {
        install(official());
        String now = saved();
        port.pocketop.saved.put(PocketopSettings.WIDGET_PRESETS, "[{");
        remove("widget-pack");
        assertEquals(now, saved());
    }
}
