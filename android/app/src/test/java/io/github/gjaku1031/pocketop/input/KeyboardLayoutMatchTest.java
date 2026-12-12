package io.github.gjaku1031.pocketop.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.view.KeyCharacterMap;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

/** 안드로이드에서 읽은 글자로 XKB 배열 고르기 (#30) */
class KeyboardLayoutMatchTest {
    private static final char NONE = KeyboardGlyphs.NONE, DEAD = KeyboardGlyphs.DEAD;
    private static final String NO_ALTGR = String.valueOf(NONE).repeat(KeyboardGlyphs.SLOTS);

    /** 자리 하나의 글자를 바꾼다 */
    private static String put(String row, int slot, char c) { return row.substring(0, slot) + c + row.substring(slot + 1); }

    private static int slot(String row, char c) {
        int i = row.indexOf(c);
        assertTrue(i >= 0, "표에 없는 글자: " + c);
        return i;
    }

    @Test void 배열마다_글자_표가_있고_줄_길이가_자리_수다() {
        assertEquals(KeyboardGlyphs.SLOTS, KeyLocations.SLOTS.length);
        Set<String> ids = new HashSet<>();
        for (KeyboardLayout l : KeyboardLayout.values()) {
            assertTrue(ids.add(l.id), "겹치는 설정 값: " + l.id);
            String[] g = l.glyphs();
            assertNotNull(g, l.id + " 의 글자 표가 없다: tools/dev/keyboard-glyphs.py 를 다시 돌린다");
            for (String row : g) assertEquals(KeyboardGlyphs.SLOTS, row.length(), l.id);
        }
    }

    @Test void 표의_글자_그대로_읽히면_그_배열이다() {
        // 기본·Shift 가 다른 배열과 똑같은 것은 앞의 것으로 간다: 그런 짝이 생기면 여기서 드러난다
        for (KeyboardLayout l : KeyboardLayout.values()) assertEquals(l, KeyboardLayoutMatch.nearest(l.glyphs()), l.id);
    }

    @Test void 안드로이드의_미국_배열은_AltGr_가_없어도_왼쪽_Alt_의_악센트가_읽혀도_미국이다() {
        String[] us = KeyboardLayout.US.glyphs();
        assertEquals(KeyboardLayout.US, KeyboardLayoutMatch.nearest(new String[] {us[0], us[1], NO_ALTGR}));
        // 안드로이드의 기본 배열(Generic.kcm): Alt+`·6·e·u·i·n 이 죽은 키, Alt+c 가 ç, Alt+s 가 ß.
        // 루마니아 배열은 숫자 줄의 AltGr 가 모두 죽은 키라, 죽은 키끼리를 세면 미국 배열이 루마니아로 간다
        String alt = NO_ALTGR;
        for (char c : "`6euin".toCharArray()) alt = put(alt, slot(us[0], c), DEAD);
        alt = put(put(alt, slot(us[0], 'c'), 'ç'), slot(us[0], 's'), 'ß');
        assertEquals(KeyboardLayout.US, KeyboardLayoutMatch.nearest(new String[] {us[0], us[1], alt}));
    }

    @Test void 기본과_Shift_가_미국과_같은_폴란드_배열은_AltGr_글자로_가른다() {
        String[] us = KeyboardLayout.US.glyphs(), pl = KeyboardLayout.PL.glyphs();
        assertEquals(us[0], pl[0]);
        assertEquals(us[1], pl[1]);
        String alt = NO_ALTGR;
        for (char c : "ąćęłńóśźż".toCharArray()) alt = put(alt, slot(pl[2], c), c);
        assertEquals(KeyboardLayout.PL, KeyboardLayoutMatch.nearest(new String[] {us[0], us[1], alt}));
    }

    @Test void AltGr_글자_하나둘로는_앞의_배열을_밀어내지_않는다() {
        String[] us = KeyboardLayout.US.glyphs(), pl = KeyboardLayout.PL.glyphs();
        String alt = put(put(NO_ALTGR, slot(pl[2], 'ą'), 'ą'), slot(pl[2], 'ę'), 'ę');
        assertEquals(KeyboardLayout.US, KeyboardLayoutMatch.nearest(new String[] {us[0], us[1], alt}));
    }

