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
        WidgetChip end = new WidgetChip("ssh/other", e.start(), e.w(), e.ops(), e.spin(), e.press(), e.panel(), "Other");
        JSONObject o = new JSONObject(DesktopBar.body(DesktopBarTest.FAKE, "dev", false, null, null, "12:00", new long[3], new DesktopBar.PanelOps[]{start.panel(), null, null}, DesktopBar.Anim.NONE, MediaInUse.Snapshot.NONE, List.of("pocketop/bar-connect", start.id(), end.id(), "pocketop/bar-clock"), List.of(start, end)));
        JSONArray c = o.getJSONArray("chips");
        assertEquals("connect", c.getJSONObject(0).getString("id"));
        assertEquals("ssh/link start true", c.getJSONObject(1).getString("id") + " " + c.getJSONObject(1).getString("side") + " " + c.getJSONObject(1).getBoolean("press"));
        assertEquals("end true", c.getJSONObject(2).getString("side") + " " + c.getJSONObject(2).getBoolean("press"));
        assertEquals("clock", c.getJSONObject(3).getString("id"));
        assertTrue(o.getJSONObject("panels").has("ssh/link"));
        assertTrue(c.getJSONObject(1).isNull("tip"));
        assertEquals("Other", c.getJSONObject(2).getString("tip"));
    }

    /** 서버 칩과 서버 상태 칩 (#ssh): 이름 없이 값만, 이름은 마우스를 올리면 */
    @Test void label_false_면_이름을_빼고_툴팁에_둔다() throws Exception {
        String load = "{\"icon\":\"nf:f013\",\"label\":false,\"items\":[{\"label\":\"CPU\",\"value\":0.37},{\"label\":\"메모리\",\"value\":0.15}]}";
        WidgetChip c = chip(Shape.BARS, "서버 상태", load);
        assertEquals(List.of("CPU", "37%", "메모리", "15%"), texts(c));
        assertEquals("서버 상태", c.tip());
        assertTrue(c.w() < chip(Shape.BARS, "서버 상태", load.replace("\"label\":false,", "")).w());
        WidgetChip link = chip(Shape.CHIP, "서버", "{\"icon\":\"nf:f233\",\"text\":\"w8box\",\"label\":false}");
        assertEquals(List.of("w8box"), texts(link));
        assertEquals("서버", link.tip());
        assertNull(chip(Shape.CHIP, "서버", "{\"text\":\"w8box\"}").tip(), "이름이 칩에 있으면 툴팁은 없다");
        assertNull(chip(Shape.CHIP, null, "{\"text\":\"w8box\",\"label\":false}").tip());
        WidgetChip stopped = WidgetChip.of(DesktopBarTest.FAKE, shown(Slot.BAR_END, Shape.CHIP, "서버", "{\"text\":\"w8box\",\"label\":false}", WidgetEngine.Failure.EXIT), false);
        assertEquals(List.of("서버", "!"), texts(stopped), "멈추면 무엇이 멈췄는지 이름을 쓴다");
    }

    @Test void 앱이_머신을_보지_않으면_연결_칩이_없다() throws Exception {
        JSONObject o = new JSONObject(DesktopBar.body(DesktopBarTest.FAKE, null, false, null, null, "12:00", new long[3], new DesktopBar.PanelOps[3], DesktopBar.Anim.NONE, MediaInUse.Snapshot.NONE, List.of("pocketop/bar-connect", "pocketop/bar-clock"), List.of()));
        assertEquals("clock", o.getJSONArray("chips").getJSONObject(0).getString("id"));
    }

    private static JSONObject barChip(WidgetChip c, DesktopBar.Anim anim) throws Exception {
        JSONObject o = new JSONObject(DesktopBar.body(DesktopBarTest.FAKE, null, false, null, null, "12:00", new long[3], new DesktopBar.PanelOps[3], anim, MediaInUse.Snapshot.NONE, List.of(c.id()), List.of(c)));
        return o.getJSONArray("chips").getJSONObject(0);
    }

    private static final DesktopBar.Anim FRONT = DesktopBar.Anim.of(Double.NaN, false);

    /** 확장 ssh 의 서버 칩: 이전의 머신 칩처럼 맨 앞에 톱니바퀴 */
    @Test void 막대_칩의_아이콘은_이름보다_앞이고_톱니바퀴는_앱의_그림이다() throws Exception {
        JSONArray ops = chip(Shape.BARS, "서버 상태", "{\"icon\":\"nf:f013\",\"items\":[{\"label\":\"CPU\",\"value\":0.2}]}").ops().ops();
        float cx = TopBarLayout.CHIP_PAD / 2 + TopBarLayout.ICON_W / 2, cy = TopBarLayout.HEIGHT / 2f;
        PaintOps gear = new PaintOps(DesktopBarTest.FAKE);
        MeterPaint.gear(gear, cx, cy, TopBarLayout.CHIP_TEXT, Palette.SUBTEXT0);
        for (int i = 0; i < gear.ops().length(); i++) assertEquals(gear.ops().get(i).toString(), ops.get(i + 1).toString(), "바탕 바로 뒤");
        assertEquals("서버 상태", ops.getJSONArray(gear.ops().length() + 1).getString(1));
    }

    @Test void spin_을_켠_값은_아이콘이_돈다() throws Exception {
        WidgetChip on = chip(Shape.BARS, null, "{\"icon\":\"nf:f233\",\"spin\":true,\"items\":[{\"label\":\"CPU\",\"value\":0.4}]}");
        assertTrue(barChip(on, FRONT).getJSONObject("anim").getBoolean("spin"));
        JSONArray k = on.ops().ops().getJSONArray(1);
        assertEquals("[\"k\",\"spin\",19,17]", k.toString(), "아이콘의 가운데를 축으로");
        assertEquals("[\"k\",\"\",0,0]", on.ops().ops().getJSONArray(3).toString(), "아이콘만 돈다");
        for (Shape s : List.of(Shape.ICON, Shape.CHIP)) assertTrue(barChip(chip(s, null, "{\"icon\":\"nf:f233\",\"spin\":true}"), FRONT).getJSONObject("anim").getBoolean("spin"), s.name());
    }

    @Test void 돌_것이_없으면_멈춰_있다() throws Exception {
        for (String out : List.of("{\"icon\":\"nf:f013\"}", "{\"icon\":\"nf:f013\",\"spin\":false}", "{\"icon\":\"nf:f013\",\"spin\":1}", "{\"spin\":true}"))
            assertFalse(barChip(chip(Shape.CHIP, null, out), FRONT).getJSONObject("anim").getBoolean("spin"), out);
        String busy = "{\"icon\":\"nf:f013\",\"spin\":true}";
        assertFalse(barChip(chip(Shape.TEXT, null, busy), FRONT).getJSONObject("anim").getBoolean("spin"), "아이콘을 그리지 않는 모양");
        assertFalse(barChip(WidgetChip.of(DesktopBarTest.FAKE, shown(Slot.BAR_END, Shape.CHIP, null, busy, WidgetEngine.Failure.EXIT), false), FRONT).getJSONObject("anim").getBoolean("spin"), "멈춘 위젯");
        assertFalse(barChip(chip(Shape.CHIP, null, busy), DesktopBar.Anim.NONE).getJSONObject("anim").getBoolean("spin"), "데스크탑이 뒤에 있으면 다시 그리지 않는다");
    }

    /** 진짜 Plasma 에서 도는지 보는 시험(tools/rootfs/desktop-ext-test.sh motion)이 쓰는 값은 앱이 쓰는 것 그대로다. 그리기를 바꿨으면 이 글로 그 파일을 고친다 */
    @Test void 움직임_시험의_값_파일은_앱이_쓴_것이다() throws Exception {
        WidgetChip gear = WidgetChip.of(DesktopBarTest.FAKE, shown(Slot.BAR_END, Shape.BARS, "서버 상태",
                "{\"icon\":\"nf:f013\",\"spin\":true,\"items\":[{\"label\":\"CPU\",\"value\":0.4},{\"label\":\"메모리\",\"value\":0.5}]}", null), false);
        String now = DesktopBar.body(DesktopBarTest.FAKE, null, false, null, TopBarLine.usage(DesktopBarTest.USAGE), "12.06 17:13 (일)", new long[]{0, 0, 0}, new DesktopBar.PanelOps[3],
                DesktopBar.Anim.of(Double.NaN, true), MediaInUse.Snapshot.NONE, List.of(gear.id(), "pocketop/bar-usage", "pocketop/bar-clock"), List.of(gear));
        JSONObject kept = new JSONObject(java.nio.file.Files.readString(java.nio.file.Path.of("../../tools/rootfs/plasma-container/motion.json")));
        assertEquals(new JSONObject(now).toString(), kept.toString());
    }
}
