package io.github.gjaku1031.pocketop.terminal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** ASCII 가 아닌 글자의 폭 캐시 (#395): 한 번 잰 글자·모양은 다시 재지 않는다 */
class GlyphWidthsTest {
    private final GlyphWidths widths = new GlyphWidths();
    private int calls;

    /** 가짜 재기: 폭 = 길이×1000 + 단위 값의 합 (입력만으로 정해진다), 부른 횟수를 센다 */
    private final GlyphWidths.Measure measure = (t, s, l) -> {
        calls++;
        float w = l * 1000;
        for (int i = 0; i < l; i++) w += t[s + i];
        return w;
    };

    @Test
    void 같은_글자_같은_모양은_한_번만_잰다() {
        char[] t = "가나가".toCharArray();
        float a = widths.get(t, 0, 1, 0, measure);
        float b = widths.get(t, 2, 1, 0, measure);
        assertEquals(a, b);
        assertEquals(1, calls);
        widths.get(t, 1, 1, 0, measure);
        assertEquals(2, calls);
    }

    @Test
    void 굵게_기울임은_따로_잰다() {
        char[] t = {'가'};
        for (int style = 0; style < 4; style++) widths.get(t, 0, 1, style, measure);
        assertEquals(4, calls);
        widths.get(t, 0, 1, 3, measure);
        assertEquals(4, calls);
    }

    @Test
    void 두_단위_글자는_두_단위째까지_본다() {
        char[] a = "😀".toCharArray(), b = "😁".toCharArray();   // 😀 😁: 앞 단위가 같다
        float wa = widths.get(a, 0, 2, 0, measure), wb = widths.get(b, 0, 2, 0, measure);
        assertEquals(2, calls);
        assertEquals(measure.of(a, 0, 2), wa);
        assertEquals(measure.of(b, 0, 2), wb);
        // 한 단위만 본 같은 글자와도 섞이지 않는다
        widths.get(a, 0, 1, 0, measure);
        assertEquals(5, calls);
    }

    @Test
    void 세_단위_넘는_글자는_매번_잰다() {
        char[] t = "é̂".toCharArray();
        widths.get(t, 0, 3, 0, measure);
        widths.get(t, 0, 3, 0, measure);
        assertEquals(2, calls);
        assertEquals(0, widths.size());
    }

    @Test
    void 가득_차면_비우고_계속_맞는_값을_준다() {
        char[] t = new char[1];
        for (int i = 0; i < 5000; i++) {
            t[0] = (char) (0xAC00 + i);
            assertEquals(1000 + t[0], widths.get(t, 0, 1, 0, measure));
        }
        assertTrue(widths.size() < 4096);
        t[0] = (char) (0xAC00 + 4999);
        int before = calls;
        assertEquals(1000 + t[0], widths.get(t, 0, 1, 0, measure));
        assertEquals(before, calls);
    }

    @Test
    void 비우면_다시_잰다() {
        char[] t = {'한'};
        widths.get(t, 0, 1, 0, measure);
        widths.clear();
        widths.get(t, 0, 1, 0, measure);
        assertEquals(2, calls);
    }
}