    @Test void 안드로이드와_몇_자리가_달라도_가장_가까운_배열을_고른다() {
        String[] de = KeyboardLayout.DE.glyphs();
        // 안드로이드의 독일어 배열: ^ 가 죽은 키가 아니라 글자, AltGr 는 몇 개만
        String base = put(de[0], 0, '^'), shift = put(de[1], 12, '`');
        String alt = put(put(NO_ALTGR, slot(de[0], 'q'), '@'), slot(de[0], 'e'), '€');
        assertEquals(KeyboardLayout.DE, KeyboardLayoutMatch.nearest(new String[] {base, shift, alt}));
    }

    @Test void 표에_없는_배열은_고르지_않는다() {
        // 그리스어: 숫자 줄과 문장 부호만 미국과 같다
        String[] us = KeyboardLayout.US.glyphs();
        String base = us[0], shift = us[1];
        String greek = ";ςερτυθιοπασδφγηξκλζχψωβνμ", upper = ":΅ΕΡΤΥΘΙΟΠΑΣΔΦΓΗΞΚΛΖΧΨΩΒΝΜ";
        String latin = "qwertyuiopasdfghjklzxcvbnm";
        for (int i = 0; i < latin.length(); i++) {
            int s = slot(us[0], latin.charAt(i));
            base = put(base, s, greek.charAt(i));
            shift = put(shift, s, upper.charAt(i));
        }
        assertNull(KeyboardLayoutMatch.nearest(new String[] {base, shift, NO_ALTGR}));
    }

    @Test void 글자를_거의_읽지_못한_장치는_견주지_않는다() {
        String few = "`1234567890-=" + String.valueOf(NONE).repeat(KeyboardGlyphs.SLOTS - 13);
        assertNull(KeyboardLayoutMatch.nearest(new String[] {few, few, NO_ALTGR}));
        assertNull(KeyboardLayoutMatch.nearest(null));
    }

    @Test void 안드로이드가_준_값을_표의_글자로() {
        assertEquals('ö', KeyLocations.glyph('ö'));
        assertEquals(DEAD, KeyLocations.glyph(KeyCharacterMap.COMBINING_ACCENT | 0x0301));
        assertEquals(NONE, KeyLocations.glyph(0));
        assertEquals(NONE, KeyLocations.glyph(' '));
        assertEquals(NONE, KeyLocations.glyph(0x1F600));
    }

    @Test void 고른_값이_읽은_것보다_먼저고_둘_다_없으면_미국이다() {
        assertEquals(KeyboardLayout.FR, KeyboardLayout.effective("fr", KeyboardLayout.DE));
        assertEquals(KeyboardLayout.DE, KeyboardLayout.effective(KeyboardLayout.AUTO, KeyboardLayout.DE));
        assertEquals(KeyboardLayout.US, KeyboardLayout.effective(KeyboardLayout.AUTO, null));
        assertEquals(KeyboardLayout.US, KeyboardLayout.effective("없는 값", null));
        assertEquals("ch:fr", KeyboardLayout.CH_FR.xkb());
        assertEquals("de", KeyboardLayout.DE.xkb());
    }

    @Test void 키보드가_여럿이면_미국_배열이_아닌_것을_고른_키보드를_따른다() {
        // 마우스 수신기처럼 글자판으로 잡히는 장치는 기본 배열(미국)로 남아 있다
        assertEquals(KeyboardLayout.DE, KeyboardLayoutMatch.among(java.util.Arrays.asList(KeyboardLayout.US, null, KeyboardLayout.DE, KeyboardLayout.FR)));
        assertEquals(KeyboardLayout.US, KeyboardLayoutMatch.among(java.util.Arrays.asList(null, KeyboardLayout.US)));
        assertNull(KeyboardLayoutMatch.among(java.util.Arrays.asList((KeyboardLayout) null)));
        assertNull(KeyboardLayoutMatch.among(java.util.List.of()), "바깥 키보드가 없다");
    }
}
