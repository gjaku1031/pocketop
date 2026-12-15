package io.github.gjaku1031.pocketop.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.connect.MachineStats;
import io.github.gjaku1031.pocketop.connect.MachineStatsTest;
import io.github.gjaku1031.pocketop.media.MediaInUse;
import io.github.gjaku1031.pocketop.text.ShownText;
import io.github.gjaku1031.pocketop.usage.ClaudeUsage;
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

    static final ClaudeUsage USAGE = new ClaudeUsage(List.of(new ClaudeUsage.Limit("claude", "5h", 41.6, -1),
            new ClaudeUsage.Limit("claude", "7d", 88, -1)), 0, 0, "ok", 0, false);

    private static JSONObject bar(String target, TopBarMeter machine, TopBarMeter usage) throws Exception {
        DesktopBar.PanelOps m = DesktopBar.panel(FAKE, MachineDetail.W,
                p -> MachineDetail.render(p, 0, 0, target, MachineStats.parse(MachineStatsTest.SAMPLE), false, 1796469000000L), 1796469000000L);
        return new JSONObject(DesktopBar.json(FAKE, target, false, machine, usage, "12.06 17:13 (일)",
                new DesktopBar.PanelOps[]{DesktopBar.panel(FAKE, ConnectDetail.W, p -> ConnectDetail.render(p, 0, 0, List.of(), 0, 0), 0), m, null}, 5));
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
    void 칩은_연결_머신_사용량_시계_차례_막대는_터미널_색과_높이() throws Exception {
        MachineStats s = MachineStats.parse(MachineStatsTest.SAMPLE);
        JSONObject o = bar("dev", TopBarLine.machine("dev", s, false), TopBarLine.usage(USAGE));
        assertEquals(2, o.getInt("v"));
        assertEquals("[\"일\",\"월\",\"화\",\"수\",\"목\",\"금\",\"토\"]", o.getJSONArray("days").toString());
        assertEquals(List.of("connect", "machine", "usage", "clock"), ids(o));
        JSONObject b = o.getJSONObject("bar");
        assertEquals(TopBarLayout.HEIGHT, b.getInt("h"));
        assertEquals("#11111b", b.getString("bg"), "CRUST");
        assertEquals("#181825", b.getString("line"), "MANTLE");
        assertEquals(List.of("dev"), texts(chip(o, "connect").getJSONArray("ops")), "연결 칩은 붙은 머신 이름");
        assertEquals(List.of("CPU", "20%", "RAM", "41%"), texts(chip(o, "machine").getJSONArray("ops")));
        assertEquals(List.of("5h", "42%", "7d", "88%"), texts(chip(o, "usage").getJSONArray("ops")));
    }

    @Test
    void 칩_너비와_모양은_모니터_상단_바와_같은_코드() throws Exception {
        TopBarMeter m = TopBarLine.usage(USAGE);
        JSONObject o = bar(null, null, m);
        JSONObject u = chip(o, "usage");
        assertEquals(TopBarPaint.meterWidth(FAKE, m), (float) u.getDouble("w"), 0.01);
        JSONArray ops = u.getJSONArray("ops");
        // 바탕 칩: 높이 34 안 위아래 4, 반지름 7, SURFACE0
        assertEquals("[\"r\",0," + (int) TopBarLayout.pillTop() + "," + PaintOps.n(TopBarPaint.meterWidth(FAKE, m)) + "," + (int) TopBarLayout.pillBottom()
                + ",7,\"#313244\"]", ops.getJSONArray(0).toString());
        // 로고: Claude 마스코트 (주황 다각형, 첫 조각 body 부터 #429)
        assertEquals(List.of("k", "body"), List.of(ops.getJSONArray(1).getString(0), ops.getJSONArray(1).getString(1)));
        assertEquals("p", ops.getJSONArray(2).getString(0));
        assertEquals("#d97757", ops.getJSONArray(2).getString(5));
        // 88% 는 빨강 (85% 부터)
        assertTrue(ops.toString().contains("\"#f38ba8\""));
    }

    @Test
    void 머신이_없으면_연결_칩은_연결_머신_칩은_없음() throws Exception {
        JSONObject o = bar(null, null, null);
        assertEquals(List.of("connect", "clock"), ids(o));
        assertEquals(List.of("연결"), texts(chip(o, "connect").getJSONArray("ops")));
        assertEquals(JSONObject.NULL, o.getJSONObject("link").get("name"));
    }

    @Test
    void 연결_창이_없으면_붙은_머신이_있어도_연결_칩이_없다() throws Exception {
        // 확장 ssh 를 깔기 전에 연 herdr 가 아직 붙어 있는 때: 서버 칩은 확장의 것 하나다. 창이 없는 앱의 칩은 눌러도 아무 일이 없었다
        WidgetChip link = new WidgetChip("ssh/link", true, 40, new PaintOps(FAKE), false, true, null, null);
        JSONObject o = new JSONObject(DesktopBar.body(FAKE, "dev", false, TopBarLine.machine("dev", MachineStats.parse(MachineStatsTest.SAMPLE), false), null,
                "12.06 17:13 (일)", ZONE, new DesktopBar.PanelOps[]{null, panel(), panel()}, DesktopBar.Anim.NONE, NO_MEDIA,
                List.of("pocketop/bar-connect", "ssh/link", "pocketop/bar-machine", "pocketop/bar-clock"), List.of(link)));
        assertEquals(List.of("ssh/link", "machine", "clock"), ids(o));
        for (String id : List.of("connect", "machine", "usage"))   // main.qml 이 늘 눌린다고 보는 칩들
            assertTrue(!ids(o).contains(id) || o.getJSONObject("panels").has(id), id + " 칩에 창이 없다");
    }

    @Test
    void 시계_칩은_바탕과_시계_자리() throws Exception {
        JSONObject c = chip(bar(null, null, null), "clock");
        JSONArray ops = c.getJSONArray("ops");
        assertEquals("r", ops.getJSONArray(0).getString(0));
        assertEquals("c", ops.getJSONArray(1).getString(0), "글은 위젯이 매분 채운다");
        assertEquals(TopBarLayout.chipWidth(FAKE.measure("12.06 17:13 (일)", TopBarLayout.TEXT, PocketopPaint.Weight.MEDIUM)),
                (float) c.getDouble("w"), 0.01);
    }

    @Test
    void 덧붙임이_있으면_뺀_짧은_모양도() throws Exception {
        TopBarMeter m = TopBarLine.usage(new ClaudeUsage(USAGE.limits, 0, 0, "ok", 0, true));   // 실패 → "?"
        JSONObject u = chip(bar(null, null, m), "usage");
        assertTrue(texts(u.getJSONArray("ops")).contains("?"));
        JSONObject s = u.getJSONObject("short");
        assertFalse(texts(s.getJSONArray("ops")).contains("?"));
        assertTrue(s.getDouble("w") < u.getDouble("w"));
    }

    private static JSONObject body(MediaInUse.Snapshot media, List<String> order, List<WidgetChip> extra) throws Exception {
        return new JSONObject(DesktopBar.body(FAKE, "dev", false, TopBarLine.machine("dev", MachineStats.parse(MachineStatsTest.SAMPLE), false), TopBarLine.usage(USAGE),
                "12.06 17:13 (일)", ZONE, new DesktopBar.PanelOps[]{panel(), panel(), panel()}, DesktopBar.Anim.NONE, media, order, extra));
    }

    private static DesktopBar.PanelOps panel() { return DesktopBar.panel(FAKE, 100, p -> 10, 0); }

    /** 아이콘의 색 */
    private static String tone(JSONObject chip) throws Exception { return chip.getJSONArray("ops").getJSONArray(1).getString(5); }

    @Test
    void 카메라_마이크_칩은_쓰는_동안에만_시계_앞에_있다() throws Exception {
        assertEquals(List.of("connect", "machine", "usage", "clock"), ids(body(NO_MEDIA, ALL, List.of())));
        JSONObject o = body(new MediaInUse.Snapshot(true, true, "chrome", null, null, null), ALL, List.of());
        assertEquals(List.of("connect", "machine", "usage", "camera", "mic", "clock"), ids(o));
        assertEquals("카메라 사용 중 · chrome", chip(o, "camera").getString("tip"));
        assertEquals("마이크 사용 중", chip(o, "mic").getString("tip"));
        assertEquals(Palette.hex(Palette.GREEN), tone(chip(o, "camera")));
        assertEquals(TopBarLayout.CHIP_MIN_W, (float) chip(o, "mic").getDouble("w"), 0.01);
        assertEquals(List.of("connect", "machine", "usage", "mic", "clock"), ids(body(new MediaInUse.Snapshot(false, true, null, "zoom", null, null), ALL, List.of())));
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
                List.of("example.a/y", "pocketop/bar-connect", "pocketop/bar-clock", "pocketop/bar-mic", "example.a/x", "pocketop/bar-usage"), List.of(x, y));
        assertEquals(List.of("example.a/y", "connect", "clock", "mic", "example.a/x", "usage"), ids(o));
        assertFalse(o.getJSONObject("panels").has("machine"), "끈 칩의 창은 싣지 않는다");
        assertTrue(o.getJSONObject("panels").has("usage"));
        assertEquals(List.of(), ids(body(NO_MEDIA, List.of(), List.of())), "모두 꺼도 된다");
    }

    @Test
    void 창은_틀과_안쪽_높이는_잰_값() throws Exception {
        JSONObject p = bar("dev", null, null).getJSONObject("panels").getJSONObject("machine");
        assertEquals(MachineDetail.W, (float) p.getDouble("w"), 0.01);
        assertEquals(1796469000000L, p.getLong("at"));
        JSONArray ops = p.getJSONArray("ops");
        // 틀: 그림자 · BASE · SURFACE1 테두리 1.5
        assertEquals("rgba(0,0,0,0.353)", ops.getJSONArray(0).getString(6));
        assertEquals("#1e1e2e", ops.getJSONArray(1).getString(6));
        assertEquals("[\"s\",0,0,360," + PaintOps.n((float) p.getDouble("h")) + ",12,1.5,\"#45475a\"]", ops.getJSONArray(2).toString());
        assertTrue(texts(ops).containsAll(List.of("dev", "CPU", "메모리")));
        assertFalse(bar("dev", null, null).getJSONObject("panels").has("usage"), "그린 것이 없으면 그 창은 싣지 않는다");
    }

    @Test
    void 연결_창은_머신_줄을_그리되_누를_자리는_싣지_않는다() throws Exception {
        // #412 ②·사용자 12-07: 연결 칩을 누르면 목록 창이 뜬다. 보기만 한다 (고르기·hover 없음)
        List<ConnectDetail.Row> rows = List.of(ConnectDetail.Row.of("dev", null, "dev"), ConnectDetail.Row.of("arch", null, "dev"));
        DesktopBar.PanelOps c = DesktopBar.panel(FAKE, ConnectDetail.W, q -> ConnectDetail.render(q, 0, 0, rows, 0, 0), 0);
        JSONObject o = new JSONObject(DesktopBar.json(FAKE, "dev", false, null, null, "12.06 17:13 (일)",
                new DesktopBar.PanelOps[]{c, null, null}, 5));
        JSONObject p = o.getJSONObject("panels").getJSONObject("connect");
        assertEquals(ConnectDetail.W, (float) p.getDouble("w"), 0.01);
        assertEquals(List.of("w", "h", "ops", "at"), keys(p), "rows·host 같은 누를 자리가 없다");
        assertTrue(texts(p.getJSONArray("ops")).containsAll(List.of("dev", "붙어 있음", "arch", "확인 중")));
        float h = (float) p.getDouble("h");
        assertEquals(2 * ConnectDetail.PAD + 2 * ConnectDetail.ROW_H + ConnectDetail.FOOT_H, h, 0.01);
        JSONObject empty = new JSONObject(DesktopBar.json(FAKE, null, false, null, null, "",
                new DesktopBar.PanelOps[]{DesktopBar.panel(FAKE, ConnectDetail.W, q -> ConnectDetail.render(q, 0, 0, List.of(), 0, 0), 0), null, null}, 5));
        assertTrue(texts(empty.getJSONObject("panels").getJSONObject("connect").getJSONArray("ops")).contains("머신 없음 (~/.ssh/config)"));
    }

    private static List<String> keys(JSONObject o) {
        List<String> out = new ArrayList<>();
        for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) out.add(it.next());
        java.util.Collections.sort(out, java.util.Comparator.comparingInt(List.of("w", "h", "ops", "at")::indexOf));
        return out;
    }

    @Test
    void 따옴표와_제어_문자는_JSON_이_막는다() throws Exception {
        JSONObject o = bar("a\"b\\c\n", null, null);
        assertEquals("a\"b\\c\n", o.getJSONObject("link").getString("name"));
    }

    @Test
    void 쓴_때만_다른_값은_같은_글_파일에는_맨_앞에_쓴_때() throws Exception {
        String a = DesktopBar.body(FAKE, "dev", false, null, null, "12.06 17:13 (일)", ZONE, new DesktopBar.PanelOps[3], DesktopBar.Anim.NONE, NO_MEDIA, ALL, List.of());
        String b = DesktopBar.body(FAKE, "dev", false, null, null, "12.06 17:13 (일)", ZONE, new DesktopBar.PanelOps[3], DesktopBar.Anim.NONE, NO_MEDIA, ALL, List.of());
        assertEquals(a, b, "DesktopBarFile 은 이 글로 견준다 (B11)");
        assertFalse(new JSONObject(a).has("at"));
        assertEquals("[32400000,0,32400000]", new JSONObject(a).getJSONArray("zone").toString(), "위젯의 시계가 셈할 시간대 (#61)");
        assertFalse(a.equals(DesktopBar.body(FAKE, "dev", false, null, null, "12.06 17:13 (일)", new long[]{-18_000_000, 0, 0},
                new DesktopBar.PanelOps[3], DesktopBar.Anim.NONE, NO_MEDIA, ALL, List.of())), "시간대가 바뀌면 새로 쓴다");
        JSONObject f = new JSONObject(DesktopBar.stamp(a, 1796469000123L));
        assertEquals(1796469000123L, f.getLong("at"));
        assertEquals(2, f.getInt("v"));
    }

    @Test
    void 사용량_창의_지난_남은_시간은_벽시계_시각으로_적는다() throws Exception {
        // 받은 지 3분, 5h 리셋까지 1시간: 목록에는 글 대신 시각 ("a"), 시간만 흘러서는 목록이 바뀌지 않는다 (B6)
        ClaudeUsage u = new ClaudeUsage(List.of(new ClaudeUsage.Limit("claude", "5h", 41.6, 3600)), 0, 180, "ok", 0, false);
        DesktopBar.PanelOps a = DesktopBar.panel(FAKE, UsageDetail.W, p -> UsageDetail.render(p, 0, 0, u, 0), 0);
        JSONArray ops = a.ops;
        List<JSONArray> since = new ArrayList<>();
        for (int i = 0; i < ops.length(); i++) if (ops.getJSONArray(i).getString(0).equals("a")) since.add(ops.getJSONArray(i));
        assertEquals(2, since.size(), "갱신 시각 하나 + 리셋 하나");
        long now = System.currentTimeMillis();
        assertEquals("ago", since.get(0).getString(1));
        assertEquals(now - 180_000, since.get(0).getLong(2), 2_000);
        assertEquals("left", since.get(1).getString(1));
        assertEquals("↻ ", since.get(1).getString(3));
        assertEquals(now + 3_600_000, since.get(1).getLong(2), 2_000);
        assertFalse(texts(ops).contains("3분 전"));
    }

    /** 칩 ops 를 조각(["k", 이름, cx, cy])마다 나눈다: "" = 움직이지 않는 그림. 차례대로 */
    private static java.util.LinkedHashMap<String, List<JSONArray>> parts(JSONArray ops) throws Exception {
        java.util.LinkedHashMap<String, List<JSONArray>> out = new java.util.LinkedHashMap<>();
        String cur = "";
        out.put(cur, new ArrayList<>());
        for (int i = 0; i < ops.length(); i++) {
            JSONArray o = ops.getJSONArray(i);
            if (o.getString(0).equals("k")) { cur = o.getString(1); out.putIfAbsent(cur, new ArrayList<>()); }
            else out.get(cur).add(o);
        }
        return out;
    }

    @Test
    void 아이콘_움직임_상태는_칩마다_anim() throws Exception {
        MachineStats s = MachineStats.parse(MachineStatsTest.SAMPLE);
        JSONObject o = new JSONObject(DesktopBar.body(FAKE, "dev", false, TopBarLine.machine("dev", s, false), TopBarLine.usage(USAGE),
                "12.06 17:13 (일)", ZONE, new DesktopBar.PanelOps[]{panel(), panel(), panel()}, DesktopBar.Anim.of(65, true), NO_MEDIA, ALL, List.of()));
        assertTrue(chip(o, "machine").getJSONObject("anim").getBoolean("spin"), "65% ≥ 30%");
        assertTrue(chip(o, "usage").getJSONObject("anim").getBoolean("working"));
        assertFalse(chip(o, "connect").has("anim"));
        assertFalse(chip(o, "clock").has("anim"));
        JSONObject still = new JSONObject(DesktopBar.body(FAKE, "dev", false, TopBarLine.machine("dev", s, false), TopBarLine.usage(USAGE),
                "12.06 17:13 (일)", ZONE, new DesktopBar.PanelOps[3], DesktopBar.Anim.NONE, NO_MEDIA, ALL, List.of()));
        assertFalse(chip(still, "machine").getJSONObject("anim").getBoolean("spin"));
        assertFalse(chip(still, "usage").getJSONObject("anim").getBoolean("working"));
    }

    @Test
    void 톱니바퀴는_CPU_30퍼센트부터_돈다_빠르기는_늘_같다() {
        assertFalse(DesktopBar.Anim.spin(Double.NaN), "모름");
        assertFalse(DesktopBar.Anim.spin(29.9), "한가");
        assertTrue(DesktopBar.Anim.spin(30));
        assertTrue(DesktopBar.Anim.spin(100));
    }

    @Test
    void 톱니바퀴와_마스코트는_움직일_조각으로_적는다() throws Exception {
        MachineStats s = MachineStats.parse(MachineStatsTest.SAMPLE);
        JSONObject o = bar("dev", TopBarLine.machine("dev", s, false), TopBarLine.usage(USAGE));
        java.util.LinkedHashMap<String, List<JSONArray>> m = parts(chip(o, "machine").getJSONArray("ops"));
        assertEquals(List.of("", "spin"), new ArrayList<>(m.keySet()));
        assertEquals(1, m.get("spin").size(), "톱니바퀴 통째로: 다각형 하나");
        JSONArray g = m.get("spin").get(0);
        assertEquals("p", g.getString(0));
        assertEquals(2, g.getJSONArray(1).length(), "바퀴 테두리 + 가운데 구멍");
        assertEquals(MeterPaint.GEAR_TEETH * 5 * 2, g.getJSONArray(1).getJSONArray(0).length(), "이빨 8 × 점 5");
        assertEquals(14, g.getDouble(4), 0, "지름 = 예전 프로세서 한 변 (같은 칩 자리)");
        assertEquals(List.of("CPU", "20%", "RAM", "41%"), texts(new JSONArray(m.get(""))), "글은 움직이지 않는 그림에");
        java.util.LinkedHashMap<String, List<JSONArray>> u = parts(chip(o, "usage").getJSONArray("ops"));
        assertEquals(List.of("", "body", "armL", "armR", "legA", "legB", "lids"), new ArrayList<>(u.keySet()));
        for (String k : List.of("body", "armL", "armR", "legA", "legB", "lids")) {
            assertEquals(1, u.get(k).size(), k + " 는 다각형 하나");
            assertEquals("p", u.get(k).get(0).getString(0));
            assertEquals(PaintOps.color(MeterPaint.CLAUDE), u.get(k).get(0).getString(5), k + " 는 마스코트 색");
        }
        for (JSONArray op : u.get("")) assertFalse(op.getString(0).equals("p"), "마스코트는 움직이지 않는 그림에 없다");
        // 조각이 끝나면 다시 움직이지 않는 그림 ("k" "")
        JSONArray ops = chip(o, "usage").getJSONArray("ops");
        int end = -1;
        for (int i = 0; i < ops.length(); i++) if (ops.getJSONArray(i).getString(0).equals("k") && ops.getJSONArray(i).getString(1).isEmpty()) end = i;
        assertTrue(end > 0 && end < ops.length() - 1, "마스코트 뒤 막대·글은 다시 \"\" 조각");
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
