package io.github.gjaku1031.pocketop.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.media.MediaInUse;
import io.github.gjaku1031.pocketop.text.ShownText;
import io.github.gjaku1031.pocketop.widget.BuiltinWidgets;
import io.github.gjaku1031.pocketop.widget.Widget;

import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

/**
 * 데스크탑 위 막대(#418, #421)에 넘기는 JSON v2: 모니터 상단 바와 같은 그리기 코드로 적은 칩·창, 위젯(io.github.gjaku1031.pocketop.bar main.qml)이 읽는 꼴.
 * 글 재기는 가짜 붓 (한 글자 = 크기의 0.5, ascent -0.9·descent 0.25 배)
 */
class DesktopBarTest {
    /** 글자 수로 재는 붓 */
    static final PocketopPaint FAKE = new PocketopPaint() {
        @Override public float measure(String s, float size, Weight w) { return s.length() * size * 0.5f; }
        @Override public float ascent(float size, Weight w) { return -0.9f * size; }
        @Override public float descent(float size, Weight w) { return 0.25f * size; }
        @Override public float[][] icon(String glyph, float size) { return new float[][]{{-size / 2, 0, 0, -size / 2, size / 2, 0}}; }
    };

    private static JSONObject bar() throws Exception {
        return new JSONObject(DesktopBar.json(FAKE, "12.06 17:13 (일)", 5));
    }

    private static List<String> ids(JSONObject o) throws Exception {
        List<String> out = new ArrayList<>();
        JSONArray c = o.getJSONArray("chips");
        for (int i = 0; i < c.length(); i++) out.add(c.getJSONObject(i).getString("id"));
        return out;
    }

