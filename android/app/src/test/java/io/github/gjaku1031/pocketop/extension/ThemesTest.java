package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.widget.Widget;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 테마를 입히고 벗기면 처음과 같다 (규격 3.7). 데스크탑의 파일은 tools/rootfs/ext_engine_theme_test.py 가 본다 */
class ThemesTest {
    private static final String LAYOUT = "pocketop/clock,pocketop/battery,-pocketop/usage";

    /** 데스크탑: 입은 테마의 이름 하나 */
    private static final class FakeDesktop implements Themes.Desktop {
        boolean ready = true;
        String on;
        List<String> changed = List.of();
        /** 이 이름의 테마는 입히지 못한다 */
        String fails = "";
        boolean offFails;
        final List<String> calls = new ArrayList<>();

        @Override public boolean ready() { return ready; }
        @Override public List<String> changed() { return changed; }

        @Override public List<String> on(Theme t, boolean again) throws IOException {
            calls.add("on " + t.key() + (again ? " again" : ""));
            assertNull(on, "입힌 채로 또 입힘");
            if (t.id().equals(fails)) throw new IOException("apply 실패");
            on = t.key() + " " + t.version();
            return List.of();
        }

        @Override public List<String> off(boolean keep) throws IOException {
            calls.add("off" + (keep ? " keep" : ""));
            if (offFails) throw new IOException("off 실패");
            on = null;
            return List.of();
        }
    }

    private final FakePocketop phone = new FakePocketop();
    private final FakeDesktop desktop = new FakeDesktop();
    private final List<Theme> installed = new ArrayList<>();
    private final Themes themes = new Themes(phone, desktop, new Themes.Installed() {
        @Override public List<Theme> themes() { return installed; }
        @Override public java.util.Collection<Widget> widgets() { return io.github.gjaku1031.pocketop.widget.BuiltinWidgets.ALL; }
    });
    private Map<String, String> before;

    private static Theme light(String version, int card) {
        return new Theme("theme-mac", "light", version, "Mac", new TreeMap<>(Map.of("background", 0xFFECECEC, "text", 0xFF1D1D1F, "card", card)), "mono",
                new File("pocketop.png"), Map.of(Widget.Slot.PHONE_SIDE, List.of("pocketop/usage", "other/none")), true);
    }

    private static Theme small(String id, boolean desktop) {
        return new Theme("theme-mac", id, "1.0.0", id, new TreeMap<>(Map.of("background", 0xFF102030)), null, null, Map.of(), desktop);
    }

    @BeforeEach void make() {
        phone.saved.put(PocketopSettings.WIDGETS, LAYOUT);
        phone.saved.put(PocketopSettings.PHONE_COLOR, "black");
        before = new TreeMap<>(phone.saved);
        installed.add(light("1.0.0", 0xFFFFFFFF));
        installed.add(small("night", true));
        installed.add(small("phone", false));
    }

    private void asBefore() {
        assertEquals(before, phone.saved);
        assertTrue(phone.pictures.isEmpty());
        assertNull(desktop.on);
    }

    private WornTheme worn() { return WornTheme.read(phone.get(PocketopSettings.THEME)); }

    @Test void 다른_기기로_옮길_값은_입기_전의_것이다() throws Exception {
        assertEquals(before, WornTheme.without(phone.saved), "입은 것이 없으면 그대로");
        new WallpaperTurns(phone).set("sky", "/one.png", new File("one.png"), true, Map.of());
        assertEquals(before, WornTheme.without(phone.saved), "배경 그림은 이 기기에 있다");
        themes.wear("theme-mac/light", false);
        assertEquals(before, WornTheme.without(phone.saved));
        phone.saved.put(PocketopSettings.PHONE_COLOR, "plum");
        Map<String, Object> mine = new TreeMap<>(before);
        mine.put(PocketopSettings.PHONE_COLOR, "plum");
        assertEquals(mine, WornTheme.without(phone.saved), "입힌 뒤에 사람이 고른 것");
        phone.saved.remove(PocketopSettings.WIDGETS);
        mine.remove(PocketopSettings.WIDGETS);
        assertEquals(mine, WornTheme.without(phone.saved));
    }

    /** 끊긴 자리를 흉내 낸다: 기록만 그 상태로 */
    private void cut(WornTheme w) { phone.saved.put(PocketopSettings.THEME, w.write()); }

