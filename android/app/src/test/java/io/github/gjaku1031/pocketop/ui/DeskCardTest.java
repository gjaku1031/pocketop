package io.github.gjaku1031.pocketop.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.media.MediaInUse;
import io.github.gjaku1031.pocketop.widget.GuestOutput;
import io.github.gjaku1031.pocketop.widget.Widget;
import io.github.gjaku1031.pocketop.widget.Widget.Shape;
import io.github.gjaku1031.pocketop.widget.WidgetEngine;
import io.github.gjaku1031.pocketop.widget.WidgetValue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 데스크탑 바탕 위의 카드 (#160) */
class DeskCardTest {
    private static DeskCard card(Shape shape, String label, String out, List<Float> history, WidgetEngine.Failure why) throws Exception {
        Widget w = new Widget("ssh/link", Widget.Slot.DESKTOP, shape, label, new Widget.Command(List.of("x"), 5, Map.of()));
        return DeskCard.of(DesktopBarTest.FAKE, new WidgetEngine.Shown(w, out == null ? WidgetValue.NONE : GuestOutput.parse(out), history, why), false);
    }

    private static List<String> all(DeskCard c, String kind, int at) throws Exception {
        List<String> out = new ArrayList<>();
        JSONArray ops = c.ops().ops();
        for (int i = 0; i < ops.length(); i++) if (ops.getJSONArray(i).getString(0).equals(kind)) out.add(ops.getJSONArray(i).get(at).toString());
        return out;
    }

    private static List<String> texts(DeskCard c) throws Exception { return all(c, "t", 1); }

    @Test void 모든_모양을_그리고_그림은_카드를_넘지_않는다() throws Exception {
        for (Shape s : Shape.values()) for (String out : new String[]{null, "{\"text\":\"" + "가".repeat(60) + "\",\"value\":0.4,\"icon\":\"nf:f013\",\"items\":[{\"label\":\"" + "a".repeat(60) + "\",\"value\":0.2,\"text\":\"b\",\"note\":\"c\"}]}"}) {
            DeskCard c = card(s, "이름", out, List.of(0f, 1f, 0.5f), null);
            JSONArray ops = c.ops().ops();
            assertEquals("r", ops.getJSONArray(0).getString(0), "바탕이 먼저다");
            assertFalse(texts(c).isEmpty(), s.toString());
            for (int i = 0; i < ops.length(); i++) {
                JSONArray o = ops.getJSONArray(i);
                if (o.getString(0).equals("r")) assertTrue(o.getDouble(3) <= DeskCard.W && o.getDouble(4) <= c.h(), s + " " + o);
                if (o.getString(0).equals("t")) {
                    double w = o.getString(1).length() * o.getDouble(4) * 0.5;
                    assertTrue(o.getDouble(3) < c.h() && (o.getInt(7) == 1 ? o.getDouble(2) - w >= 0 : o.getDouble(2) + w <= DeskCard.W), s + " " + o);
                }
            }
        }
    }

    @Test void 줄마다_이름과_글과_덧붙임() throws Exception {
        DeskCard c = card(Shape.LIST, "머신", "{\"items\":[{\"label\":\"dev\",\"text\":\"켜짐\",\"note\":\"3\"},{\"label\":\"lab\",\"text\":\"꺼짐\"}]}", List.of(), null);
        assertEquals(List.of("머신", "켜짐", "dev", "3", "꺼짐", "lab"), texts(c));
        assertNull(c.panel());
        assertFalse(c.press());
        assertTrue(c.h() > card(Shape.LIST, "머신", "{\"items\":[{\"label\":\"dev\",\"text\":\"켜짐\"}]}", List.of(), null).h(), "높이는 값이 정한다");
    }

    @Test void 그래프는_지난_값을_잇는다() throws Exception {
        assertEquals(2, all(card(Shape.GRAPH, "부하", "{\"value\":0.4}", List.of(0f, 1f, 0.5f), null), "l", 0).size());
        assertEquals(0, all(card(Shape.GRAPH, "부하", "{\"value\":0.4}", List.of(), null), "l", 0).size());
    }

    @Test void 멈추면_경고이고_눌러_다시_돌린다() throws Exception {
        DeskCard c = card(Shape.BAR, "Disk", "{\"value\":0.42,\"detail\":{}}", List.of(), WidgetEngine.Failure.EXIT);
        assertTrue(c.press());
        assertNull(c.panel());
        assertFalse(texts(c).contains("42%"));
    }

    private static JSONObject body(DesktopBar.Desk desk) throws Exception {
        return new JSONObject(DesktopBar.body(DesktopBarTest.FAKE, "dev", false, null, null, "", new long[]{0, 0, 0}, new DesktopBar.PanelOps[3], DesktopBar.Anim.NONE,
                MediaInUse.Snapshot.NONE, List.of(), List.of(), desk));
    }

    @Test void 파일에는_바탕에_놓였을_때만_든다() throws Exception {
        assertFalse(body(null).has("desk"));
        DeskCard c = card(Shape.TEXT, null, "{\"text\":\"a\",\"detail\":{\"title\":\"T\"}}", List.of(), null);
        assertNotNull(c.panel());
        JSONObject o = body(new DesktopBar.Desk(true, List.of(c, DeskCard.empty(DesktopBarTest.FAKE)))), d = o.getJSONObject("desk");
        assertTrue(d.getBoolean("seen"));
        assertEquals("ssh/link", d.getJSONArray("cards").getJSONObject(0).getString("id"));
        assertTrue(d.getJSONArray("cards").getJSONObject(0).getBoolean("press"));
        assertTrue(o.getJSONObject("panels").has("ssh/link"), "누르면 막대의 칩과 같은 창이 열린다");
        assertFalse(d.getJSONArray("cards").getJSONObject(1).getBoolean("press"));
    }
}