    /** 칩 ops 가운데 글("t")만 */
    private static List<String> texts(JSONArray ops) throws Exception {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < ops.length(); i++) if (ops.getJSONArray(i).getString(0).equals("t")) out.add(ops.getJSONArray(i).getString(1));
        return out;
    }

    private static JSONObject chip(JSONObject o, String id) throws Exception {
        JSONArray c = o.getJSONArray("chips");
        for (int i = 0; i < c.length(); i++) if (c.getJSONObject(i).getString("id").equals(id)) return c.getJSONObject(i);
        throw new AssertionError(id + " 칩 없음");
    }

    private static final MediaInUse.Snapshot NO_MEDIA = MediaInUse.Snapshot.NONE;
    /** 처음 배치 */
    private static final List<String> ALL = BuiltinWidgets.BAR.stream().map(Widget::id).toList();
    private static final long[] ZONE = {32_400_000, 0, 32_400_000};

    @Test
    void 처음_막대는_시계_칩_하나_막대는_터미널_색과_높이() throws Exception {
        JSONObject o = bar();
        assertEquals(2, o.getInt("v"));
        assertEquals("[\"일\",\"월\",\"화\",\"수\",\"목\",\"금\",\"토\"]", o.getJSONArray("days").toString());
        assertEquals(List.of("clock"), ids(o), "연결·머신 칩은 머신 붙기와 함께 뺐다 (#187)");
        assertFalse(o.has("link"));
        assertEquals(0, o.getJSONObject("panels").length());
        JSONObject b = o.getJSONObject("bar");
        assertEquals(TopBarLayout.HEIGHT, b.getInt("h"));
        assertEquals("#11111b", b.getString("bg"), "CRUST");
        assertEquals("#181825", b.getString("line"), "MANTLE");
    }

    @Test
    void 옛_연결_머신_칩의_id_는_배치에_있어도_그리지_않는다() throws Exception {
        JSONObject o = body(NO_MEDIA, List.of("pocketop/bar-connect", "pocketop/bar-machine", "pocketop/bar-clock"), List.of());
        assertEquals(List.of("clock"), ids(o));
    }

    @Test
    void 시계_칩은_바탕과_시계_자리() throws Exception {
        JSONObject c = chip(bar(), "clock");
        JSONArray ops = c.getJSONArray("ops");
        assertEquals("r", ops.getJSONArray(0).getString(0));
        assertEquals("c", ops.getJSONArray(1).getString(0), "글은 위젯이 매분 채운다");
        assertEquals(TopBarLayout.chipWidth(FAKE.measure("12.06 17:13 (일)", TopBarLayout.TEXT, PocketopPaint.Weight.MEDIUM)),
                (float) c.getDouble("w"), 0.01);
    }

    private static JSONObject body(MediaInUse.Snapshot media, List<String> order, List<WidgetChip> extra) throws Exception {
        return new JSONObject(DesktopBar.body(FAKE, "12.06 17:13 (일)", ZONE, DesktopBar.Anim.NONE, media, order, extra));
    }

    private static DesktopBar.PanelOps panel() { return DesktopBar.panel(FAKE, 100, p -> 10, 0); }

    /** 아이콘의 색 */
    private static String tone(JSONObject chip) throws Exception { return chip.getJSONArray("ops").getJSONArray(1).getString(5); }

    @Test
    void 카메라_마이크_칩은_쓰는_동안에만_시계_앞에_있다() throws Exception {
        assertEquals(List.of("clock"), ids(body(NO_MEDIA, ALL, List.of())));
        JSONObject o = body(new MediaInUse.Snapshot(true, true, "chrome", null, null, null), ALL, List.of());
        assertEquals(List.of("camera", "mic", "clock"), ids(o));
        assertEquals("카메라 사용 중 · chrome", chip(o, "camera").getString("tip"));
        assertEquals("마이크 사용 중", chip(o, "mic").getString("tip"));
        assertEquals(Palette.hex(Palette.GREEN), tone(chip(o, "camera")));
        assertEquals(TopBarLayout.CHIP_MIN_W, (float) chip(o, "mic").getDouble("w"), 0.01);
        assertEquals(List.of("mic", "clock"), ids(body(new MediaInUse.Snapshot(false, true, null, "zoom", null, null), ALL, List.of())));
    }

    @Test
    void 카메라_마이크_칩은_끈_것과_막힌_것을_가른다() throws Exception {
        ShownText why = ShownText.of(R.string.block_mic_call), other = ShownText.of(R.string.block_camera_busy);
        JSONObject o = body(new MediaInUse.Snapshot(false, true, true, false, "chrome", "chrome", null, why, null, other), ALL, List.of());
        assertEquals("카메라 꺼짐 · chrome", chip(o, "camera").getString("tip"));
        assertEquals(Palette.hex(Palette.TEXT), tone(chip(o, "camera")));
        assertEquals(why.get() + " · " + other.get(), chip(o, "mic").getString("tip"));
        assertEquals(Palette.hex(Palette.YELLOW), tone(chip(o, "mic")));
        // 아무도 쓰지 않는데 장치만 없는 때 (BlockReasons.Source.MIC_SOURCE)
        assertFalse(ids(body(new MediaInUse.Snapshot(false, false, null, null, null, why), ALL, List.of())).contains("mic"));
    }

    @Test
    void 칩은_배치에_적힌_것만_그_차례로() throws Exception {
        WidgetChip x = new WidgetChip("example.a/x", false, 40, new PaintOps(FAKE), false, false, panel(), null), y = new WidgetChip("example.a/y", true, 40, new PaintOps(FAKE), false, false, null, null);
        JSONObject o = body(new MediaInUse.Snapshot(true, true, null, null, null, null),
                List.of("example.a/y", "pocketop/bar-clock", "pocketop/bar-mic", "example.a/x"), List.of(x, y));
        assertEquals(List.of("example.a/y", "clock", "mic", "example.a/x"), ids(o));
        assertTrue(o.getJSONObject("panels").has("example.a/x"), "확장의 칩이 낸 창");
        assertEquals("start", chip(o, "example.a/y").getString("side"));
        assertEquals(List.of(), ids(body(NO_MEDIA, List.of(), List.of())), "모두 꺼도 된다");
    }

    @Test
    void 창은_틀과_안쪽_높이는_잰_값() throws Exception {
        DesktopBar.PanelOps x = DesktopBar.panel(FAKE, 360, q -> { q.text("dev", 10, 20, 12, PocketopPaint.Weight.REGULAR, Palette.TEXT, false); return 40; }, 1796469000000L);
        JSONObject p = body(NO_MEDIA, List.of("example.a/x"), List.of(new WidgetChip("example.a/x", false, 40, new PaintOps(FAKE), false, false, x, null)))
                .getJSONObject("panels").getJSONObject("example.a/x");
        assertEquals(360, (float) p.getDouble("w"), 0.01);
        assertEquals(40, (float) p.getDouble("h"), 0.01, "안쪽이 잰 높이");
        assertEquals(1796469000000L, p.getLong("at"));
        assertEquals(List.of("w", "h", "ops", "at"), keys(p));
        JSONArray ops = p.getJSONArray("ops");
        // 틀: 그림자 · BASE · SURFACE1 테두리 1.5
        assertEquals("rgba(0,0,0,0.353)", ops.getJSONArray(0).getString(6));
        assertEquals("#1e1e2e", ops.getJSONArray(1).getString(6));
        assertEquals("[\"s\",0,0,360,40,12,1.5,\"#45475a\"]", ops.getJSONArray(2).toString());
        assertTrue(texts(ops).contains("dev"));
    }

    private static List<String> keys(JSONObject o) {
        List<String> out = new ArrayList<>();
        for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) out.add(it.next());
        java.util.Collections.sort(out, java.util.Comparator.comparingInt(List.of("w", "h", "ops", "at")::indexOf));
        return out;
    }

    @Test
    void 쓴_때만_다른_값은_같은_글_파일에는_맨_앞에_쓴_때() throws Exception {
        String a = DesktopBar.body(FAKE, "12.06 17:13 (일)", ZONE, DesktopBar.Anim.NONE, NO_MEDIA, ALL, List.of());
        String b = DesktopBar.body(FAKE, "12.06 17:13 (일)", ZONE, DesktopBar.Anim.NONE, NO_MEDIA, ALL, List.of());
        assertEquals(a, b, "DesktopBarFile 은 이 글로 견준다 (B11)");
        assertFalse(new JSONObject(a).has("at"));
        assertEquals("[32400000,0,32400000]", new JSONObject(a).getJSONArray("zone").toString(), "위젯의 시계가 셈할 시간대 (#61)");
        assertFalse(a.equals(DesktopBar.body(FAKE, "12.06 17:13 (일)", new long[]{-18_000_000, 0, 0},
                DesktopBar.Anim.NONE, NO_MEDIA, ALL, List.of())), "시간대가 바뀌면 새로 쓴다");
        JSONObject f = new JSONObject(DesktopBar.stamp(a, 1796469000123L));
        assertEquals(1796469000123L, f.getLong("at"));
        assertEquals(2, f.getInt("v"));
    }

    @Test
    void 톱니바퀴는_이빨_8개가_지름_안에() {
        float[] rim = MeterPaint.GEAR[0];
        float max = 0, min = 1;
        for (int i = 0; i < rim.length; i += 2) {
            float r = (float) Math.hypot(rim[i], rim[i + 1]);
            max = Math.max(max, r);
            min = Math.min(min, r);
        }
        assertEquals(0.5f, max, 1e-4f, "끝 = 지름의 반");
        assertTrue(min > 0.3f, "뿌리가 구멍보다 바깥");
        int tips = 0;
        for (int i = 0; i < rim.length; i += 2) if (Math.hypot(rim[i], rim[i + 1]) > 0.49) tips++;
        assertEquals(8 * 2, tips, "이빨마다 끝 점 둘");
    }

    @Test
    void 넘는_글은_끝을_말줄임으로() throws Exception {
        assertEquals("abcd", FAKE.fit("abcd", 100, 10, PocketopPaint.Weight.REGULAR));
        assertEquals("ab…", FAKE.fit("abcdefgh", 15, 10, PocketopPaint.Weight.REGULAR), "세 글자가 들어가면 둘 + …");
    }
}