    @Test void 입혔다_벗기면_처음과_같다() throws Exception {
        themes.wear("theme-mac/light", false);
        assertEquals("#ececec", phone.get(PocketopSettings.PHONE_COLOR));
        assertEquals("mono", phone.get(PocketopSettings.PHONE_FONT));
        assertEquals("kept-pocketop.png", phone.get(PocketopSettings.PHONE_WALLPAPER));
        assertEquals("pocketop/usage,-pocketop/clock,-pocketop/battery,-pocketop/usage-detail,-pocketop/alerts", phone.get(PocketopSettings.WIDGETS));
        assertEquals("theme-mac/light 1.0.0", desktop.on);
        assertEquals(List.of(), themes.changed());
        themes.takeOff(false);
        asBefore();
        assertEquals(List.of(), themes.takeOff(false), "입은 것이 없어도 된다");
    }

    @Test void 바뀐_것만_묻고_답대로_한다() throws Exception {
        for (boolean keep : new boolean[] {false, true}) {
            themes.wear("theme-mac/light", false);
            phone.saved.put(PocketopSettings.PHONE_COLOR, "navy");
            desktop.changed = List.of("~/.config/kdeglobals");
            assertEquals(List.of("폰 화면의 색", "~/.config/kdeglobals"), themes.changed());
            themes.takeOff(keep);
            if (keep) before.put(PocketopSettings.PHONE_COLOR, "navy");
            asBefore();
        }
        assertTrue(desktop.calls.contains("off keep"));
    }

    @Test void 확장을_더_깔아_늘어난_배치는_바뀐_것이_아니다() throws Exception {
        themes.wear("theme-mac/light", false);
        phone.saved.merge(PocketopSettings.WIDGETS, ",other/new", String::concat);
        desktop.changed = List.of();
        assertEquals(List.of(), themes.changed());
        phone.saved.put(PocketopSettings.WIDGETS, LAYOUT);
        assertEquals(List.of("위젯 배치"), themes.changed());
    }

    @Test void 다른_테마로_바꿔도_처음_값을_기억한다() throws Exception {
        themes.wear("theme-mac/light", false);
        themes.wear("theme-mac/night", false);
        assertEquals("#102030", phone.get(PocketopSettings.PHONE_COLOR));
        assertNull(phone.get(PocketopSettings.PHONE_FONT));
        assertEquals(LAYOUT, phone.get(PocketopSettings.WIDGETS));
        assertTrue(phone.pictures.isEmpty());
        themes.wear("theme-mac/phone", false);
        assertNull(desktop.on);
        themes.takeOff(false);
        asBefore();
    }

    @Test void 입히지_못하면_하기_전_그대로다() throws Exception {
        desktop.fails = "night";
        assertThrows(IOException.class, () -> themes.wear("theme-mac/night", false));
        asBefore();
        themes.wear("theme-mac/light", false);
        Map<String, String> dressed = new TreeMap<>(phone.saved);
        assertThrows(IOException.class, () -> themes.wear("theme-mac/night", false));
        assertEquals(dressed, phone.saved);
        assertEquals("theme-mac/light 1.0.0", desktop.on);
        assertThrows(IOException.class, () -> themes.wear("theme-mac/gone", false));
        installed.add(new Theme("theme-mac", "bad", "1.0.0", "bad", Map.of(), null, new File("broken.png"), Map.of(), true));
        assertThrows(IOException.class, () -> themes.wear("theme-mac/bad", false));
        assertEquals(dressed, phone.saved);
        themes.takeOff(false);
        asBefore();
    }

    @Test void 끊긴_일은_상태대로_끝낸다() throws Exception {
        cut(new WornTheme("theme-mac/light", WornTheme.State.PUTTING, false, true, Map.of(), Map.of()));
        desktop.on = "half";
        assertTrue(themes.unfinished());
        themes.settle();
        asBefore();

        themes.wear("theme-mac/light", false);
        Map<String, String> dressed = new TreeMap<>(phone.saved);
        cut(worn().with(WornTheme.State.AGAIN, false));
        themes.settle();
        assertEquals(dressed, phone.saved);
        assertEquals("theme-mac/light 1.0.0", desktop.on);

        desktop.offFails = true;
        assertEquals(1, themes.takeOff(false).size(), "데스크탑을 못 되돌린 것을 알린다");
        assertEquals(WornTheme.State.TAKING, worn().state());
        assertEquals("black", phone.get(PocketopSettings.PHONE_COLOR), "폰은 되돌렸다");
        desktop.offFails = false;
        themes.settle();
        asBefore();
    }

