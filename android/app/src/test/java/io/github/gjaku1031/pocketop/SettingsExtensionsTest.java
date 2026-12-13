package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.SettingsPage.Group;
import io.github.gjaku1031.pocketop.SettingsPage.Kind;
import io.github.gjaku1031.pocketop.SettingsPage.Row;
import io.github.gjaku1031.pocketop.extension.ExtensionRun;
import io.github.gjaku1031.pocketop.extension.ExtensionSetting;
import io.github.gjaku1031.pocketop.extension.ExtensionSetting.Type;
import io.github.gjaku1031.pocketop.extension.ExtensionSettings.Shown;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/** 확장이 더한 설정 줄과 누름 (#40, 규격 3.8) */
class SettingsExtensionsTest {
    private static Shown item(String ext, String id, Type type, ExtensionSetting.Group group, Object value) {
        List<ExtensionSetting.Choice> choices = type == Type.CHOICE ? List.of(new ExtensionSetting.Choice("a", "하나"), new ExtensionSetting.Choice("b", "둘")) : List.of();
        return new Shown(new ExtensionSetting(ext, "예제", id, type, "이름 " + id, "도움말", group, choices, value, 0, 9, 2, 20, true, false, type == Type.BUILTIN ? "game-streaming" : null), value, false);
    }

    private static final Shown HIDE = item("a.b", "hide", Type.TOGGLE, ExtensionSetting.Group.LOOK, true), HEIGHT = item("a.b", "height", Type.NUMBER, null, 4L),
            SESSION = item("c.d", "session", Type.CHOICE, ExtensionSetting.Group.CONNECTION, "b"), PREFIX = item("c.d", "prefix", Type.TEXT, null, "x"),
            RESET = item("c.d", "reset", Type.ACTION, ExtensionSetting.Group.UBUNTU, null), STREAM = item("c.d", "stream", Type.BUILTIN, null, null);
    private static final List<Shown> ALL = List.of(HIDE, HEIGHT, SESSION, PREFIX, RESET, STREAM);

    // ================= 줄 =================
    @Test void 묶음을_적은_것만_앱의_줄_뒤에_확장의_이름을_달고_끼어든다() {
        SettingsPage.Values v = SettingsPage.Values.NONE.extensions(ALL);
        for (Group g : Group.values()) {
            List<Row> own = SettingsPage.rows(g, SettingsPage.Values.NONE), with = SettingsPage.rows(g, v);
            assertEquals(own, with.subList(0, own.size()), g.name());
            List<String> added = with.subList(own.size(), with.size()).stream().map(Row::id).toList();
            assertEquals(switch (g) {
                case LOOK -> List.of("extension:a.b/hide");
                case UBUNTU -> List.of("extension:c.d/reset");
                case CONNECTION -> List.of("extension:c.d/session");
                default -> List.of();
            }, added, g.name());
        }
        Row hide = SettingsExtensions.in(Group.LOOK, ALL).get(0);
        assertEquals("확장 · 예제\n도움말", hide.sub());
        assertTrue(hide.on());
        assertEquals(SettingsPage.Press.What.EXTENSION, SettingsPage.press(hide).what());
    }

    @Test void 마켓의_확장_화면에는_그_확장의_것이_모두_있다() {
        List<Row> rows = SettingsExtensions.of("c.d", ALL);
        assertEquals(List.of(Kind.PICK, Kind.PICK, Kind.RUN, Kind.OPEN), rows.stream().map(Row::kind).toList());
        assertEquals("둘", rows.get(0).value());
        assertEquals("도움말", rows.get(0).sub(), "여기서는 어느 확장인지 말하지 않아도 안다");
        assertEquals(io.github.gjaku1031.pocketop.text.Texts.get(R.string.feature_streaming), rows.get(3).label(), "앱의 기능은 그 기능의 이름으로");
        assertEquals("4", SettingsExtensions.of("a.b", ALL).get(1).value());
    }

    @Test void 그림_항목은_고르는_길이_생길_때까지_보이지_않는다() {
        Shown picture = item("a.b", "picture", Type.IMAGE, ExtensionSetting.Group.LOOK, "");
        assertEquals(List.of(), SettingsExtensions.of("a.b", List.of(picture)));
        assertEquals(List.of(), SettingsExtensions.in(Group.LOOK, List.of(picture)));
    }

    @Test void 쉬는_확장의_줄은_까닭을_보인다() {
        Row r = SettingsExtensions.of("a.b", List.of(new Shown(HIDE.item(), true, true))).get(0);
        assertEquals("도움말\n데스크탑이 필요해요", r.sub());
    }

    @Test void 줄에서_항목을_도로_찾는다() {
        for (Shown s : ALL) assertEquals(s, SettingsExtensions.find(SettingsExtensions.of(s.item().ext(), List.of(s)).get(0), ALL));
        assertNull(SettingsExtensions.find(SettingsExtensions.of("a.b", ALL).get(0), List.of()), "그새 지워진 확장");
    }

    // ================= 누름 =================
    private final List<Object> did = new ArrayList<>();
    private List<ExtensionSettingPresses.Choice> choices;
    private Runnable failed;
    private final ExtensionSettingPresses presses = new ExtensionSettingPresses(new ExtensionSettingPresses.Port() {
        @Override public void change(ExtensionSetting s, UnaryOperator<Object> to) { did.add(s.id() + "=" + to.apply(ALL.stream().filter(x -> x.item().equals(s)).findFirst().orElseThrow().value())); }
        @Override public void pick(String title, List<ExtensionSettingPresses.Choice> c) { choices = c; }
        @Override public void type(ExtensionSetting s, String now, Consumer<String> done) { done.accept(now + "y"); }
        @Override public void run(ExtensionRun run, Runnable f) { did.add(run.mark()); failed = f; }
        @Override public void open(String builtin) { did.add(builtin); }
        @Override public void tell(String text) { did.add(text); }
    });

    @Test void 종류마다_할_일() {
        for (Shown s : ALL) presses.press(s);
        assertEquals(List.of("hide=false", "prefix=xy", "setting-run:c.d/reset", "game-streaming"), did);
        assertEquals(List.of(false, true), choices.stream().map(ExtensionSettingPresses.Choice::on).toList());
        did.clear();
        choices.get(0).then().run();
        presses.step(HEIGHT, 1);
        presses.step(HEIGHT, -1);
        failed.run();
        assertEquals(List.of("session=a", "height=6", "height=2", "이름 reset: 실행하지 못했어요"), did);
    }
}
