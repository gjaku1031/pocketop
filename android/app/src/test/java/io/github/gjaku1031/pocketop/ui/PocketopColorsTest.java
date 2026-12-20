package io.github.gjaku1031.pocketop.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.ui.PocketopColors.Shade;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

class PocketopColorsTest {
    private static final int WHITE = 0xFFFFFFFF, INK = 0xFF1D1D1F, LIGHT = 0xFFECECEC;

    @Test void 말풍선_면은_어느_배경색에서도_줄과_다르고_글이_읽힌다() {
        // 검정·남색, 직접 고른 색 (밝은 색은 읽히게 어둡게 맞춘 것), 밝은 카드를 적은 테마 (글이 검정)
        Random r = new Random(7);
        List<PocketopColors> all = new java.util.ArrayList<>();
        for (String name : List.of("navy", "black", "#ffffff", "#ffeb3b", "#00e5ff", "#ff4081", "#808080")) all.add(PocketopColors.of(Map.of(), Palette.pocketop(name)));
        for (int i = 0; i < 40; i++) all.add(PocketopColors.of(Map.of(), Palette.pocketop(String.format("#%06x", r.nextInt(0x1000000)))));
        all.add(PocketopColors.of(Map.of("card", LIGHT, "text", INK), WHITE));
        for (PocketopColors c : all) {
            int card = c.get(Shade.CARD), text = c.get(Shade.TEXT), popup = PocketopColors.popup(card, text);
            assertTrue(PocketopColors.contrast(text, popup) >= 4.5, Palette.hex(popup) + " 위의 글 " + Palette.hex(text));
            assertTrue(PocketopColors.contrast(popup, card) >= 1.1, "줄 " + Palette.hex(card) + " 과 말풍선 " + Palette.hex(popup) + " 이 같아 보인다");
            assertTrue(PocketopColors.contrast(PocketopColors.popupEdge(popup, text), popup) >= 1.3, "테두리가 보인다");
        }
    }

    @Test void 테마가_없으면_어느_배경색에서도_처음_색_그대로다() {
        for (String name : List.of("navy", "black", "#161618", "#0c1712", "#1a0f1b")) {
            PocketopColors c = PocketopColors.of(Map.of(), Palette.pocketop(name));
            for (Shade s : Shade.values()) if (s != Shade.BACKGROUND) assertEquals(s.plain, c.get(s), name + " " + s);
            assertEquals(Palette.pocketop(name), c.get(Shade.BACKGROUND));
        }
    }

    @Test void 적은_색은_그대로_쓰고_나머지는_처음_색이다() {
        PocketopColors c = PocketopColors.of(Map.of("card", 0xFF202020, "accent", 0xFFFF0000), Palette.CRUST);
        assertEquals(0xFF202020, c.get(Shade.CARD));
        assertEquals(0xFFFF0000, c.get(Shade.ACCENT));
        assertEquals(Palette.TEXT, c.get(Shade.TEXT));
        assertEquals(Palette.GREEN, c.get(Shade.OK));
    }

    /** 규격의 예제 테마 'pocketop-only' 가 이렇다 */
    @Test void 밝은_바탕과_어두운_글만_적으면_타일도_밝아진다() {
        PocketopColors c = PocketopColors.of(Map.of("text", INK), LIGHT);
        assertEquals(INK, c.get(Shade.TEXT));
        assertTrue(PocketopColors.contrast(INK, c.get(Shade.CARD)) >= PocketopColors.READABLE);
        assertNotEquals(LIGHT, c.get(Shade.CARD));
        assertNotEquals(c.get(Shade.CARD), c.get(Shade.SELECTED));
        assertTrue(PocketopColors.contrast(c.get(Shade.OK), c.get(Shade.CARD)) >= PocketopColors.VISIBLE, "켜짐 표시가 보인다");
    }

    @Test void 밝은_테마_위에_사람이_검은_바탕을_고르면_글이_밝아진다() {
        PocketopColors c = PocketopColors.of(Map.of("text", INK, "card", WHITE), 0xFF000000);
        assertEquals(WHITE, c.get(Shade.TEXT));
        assertTrue(PocketopColors.contrast(WHITE, c.get(Shade.CARD)) >= PocketopColors.READABLE);
    }

    @Test void 글이_안_보이는_머리줄은_칠하지_않는다() {
        assertEquals(0, PocketopColors.of(Map.of("text", INK, "bar", 0xFF000000), LIGHT).get(Shade.BAR));
        assertEquals(WHITE, PocketopColors.of(Map.of("text", INK, "bar", WHITE), LIGHT).get(Shade.BAR));
    }