    @Test void 확장을_올리면_새_판을_입고_사람이_바꾼_것은_둔다() throws Exception {
        themes.wear("theme-mac/light", false);
        phone.saved.put(PocketopSettings.PHONE_FONT, "serif");
        Themes.Held held = themes.hold(List.of("theme-mac"), false);
        assertNull(desktop.on);
        assertEquals("serif", phone.get(PocketopSettings.PHONE_FONT), "올리는 동안 폰 화면은 그대로");
        installed.set(0, light("1.1.0", 0xFFF0F0F0));
        held.release();
        assertEquals("theme-mac/light 1.1.0", desktop.on);
        assertTrue(phone.get(PocketopSettings.PHONE_COLORS).contains("card=#f0f0f0"), phone.get(PocketopSettings.PHONE_COLORS));
        assertEquals("serif", phone.get(PocketopSettings.PHONE_FONT));
        themes.takeOff(false);
        asBefore();
    }

    @Test void 확장이_고른_배경은_테마를_입고_벗어도_제_차례에_남는다() throws Exception {
        WallpaperTurns turns = new WallpaperTurns(phone);
        turns.set("sky", "/one.png", new File("one.png"), true, Map.of());
        before = new TreeMap<>(phone.saved);
        themes.wear("theme-mac/light", false);
        assertEquals("kept-pocketop.png", phone.get(PocketopSettings.PHONE_WALLPAPER), "나중에 입힌 테마의 것");
        themes.takeOff(false);
        assertEquals(before, phone.saved);

        themes.wear("theme-mac/light", false);
        turns.set("sky", "/two.png", new File("two.png"), true, Map.of());
        assertEquals(List.of(), themes.changed(), "배경은 차례대로 돌아가니 묻지 않는다");
        Themes.Held held = themes.hold(List.of("theme-mac"), false);
        installed.set(0, light("1.1.0", 0xFFF0F0F0));
        held.release();
        assertEquals("kept-two.png", phone.get(PocketopSettings.PHONE_WALLPAPER), "새 판을 다시 입혀도 사람이 고른 것을 가리지 않는다");
        themes.wear("theme-mac/night", false);
        assertEquals(Map.of("sky", "/two.png"), turns.sources(), "배경이 없는 테마로 바꿈");
        assertEquals("kept-two.png", phone.get(PocketopSettings.PHONE_WALLPAPER));
    }

    @Test void 확장이_없어지면_벗는다() throws Exception {
        themes.wear("theme-mac/light", false);
        assertEquals(List.of(), themes.hold(List.of("other"), false).release());
        assertEquals("theme-mac/light 1.0.0", desktop.on, "남의 확장을 지울 때는 그대로");
        Themes.Held held = themes.hold(List.of("other", "theme-mac"), false);
        installed.clear();
        held.release();
        asBefore();
    }

    @Test void 새_판을_입히지_못하면_벗기고_알린다() throws Exception {
        themes.wear("theme-mac/light", false);
        Themes.Held held = themes.hold(List.of("theme-mac"), false);
        desktop.fails = "light";
        assertEquals(1, held.release().size());
        asBefore();
    }

    @Test void 데스크탑이_없는_폰에서는_폰_화면만() throws Exception {
        desktop.ready = false;
        themes.wear("theme-mac/light", false);
        assertEquals("mono", phone.get(PocketopSettings.PHONE_FONT));
        themes.takeOff(false);
        asBefore();
        assertEquals(List.of(), desktop.calls);
    }

    @Test void 기록은_쓴_대로_읽힌다() {
        Map<String, String> was = new TreeMap<>(Map.of("a", "1"));
        was.put("b", null);
        WornTheme w = new WornTheme("theme-mac/light", WornTheme.State.TAKING, true, true, was, new TreeMap<>(Map.of("a", "2", "b", "3")));
        assertEquals(w, WornTheme.read(w.write()));
        for (String bad : new String[] {null, "", "{}", "x", w.write().replace("TAKING", "OTHER"), w.write().replace("theme-mac/light", "../x")}) assertNull(WornTheme.read(bad));
    }
}
