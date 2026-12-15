package io.github.gjaku1031.pocketop.ui;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.media.MediaInUse;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.widget.BuiltinWidgets;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 데스크탑 위 막대(#418, #421)에 넘길 값: 칩과, 칩을 누르면 뜨는 창 셋(연결 목록·모니터링·사용량)의 그리기 목록.
 * 연결 창은 보기만 한다 (#412 ②, 사용자 12-07): 줄을 눌러 머신을 고르지 않아 누를 줄의 자리(rows·host)를 싣지 않는다.
 * Pocketop 이 게스트 {@code /run/pocketop/}{@value #FILE} (앱 files/.wayland-rt) 에 쓰고, 게스트 KDE 위 막대의 Pocketop 위젯 둘
 * (원본 {@code guest/rootfs/usr/share/plasma/plasmoids/io.github.gjaku1031.pocketop.bar}: 왼쪽 = 연결 칩, 오른쪽 = 머신·사용량·카메라·마이크·시계)이 읽는다.
 * 칩과 창은 옛 모니터 상단 바와 같은 그리기 코드({@link TopBarPaint}, {@link ConnectDetail#render}, {@link MachineDetail#render}, {@link UsageDetail#render})를
 * {@link PaintOps} 로 받아 적은 것이라, 위젯은 자리를 셈하지 않고 그대로 그린다 (글꼴은 같은 Pretendard).
 * <pre>{"v":2, "at":쓴 때 ms,
 *  "bar":{"h":34, "gap":6, "bg":"#11111b", "line":"#181825"},              막대 높이·칩 사이·바탕·아래 1px 선
 *  "link":{"name":"dev"|null, "ok":bool},
 *  "chips":[{"id":"connect"|"machine"|"usage"|"camera"|"mic"|"clock", "w":너비, "ops":[…], "tip":글|null,
 *            "short":{"w","ops"}|null}, …],                                  short = 덧붙임 글을 뺀 모양 (좁을 때)
 *  확장의 칩(id 에 빗금) "side":"start"|"end", "press":bool                    자리와, 창이 없을 때 누르면 앱에 알릴지 ({@link WidgetChip})
 *  머신 칩과 확장의 칩 "anim":{"spin":bool}, 사용량 칩 "anim":{"working":bool}   아이콘 움직임 상태 (#429, {@link Anim})
 *  "desk":{"seen":bool, "cards":[{"id","w","h","ops","press"}, …]}            바탕 위 위젯 (#160, {@link DeskCard}). 바탕에 놓이지 않았으면 없다
 *  "panels":{"connect":{"w","h","ops","at"}, "machine":{…}, "usage":{…}}}  at = 그 값을 받은 때 (ms, 모르면 0)</pre>
 * 칩은 보일 차례대로 든다: 켜고 끄기와 차례는 설정의 위젯 배치가 정한다 ({@code widget.WidgetLayout}, #159).
 * 카메라·마이크 칩은 게스트가 그것을 열어 둔 동안만 있다 (기획서 8.1, #159). 폰 머리줄의 표시({@code PhoneHeadline})와 같은 값이고, 둘 다 보인다.
 * 칩 ops 는 칩 왼쪽 위가 (0,0), 창 ops 는 창 왼쪽 위가 (0,0) 이고 틀({@link Panel#frame})과 그림자를 담는다.
 * 안드로이드 API 를 쓰지 않는다 (DesktopBarTest, 글 재기는 붓을 받는다).
 */
public final class DesktopBar {
    /** 게스트 /run/pocketop 안 파일 이름 (위젯 main.qml 의 주소와 같아야 한다) */
    public static final String FILE = "pocketop-bar.json";
    /** 위젯이 창을 열고 닫았다고 알리는 소켓 (게스트 /run/pocketop 안, DesktopBarLink) */
    public static final String SOCKET = "pocketop-bar.sock";
    /** 형식 판. 위젯은 모르는 판이면 값을 보이지 않는다 */
    static final int VERSION = 2;

    private DesktopBar() { }

    /**
     * 칩 아이콘의 움직임 상태 (#429): 값만 싣고 움직임은 위젯(PocketopMotion.qml)이 돌린다. 머신 칩의 톱니바퀴는 CPU 가 바쁘면(30% 부터) 천천히 돌고,
     * 사용량 칩의 Claude 마스코트는 붙은 머신의 에이전트가 일하는 동안 움직인다. 확장의 칩은 확장이 켠 동안 아이콘이 돈다 ({@link WidgetChip#spin}, 이 저장소 #179).
     * 아무것도 아니면 위젯은 다시 그리지 않는다
     */
    public static final class Anim {
        /** 데스크탑이 앞이 아니다: 확장의 칩까지 모두 멈춘다 */
        public static final Anim NONE = new Anim(false, false, false);
        /** 이 CPU % 부터 돈다 */
        static final double BUSY = 30;
        /** 톱니바퀴가 돈다 (빠르기는 늘 같다, 사용자 12-07) */
        public final boolean spin;
        /** 에이전트가 하나라도 일하는 중 (herdr working) */
        public final boolean working;
        /** 데스크탑이 앞이다 */
        final boolean front;

        private Anim(boolean spin, boolean working, boolean front) { this.spin = spin; this.working = working; this.front = front; }

        /** cpuPct = 붙은 머신 CPU % (모르면 NaN) */
        public static Anim of(double cpuPct, boolean working) { return new Anim(spin(cpuPct), working, true); }

        /** {@link #BUSY}% 부터 돈다 (모르면 멈춤) */
        static boolean spin(double cpuPct) { return !Double.isNaN(cpuPct) && cpuPct >= BUSY; }
    }

    /** 창 하나의 그리기 (위젯용) */
    public static final class PanelOps {
        final float w, h;
        final JSONArray ops;
        final long at;

        PanelOps(float w, float h, JSONArray ops, long at) {
            this.w = w; this.h = h; this.ops = ops; this.at = at;
        }
    }

    /** 창 안쪽 그리기를 틀과 함께 받아 적는다: 틀은 (0,0)~(w,h), 그 안쪽을 그리는 일은 inner */
    public interface Inner { float draw(PaintOps p); }

    /** 창 하나: 먼저 재어 높이를 알고 (틀이 안쪽보다 먼저 그려져야 한다), 틀 + 안쪽을 적는다 */
    public static PanelOps panel(PocketopPaint measure, float w, Inner inner, long at) {
        float h = inner.draw(new PaintOps(measure));
        PaintOps p = new PaintOps(measure);
        Panel.frame(p, 0, 0, w, h);
        inner.draw(p);
        return new PanelOps(w, h, p.ops(), at);
    }

    /**
     * @param p       글을 재는 붓 (기기 = {@link CanvasPaint}, 그리지 않음)
     * @param target  붙은 머신 (없으면 null)
     * @param failing 붙은 머신의 마지막 들여다보기가 실패했다
     * @param machine 머신 칩 모양 ({@link TopBarLine#machine}, 숨김이면 null)
     * @param usage   사용량 칩 모양 ({@link TopBarLine#usage}, 숨김이면 null)
     * @param clock   지금 시계 글 ({@link TopBarLine#clock}: 칩 너비를 잰다. 글은 위젯이 매분 채운다)
     * @param panels  창 셋 (연결·모니터링·사용량, 이 차례. 없는 것은 null). 연결 창이 없으면 연결 칩도 없다
     * @param nowMs   쓴 때 (벽시계). 위젯은 오래된 값을 흐리게 보인다
     */
    public static String json(PocketopPaint p, String target, boolean failing, TopBarMeter machine, TopBarMeter usage, String clock,
                              PanelOps[] panels, long nowMs) {
        return stamp(body(p, target, failing, machine, usage, clock, TopBarLine.zone(nowMs), panels, Anim.NONE, MediaInUse.Snapshot.NONE,
                BuiltinWidgets.ids(BuiltinWidgets.BAR), List.of()), nowMs);
    }

    /**
     * {@link #json} 에서 쓴 때({@code "at"})만 뺀 글: 값이 같은지 이것으로 견준다 (DesktopBarFile, #421 B11).
     * media = 게스트가 카메라·마이크를 쓰는지. order = 보일 칩의 위젯 id 를 차례대로 ({@link BuiltinWidgets#BAR} 와 확장의 것): 여기 없는 칩은 그리지 않고 창도 싣지 않는다.
     * extra = 확장의 칩들.
     * zone = 시계가 셈할 시간대 ({@link TopBarLine#zone}), days = 앱 언어의 요일. 창마다 값 시각 {@code at} 은 그대로 들어 있다 (그 값이 바뀌면 다른 글). anim = 아이콘 움직임 상태 (#429)
     */
    public static String body(PocketopPaint p, String target, boolean failing, TopBarMeter machine, TopBarMeter usage, String clock,
                              long[] zone, PanelOps[] panels, Anim anim, MediaInUse.Snapshot media,
                              List<String> order, List<WidgetChip> extra) {
        return body(p, target, failing, machine, usage, clock, zone, panels, anim, media, order, extra, null);
    }

    /**
     * 바탕 위 위젯에 넘길 것
     *
     * @param seen 앱이 아는 것: 바탕이 보인다. 위젯이 본 것과 다르면 위젯이 다시 알린다 (앱이 다시 뜬 뒤)
     */
    public record Desk(boolean seen, List<DeskCard> cards) { }

    /** desk = 바탕에 위젯이 놓이지 않았으면 null */
    public static String body(PocketopPaint p, String target, boolean failing, TopBarMeter machine, TopBarMeter usage, String clock,
                              long[] zone, PanelOps[] panels, Anim anim, MediaInUse.Snapshot media,
                              List<String> order, List<WidgetChip> extra, Desk desk) {
        try {
            JSONObject o = new JSONObject();
            o.put("v", VERSION);
            o.put("zone", new JSONArray().put(zone[0]).put(zone[1]).put(zone[2]));
            o.put("days", new JSONArray(TopBarLine.days()));
            o.put("bar", new JSONObject().put("h", TopBarLayout.HEIGHT).put("gap", PaintOps.n(TopBarLayout.CHIP_GAP))
                    .put("bg", Palette.hex(Palette.CRUST)).put("line", Palette.hex(Palette.MANTLE)));
            o.put("link", new JSONObject().put("name", target == null ? JSONObject.NULL : target).put("ok", target != null && !failing));
            Map<String, JSONObject> made = new HashMap<>();
            // 창이 없으면 칩도 없다: 확장 ssh 가 깔린 동안 서버 칩은 확장의 것 하나다 (깔기 전에 연 herdr 가 아직 붙어 있어도)
            if (panels[0] != null) made.put(BuiltinWidgets.barId("connect"), connectChip(p, target));
            for (WidgetChip c : extra) made.put(c.id(), chip(c.id(), c.w(), c.ops(), c.tip()).put("side", c.start() ? "start" : "end").put("press", c.press())
                    .put("anim", new JSONObject().put("spin", anim.front && c.spin())));
            if (machine != null) made.put(BuiltinWidgets.barId("machine"), meterChip(p, "machine", machine).put("anim", new JSONObject().put("spin", anim.spin)));
            if (usage != null) made.put(BuiltinWidgets.barId("usage"), meterChip(p, "usage", usage).put("anim", new JSONObject().put("working", anim.working)));
            made.put(BuiltinWidgets.barId("camera"), mediaChip(p, "camera", MediaInUse.Kind.CAMERA, media));
            made.put(BuiltinWidgets.barId("mic"), mediaChip(p, "mic", MediaInUse.Kind.MIC, media));
            made.put(BuiltinWidgets.barId("clock"), clockChip(p, clock));
            JSONArray chips = new JSONArray();
            for (String id : order) if (made.get(id) != null) chips.put(made.get(id));
            o.put("chips", chips);
            JSONObject ps = new JSONObject();
            String[] ids = {"connect", "machine", "usage"};
            for (int i = 0; i < ids.length && i < panels.length; i++) if (panels[i] != null && order.contains(BuiltinWidgets.barId(ids[i]))) ps.put(ids[i], panel(panels[i]));
            for (WidgetChip c : extra) if (c.panel() != null) ps.put(c.id(), panel(c.panel()));
            if (desk != null) {
                JSONArray cards = new JSONArray();
                for (DeskCard c : desk.cards) {
                    cards.put(new JSONObject().put("id", c.id()).put("w", PaintOps.n(DeskCard.W)).put("h", PaintOps.n(c.h())).put("ops", c.ops().ops()).put("press", c.press()));
                    if (c.panel() != null) ps.put(c.id(), panel(c.panel()));
                }
                o.put("desk", new JSONObject().put("seen", desk.seen).put("cards", cards));
            }
            o.put("panels", ps);
            return o.toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e);   // 키·값이 모두 우리 것이라 나지 않는다
        }
    }

    /** {@link #body} 에 쓴 때를 넣은 파일 글: 맨 앞 '{' 바로 뒤에 "at":쓴 때 (body 는 늘 칸이 있는 객체라 쉼표를 붙여도 된다) */
    public static String stamp(String body, long at) {
        return "{\"at\":" + at + "," + body.substring(1);
    }

    /** 연결 칩: 붙은 머신 이름 (없으면 '연결'). 누르면 연결 목록 창 (보기만, {@link ConnectDetail}) */
    static JSONObject connectChip(PocketopPaint p, String target) throws JSONException {
        PaintOps ops = new PaintOps(p);
        float w = TopBarPaint.chip(ops, 0, target == null ? Texts.get(R.string.bar_connect) : target, false);
        return chip("connect", w, ops, null);
    }

    /** 막대 칩 (머신·사용량). 덧붙임 글이 있으면 그것을 뺀 짧은 모양도 (좁은 막대에서 먼저 뺀다, #421 B10) */
    static JSONObject meterChip(PocketopPaint p, String id, TopBarMeter m) throws JSONException {
        JSONObject c = meter(p, id, m);
        if (m.note != null) {
            JSONObject s = meter(p, id, new TopBarMeter(m.title, m.gauges, null, false, m.claude));
            c.put("short", new JSONObject().put("w", s.get("w")).put("ops", s.get("ops")));
        }
        return c;
    }

    private static JSONObject meter(PocketopPaint p, String id, TopBarMeter m) throws JSONException {
        PaintOps ops = new PaintOps(p);
        float w = TopBarPaint.meterWidth(ops, m);
        TopBarPaint.meter(ops, 0, w, m);
        return chip(id, w, ops, null);
    }

    /** 시계 칩: 바탕 칩 안에 시계 글 자리 (사용자 12-06: KDE 시계 대신, 칩마다 자기 자리) */
    static JSONObject clockChip(PocketopPaint p, String clock) throws JSONException {
        PaintOps ops = new PaintOps(p);
        float tw = TopBarPaint.clockWidth(ops, clock), w = TopBarLayout.chipWidth(tw);
        ops.fillRound(0, TopBarLayout.pillTop(), w, TopBarLayout.pillBottom(), TopBarLayout.RADIUS, Palette.SURFACE0);
        ops.clock((w - tw) / 2f, TopBarPaint.base(ops, TopBarLayout.TEXT, PocketopPaint.Weight.MEDIUM), TopBarLayout.TEXT,
                PocketopPaint.Weight.MEDIUM, Palette.TEXT, false);
        return chip("clock", w, ops, null);
    }

    /**
     * 카메라·마이크 칩: 아이콘 하나이고, 마우스를 대면 연 프로그램이 보인다. 색은 폰 머리줄과 같다: 켜짐 초록, 골라서 끔(빗금) 흰색, 막힘 노랑.
     * 게스트가 열어 두지 않았으면 null
     */
    private static JSONObject mediaChip(PocketopPaint p, String id, MediaInUse.Kind k, MediaInUse.Snapshot s) throws JSONException {
        boolean off = s.off(k);
        if (!off && !s.live(k)) return null;
        boolean cam = k == MediaInUse.Kind.CAMERA;
        PaintOps ops = new PaintOps(p);
        float w = TopBarLayout.CHIP_MIN_W;
        ops.fillRound(0, TopBarLayout.pillTop(), w, TopBarLayout.pillBottom(), TopBarLayout.RADIUS, Palette.SURFACE0);
        ops.icon(MediaInUse.glyph(k, off), w / 2, TopBarLayout.HEIGHT / 2f, TopBarLayout.CHIP_TEXT,
                s.blocked(k) != null ? Palette.YELLOW : off ? Palette.TEXT : Palette.GREEN);
        String tip = Texts.get(off ? cam ? R.string.bar_camera_off : R.string.bar_mic_off : cam ? R.string.bar_camera_live : R.string.bar_mic_live);
        if (s.app(k) != null) tip += " · " + s.app(k);
        if (s.blocked(k) != null) tip = s.blocked(k).get();
        return chip(id, w, ops, s.note(k) == null ? tip : tip + " · " + s.note(k).get());
    }

    private static JSONObject chip(String id, float w, PaintOps ops, String tip) throws JSONException {
        return new JSONObject().put("id", id).put("w", PaintOps.n(w)).put("ops", ops.ops()).put("tip", tip == null ? JSONObject.NULL : tip);
    }

    private static JSONObject panel(PanelOps p) throws JSONException {
        return new JSONObject().put("w", PaintOps.n(p.w)).put("h", PaintOps.n(p.h)).put("ops", p.ops).put("at", p.at);
    }

}
