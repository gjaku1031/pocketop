package io.github.gjaku1031.pocketop.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.media.MediaInUse;
import io.github.gjaku1031.pocketop.widget.GuestOutput;
import io.github.gjaku1031.pocketop.widget.Widget;
import io.github.gjaku1031.pocketop.widget.Widget.Shape;
import io.github.gjaku1031.pocketop.widget.Widget.Slot;
import io.github.gjaku1031.pocketop.widget.WidgetEngine;
import io.github.gjaku1031.pocketop.widget.WidgetValue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 확장의 위젯을 데스크탑 막대의 칩으로 (규격 3.6) */
class WidgetChipTest {
    private static WidgetEngine.Shown shown(Slot slot, Shape shape, String label, String out, WidgetEngine.Failure why) throws Exception {
        Widget w = new Widget("ssh/link", slot, shape, label, new Widget.Command(List.of("x"), 5, Map.of()));
        return new WidgetEngine.Shown(w, out == null ? WidgetValue.NONE : GuestOutput.parse(out), List.of(), why);
    }

    private static WidgetChip chip(Shape shape, String label, String out) throws Exception {
        return WidgetChip.of(DesktopBarTest.FAKE, shown(Slot.BAR_START, shape, label, out, null), false);
    }

    private static List<String> all(JSONArray ops, String kind, int at) throws Exception {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < ops.length(); i++) if (ops.getJSONArray(i).getString(0).equals(kind)) out.add(ops.getJSONArray(i).get(at).toString());
        return out;
    }

    private static List<String> texts(WidgetChip c) throws Exception { return all(c.ops().ops(), "t", 1); }

    @Test void 연결_칩의_글은_앱의_연결_칩과_같은_그림이다() throws Exception {
        WidgetChip c = chip(Shape.CHIP, null, "dev");
        assertEquals(DesktopBar.connectChip(DesktopBarTest.FAKE, "dev").getJSONArray("ops").toString(), c.ops().ops().toString());
        assertTrue(c.start());
        assertFalse(c.press(), "누르면 할 일이 없다");
        assertNull(c.panel());
    }

    /** 앱의 머신 칩처럼: 아이콘, 막대 둘, 덧붙임 */
    @Test void 머신_칩의_꼴() throws Exception {
        WidgetChip c = chip(Shape.BARS, null, "{\"icon\":\"nf:f013\",\"text\":\"?\",\"items\":[{\"label\":\"CPU\",\"value\":0.2},{\"label\":\"RAM\",\"value\":0.9,\"tone\":\"bad\"}]}");
        assertEquals(List.of("CPU", "20%", "RAM", "90%", "?"), texts(c));
        assertEquals(1, all(c.ops().ops(), "p", 0).size(), "아이콘은 다각형으로 간다: 게스트에 아이콘 글꼴이 없다");
        assertTrue(all(c.ops().ops(), "r", 6).contains(Palette.hex(Palette.RED)));
        assertEquals(c.w(), chip(Shape.BARS, null, "{\"icon\":\"nf:f013\",\"text\":\"?\",\"items\":[{\"label\":\"CPU\",\"value\":1},{\"label\":\"RAM\",\"value\":0}]}").w(), "값이 바뀌어도 폭은 그대로");
    }

    @Test void 이름은_한_번만() throws Exception {
        assertEquals(List.of("Disk", "42%"), texts(chip(Shape.BAR, "Disk", "{\"value\":0.42}")));
        assertEquals(List.of("Disk", "42%"), texts(chip(Shape.BARS, "Disk", "{\"value\":0.42}")));
        assertEquals(List.of("Disk", "42%"), texts(chip(Shape.TEXT, "Disk", "{\"value\":0.42}")));
        assertEquals(List.of(), texts(chip(Shape.ICON, null, "{\"icon\":\"nf:f013\",\"text\":\"x\"}")));
    }

    @Test void 긴_글은_잘려_막대를_다_쓰지_못한다() throws Exception {
        WidgetChip c = chip(Shape.TEXT, "이름".repeat(40), "가".repeat(64));
        assertTrue(c.w() <= 2 * WidgetChip.TEXT_MAX + TopBarLayout.CHIP_PAD + TopBarLayout.METER_INNER, "" + c.w());
        assertTrue(texts(c).stream().allMatch(t -> t.endsWith("…")));
    }

    @Test void 멈추면_경고이고_누를_수_있다() throws Exception {
        WidgetChip c = WidgetChip.of(DesktopBarTest.FAKE, shown(Slot.BAR_END, Shape.BAR, "Disk", "{\"value\":0.42,\"detail\":{}}", WidgetEngine.Failure.EXIT), false);
        assertEquals(List.of("Disk", "!"), texts(c));
        assertTrue(c.press());
        assertNull(c.panel(), "옛 값의 창은 열지 않는다: 누르면 다시 돈다");
        assertFalse(c.start());
    }

    @Test void 창은_줄마다_이름_글_막대_덧붙임() throws Exception {
        WidgetChip c = chip(Shape.CHIP, null, "{\"text\":\"dev\",\"detail\":{\"title\":\"Machines\",\"items\":[{\"label\":\"dev\",\"text\":\"12ms\",\"tone\":\"ok\",\"note\":\"Ubuntu\"},{\"label\":\"CPU\",\"value\":0.2}]}}");
        assertTrue(c.press());
        assertEquals(List.of("Machines", "12ms", "dev", "Ubuntu", "20%", "CPU"), all(c.panel().ops, "t", 1));
        assertEquals(WidgetChip.PANEL_W, c.panel().w);
        assertTrue(chip(Shape.CHIP, null, "{\"detail\":{}}").panel().h < c.panel().h, "줄이 없으면 없다고 적은 낮은 창");
    }

    @Test void 앱의_칩_사이에_자리와_함께_실린다() throws Exception {
        WidgetChip start = chip(Shape.CHIP, null, "{\"text\":\"dev\",\"detail\":{}}");
        WidgetChip e = WidgetChip.of(DesktopBarTest.FAKE, shown(Slot.BAR_END, Shape.TEXT, null, null, null), true);
        WidgetChip end = new WidgetChip("ssh/other", e.start(), e.w(), e.ops(), e.press(), e.panel());
        JSONObject o = new JSONObject(DesktopBar.body(DesktopBarTest.FAKE, "dev", false, null, null, "12:00", new long[3], new DesktopBar.PanelOps[]{start.panel(), null, null}, DesktopBar.Anim.NONE, MediaInUse.Snapshot.NONE, List.of("pocketop/bar-connect", start.id(), end.id(), "pocketop/bar-clock"), List.of(start, end)));
        JSONArray c = o.getJSONArray("chips");
        assertEquals("connect", c.getJSONObject(0).getString("id"));
        assertEquals("ssh/link start true", c.getJSONObject(1).getString("id") + " " + c.getJSONObject(1).getString("side") + " " + c.getJSONObject(1).getBoolean("press"));
        assertEquals("end true", c.getJSONObject(2).getString("side") + " " + c.getJSONObject(2).getBoolean("press"));
        assertEquals("clock", c.getJSONObject(3).getString("id"));
        assertTrue(o.getJSONObject("panels").has("ssh/link"));
    }

    @Test void 앱이_머신을_보지_않으면_연결_칩이_없다() throws Exception {
        JSONObject o = new JSONObject(DesktopBar.body(DesktopBarTest.FAKE, null, false, null, null, "12:00", new long[3], new DesktopBar.PanelOps[3], DesktopBar.Anim.NONE, MediaInUse.Snapshot.NONE, List.of("pocketop/bar-connect", "pocketop/bar-clock"), List.of()));
        assertEquals("clock", o.getJSONArray("chips").getJSONObject(0).getString("id"));
    }
}