    @Test void 어떤_색을_적어도_글은_읽힌다() {
        Random r = new Random(43);
        String[] names = {"text", "card", "selected", "bar", "accent", "subtext"};
        for (int n = 0; n < 20000; n++) {
            Map<String, Integer> m = new HashMap<>();
            for (String name : names) if (r.nextBoolean()) m.put(name, 0xFF000000 | r.nextInt(1 << 24));
            int bg = 0xFF000000 | r.nextInt(1 << 24);
            PocketopColors c = PocketopColors.of(m, bg);
            assertTrue(PocketopColors.contrast(c.get(Shade.TEXT), bg) >= PocketopColors.READABLE_ON_BACKGROUND, () -> m + " " + Palette.hex(bg));
            for (Shade s : List.of(Shade.CARD, Shade.SELECTED, Shade.BUTTON))
                assertTrue(PocketopColors.contrast(c.get(Shade.TEXT), c.get(s)) >= PocketopColors.READABLE, () -> s + " " + m + " " + Palette.hex(bg));
        }
    }

    @Test void 경고의_색은_테마가_숨길_수_없다() {
        for (String name : List.of("warn", "bad")) {
            PocketopColors c = PocketopColors.of(Map.of("text", INK, "card", WHITE, name, WHITE), LIGHT);
            for (Shade s : Shade.values()) if (s.word.equals(name)) {
                assertTrue(PocketopColors.contrast(c.get(s), c.get(Shade.CARD)) >= PocketopColors.VISIBLE, s.name());
                assertTrue(PocketopColors.contrast(c.get(s), LIGHT) >= PocketopColors.VISIBLE, s.name());
            }
        }
    }

    /** 예제(시험 자료 pocketop-colors-examples.json, 옛 확장 규격의 colors.json 예제)의 줄마다 적힌 대로 바꾸고 흐리다고 본다 */
    @Test void 예제와_같은_색을_바꾸고_같은_색을_흐리다고_본다() throws Exception {
        JSONArray rows = new JSONArray(Files.readString(Path.of("src/test/resources/pocketop-colors-examples.json")));
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i), colors = row.getJSONObject("colors");
            Map<String, Integer> declared = new HashMap<>();
            for (Iterator<String> names = colors.keys(); names.hasNext(); ) { String name = names.next(); declared.put(name, PocketopColors.parse(colors.getString(name))); }
            Integer back = declared.remove("background");
            int background = back == null ? Palette.CRUST : back;
            PocketopColors c = PocketopColors.of(declared, background);
            Set<String> faint = new HashSet<>();
            for (Shade s : List.of(Shade.SUBTEXT, Shade.ACCENT, Shade.OK, Shade.SPECIAL))
                if (declared.containsKey(s.word) && Math.min(PocketopColors.contrast(c.get(s), c.get(Shade.CARD)), PocketopColors.contrast(c.get(s), background)) < PocketopColors.VISIBLE) faint.add(s.word);
            assertEquals(words(row, "fixed"), Set.copyOf(PocketopColors.fixed(declared, background)), row.getString("name"));
            assertEquals(words(row, "faint"), faint, row.getString("name"));
        }
    }

    private static Set<String> words(JSONObject row, String key) throws JSONException {
        Set<String> out = new HashSet<>();
        JSONArray a = row.getJSONArray(key);
        for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        return out;
    }

    @Test void 처음_강조색_위의_글은_지금처럼_어둡다() {
        PocketopColors c = PocketopColors.of(Map.of(), Palette.CRUST);
        for (Shade s : List.of(Shade.ACCENT, Shade.WARN, Shade.OK)) assertEquals(Palette.CRUST, PocketopColors.ink(c.get(s)), s.name());
        assertEquals(WHITE, PocketopColors.ink(0xFF0040A0));
    }

    @Test void 저장한_글을_다시_읽는다() {
        Map<String, Integer> m = PocketopColors.read("card=#ffffff text=#1D1D1f 이상한것 bad=red");
        assertEquals(Map.of("card", WHITE, "text", INK), m);
        assertEquals(m, PocketopColors.read(PocketopColors.write(m)));
        assertEquals(Map.of(), PocketopColors.read(""));
        assertNull(PocketopColors.parse("#fff"));
    }
}
