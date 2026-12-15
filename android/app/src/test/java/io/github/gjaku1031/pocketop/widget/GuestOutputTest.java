package io.github.gjaku1031.pocketop.widget;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.widget.WidgetValue.Tone;

import org.junit.jupiter.api.Test;

/** 게스트 명령의 출력 → 위젯 값 (확장 규격 3.6) */
class GuestOutputTest {
    private static WidgetValue ok(String s) {
        try { return GuestOutput.parse(s); } catch (GuestOutput.Unreadable e) { throw new AssertionError(s, e); }
    }

    private static void bad(String s) { assertThrows(GuestOutput.Unreadable.class, () -> GuestOutput.parse(s), s); }

    @Test void 첫_글자가_중괄호가_아니면_첫_줄이_글이다() {
        assertEquals("3 machines", ok("3 machines\nsecond\n").text());
        assertEquals("윈도우 줄", ok("윈도우 줄\r\n").text());
        assertTrue(Float.isNaN(ok("0.5").value()), "글일 뿐이다");
    }

    @Test void JSON_은_아는_키만_읽는다() {
        WidgetValue v = ok("{\"text\":\"부하\",\"value\":0.25,\"icon\":\"nf:f080\",\"tone\":\"warn\",\"color\":\"#f00\"}");
        assertEquals("부하", v.text());
        assertEquals(0.25f, v.value());
        assertEquals("\uf080", v.icon());
        assertEquals(Tone.WARN, v.tone());
        assertEquals("\udb85\udc0b", ok("{\"icon\":\"nf:F140B\"}").icon());
    }

    @Test void 글이_없으면_값을_퍼센트로_둘_다_없으면_줄표() {
        assertEquals("42%", ok("{\"value\":0.42}").text());
        assertEquals("—", ok("{\"icon\":\"nf:f080\"}").text());
        assertNull(ok("{}").icon());
    }

    @Test void 읽을_수_없는_출력은_실패다() {
        for (String s : new String[]{"", " \n ", "\u0007\u0001", "{", "{\"value\":42}", "{\"value\":\"0.5\"}", "{\"value\":-1}", "{\"text\":5}",
                "{\"icon\":\"f080\"}", "{\"icon\":\"nf:0041\"}", "{\"tone\":\"red\"}", "{\"items\":{}}", "{\"items\":[1]}"}) bad(s);
    }

    @Test void 셈의_끝자리만큼_넘은_값은_자른다() {
        assertEquals(1f, ok("{\"value\":1.0000001}").value());
        assertEquals(0f, ok("{\"value\":-0.0000001}").value());
    }

    @Test void 글은_예순네_자에서_자르고_제어_글자와_방향_글자를_뺀다() {
        assertEquals(64, ok("가".repeat(100)).text().length());
        assertEquals(64, ok("😀".repeat(100)).text().codePointCount(0, 128), "코드포인트로 센다");
        assertEquals("ab", ok("a\u001b‮b").text());
    }

    @Test void 여러_줄과_막대() {
        StringBuilder b = new StringBuilder("{\"items\":[");
        for (int i = 0; i < 12; i++) b.append(i > 0 ? "," : "").append("{\"label\":\"줄").append(i).append("\",\"value\":0.5,\"note\":\"덧\",\"tone\":\"bad\"}");
        WidgetValue v = ok(b + "]}");
        assertEquals(GuestOutput.MAX_LINES, v.lines().size());
        assertEquals(GuestOutput.MAX_BARS, v.bars().size());
        assertEquals(new WidgetValue.Line("줄0", "50%", Tone.BAD, "덧", Tone.MUTED), v.lines().get(0));
        assertEquals("50%", v.bars().get(3).text());
        assertEquals(0.5f, v.bars().get(3).total());
    }

    @Test void 지금은_보일_것이_없다() {
        assertTrue(ok("{\"hidden\":true,\"text\":\"a\"}").hidden());
        assertFalse(ok("{\"hidden\":false,\"text\":\"a\"}").hidden());
        assertFalse(ok("{\"text\":\"a\"}").hidden());
    }

    @Test void label_false_만_이름을_뺀다() {
        assertTrue(ok("{\"label\":false,\"text\":\"a\"}").bare());
        assertFalse(ok("{\"label\":true,\"text\":\"a\"}").bare());
        assertFalse(ok("{\"label\":\"false\",\"text\":\"a\"}").bare());
        assertFalse(ok("{\"text\":\"a\"}").bare());
    }

    @Test void 창의_내용은_detail_에() {
        assertNull(ok("{\"text\":\"a\"}").detail());
        WidgetValue.Detail d = ok("{\"detail\":{\"title\":\"Machines\",\"items\":[{\"label\":\"dev\",\"text\":\"12ms\",\"tone\":\"ok\",\"note\":\"x\"},{\"value\":0.5}]}}").detail();
        assertEquals("Machines", d.title());
        assertEquals(new WidgetValue.Item("dev", Float.NaN, "12ms", Tone.OK, "x"), d.items().get(0));
        assertEquals(new WidgetValue.Item("", 0.5f, "50%", Tone.NORMAL, ""), d.items().get(1));
        for (String s : new String[]{"{\"detail\":[]}", "{\"detail\":\"x\"}", "{\"detail\":{\"items\":[{\"value\":2}]}}"}) bad(s);
    }
}
