package io.github.gjaku1031.pocketop;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import io.github.gjaku1031.pocketop.connect.MachineCheck;
import io.github.gjaku1031.pocketop.connect.MachineDirectory;
import io.github.gjaku1031.pocketop.connect.MachineStats;
import io.github.gjaku1031.pocketop.connect.MachineWatch;
import io.github.gjaku1031.pocketop.media.MediaInUse;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.ui.CanvasPaint;
import io.github.gjaku1031.pocketop.ui.ConnectDetail;
import io.github.gjaku1031.pocketop.ui.DesktopBar;
import io.github.gjaku1031.pocketop.ui.MachineDetail;
import io.github.gjaku1031.pocketop.ui.TopBarLine;
import io.github.gjaku1031.pocketop.ui.TopBarMeter;
import io.github.gjaku1031.pocketop.ui.UsageDetail;
import io.github.gjaku1031.pocketop.usage.ClaudeUsage;
import io.github.gjaku1031.pocketop.widget.BuiltinWidgets;

import java.util.ArrayList;
import java.util.List;

/**
 * 데스크탑 위 막대에 넘길 값 (ADR-0031 결정 5, #412 ② 에서 옛 모니터 상단 바의 칩·연결 창이 하던 값 모으기를 옮겼다).
 * 칩(연결·머신 CPU·RAM·Claude 사용량·카메라와 마이크 사용 중·시계)과 칩 아래 창 셋(연결 목록·머신 상세·사용량 상세)을 같은 그리기 코드로 적어
 * {@code /run/pocketop/pocketop-bar.json} 에 쓴다 ({@link DesktopBarFile}, 같은 값이면 다시 쓰지 않음). 위젯이 창을 열고 닫은 것은
 * {@link DesktopBarLink} 로 듣는다.
 * <p>
 * 들여다보기 (ADR-0029 결정 7 의 예외, ADR-0031 결정 5): 모니터 화면이 있는 동안만 ({@link #start}·{@link #stop}, 모니터 화면이 부른다).
 * 붙은 머신은 데스크탑이 모니터 앱일 때 10초(머신 창이 열리면 2초)마다 ({@link MachineWatch}).
 * 연결 목록의 머신들은 뒤에서 45초(연결 창이 열리면 5초)마다 ({@link MachineDirectory}): 창은 마지막 값을 바로 그린다.
 * 연결 창은 보기만 한다: 줄을 눌러 붙지 않는다 (사용자 12-07).
 * <p>
 * 프로세스에 하나 ({@link #of}): Activity 가 다시 만들어져도 값·연결이 이어진다. Activity 를 모른다. 메인 스레드 전용.
 */
final class DesktopBarFeed {
    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다 (start 에 MonitorPresentation 이 getApplicationContext 를 넘긴다)
    private static DesktopBarFeed instance;

    /** 이 프로세스의 것 (처음 부를 때 만든다) */
    static DesktopBarFeed of(Session session) {
        if (instance == null) instance = new DesktopBarFeed(session);
        return instance;
    }

    private final Session session;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** 붙은 머신 (데스크탑 터미널·폰 터미널의 pocketop-herdr 가 적은 것) */
    final MachineWatch watch;
    /** 연결 목록의 머신들과 마지막 확인 값 */
    private final MachineDirectory directory;
    private final DesktopBarFile file = new DesktopBarFile();
    private final DesktopBarLink link;
    /** 확장이 낸 칩 */
    final DesktopBarWidgets widgets;
    /** 글을 재는 붓 (그리지 않음) */
    private final CanvasPaint measure = new CanvasPaint();
    private boolean started;
    private android.content.Context app;
    /** 붙은 머신의 에이전트를 보는 것을 그만두기, 보고 있지 않으면 null */
    private Runnable agentsOff;
    /** 일하는 에이전트가 있다 */
    private boolean working;
    /** 시간대 듣기를 그만두는 것 (started 인 동안) */
    private Runnable zoneOff;
    /** 카메라·마이크를 열고 닫은 것 (#159). 바꾼 스레드에서 온다 */
    private final Runnable media = () -> main.post(this::changed);
    /** 위젯에 열린 창 (connect·machine·usage, 확장의 위젯이면 그 id, 없으면 null) */
    private String open;
    /** 연결 창이 열린 동안의 줄 차례 (열 때 정한다, 닫혔으면 null) */
    private List<String> connectOrder;

    /** 창 셋(connect·machine·usage)의 마지막 그림과 그 값: 값이 바뀔 때만 다시 그린다 (메인 스레드의 글 재기를 줄인다) */
    private final DesktopBar.PanelOps[] panels = new DesktopBar.PanelOps[3];
    private String connectKey;
    private Object[] machineKey;
    private ClaudeUsage usageKey;

    private DesktopBarFeed(Session session) {
        this.session = session;
        // 위 막대가 보이는 동안만 붙은 머신을 들여다본다: 문라이트 때는 보일 곳이 없다
        watch = new MachineWatch(() -> session.monitorApp() == MonitorApp.DESKTOP, this::changed);
        directory = new MachineDirectory(this::changed);
        widgets = new DesktopBarWidgets(session, this::changed);
        link = new DesktopBarLink(this::panel, widgets::press, widgets::deskSeen);
    }

    /** 모니터 화면이 생김: 들여다보기를 시작하고 위젯의 창 소식을 듣는다 */
    void start(android.content.Context app, DesktopBarWidgets.Host host) {
        this.app = app;
        widgets.start(app, host);
        if (started) return;
        started = true;
        watch.start();
        directory.start();
        link.start();
        zoneOff = TimeZoneWatch.on(app, this::zoneChanged);
        MediaInUse.addObserver(media);
        changed();
    }

    /** 폰의 시간대가 바뀜 (#61): 창의 '확인 20:10:05' 같은 시각도 다시 그린다 */
    private void zoneChanged() {
        connectKey = null;
        machineKey = null;
        panels[2] = null;
        changed();
    }

    /** 모니터 화면이 닫힘 (모니터를 뽑음): 머신을 들여다보지 않는다. 위 막대에는 마지막 값이 남는다 (위젯이 오래됨을 보인다) */
    void stop() {
        if (!started) return;
        started = false;
        widgets.stop();
        watch.stop();
        watch.setFast(false);
        directory.stop();
        directory.setFast(false);
        zoneOff.run();
        MediaInUse.removeObserver(media);
        session.showUsage(false);
        watchAgents(false);
    }

    /**
     * Claude 사용량이 지금 보이나 (이 저장소 #172). 보이는 곳은 위 막대의 칩과 그 칩의 창뿐이다 (폰 화면의 사용량은 폰의 CPU·RAM 이다, ADR-0045)
     *
     * @param order 막대에 켜 둔 것들의 위젯 id
     * @param open  열린 창, 없으면 null
     */
    static boolean usageShown(boolean screen, MonitorApp front, List<String> order, String open) {
        return screen && front == MonitorApp.DESKTOP && (order.contains(BuiltinWidgets.barId("usage")) || "usage".equals(open));
    }

    /**
     * 에이전트가 일하는지 볼까 (이 저장소 #179). 마스코트가 막대에 보이는 동안만이다: 10초마다 서버의 herdr 에 묻는다 ({@link PaneSource})
     *
     * @param bar   우리 막대 위젯이 보인다
     * @param order 막대에 켜 둔 것들의 위젯 id
     * @param chip  사용량 칩의 모양, 보일 사용량이 없으면 null
     */
    static boolean agentsShown(boolean bar, List<String> order, TopBarMeter chip) {
        return bar && chip != null && order.contains(BuiltinWidgets.barId("usage"));
    }

    /** 확장의 위젯이 쓰는 원천 {@code panes} 와 같은 것이라 함께 보일 때도 한 번만 묻는다 */
    private void watchAgents(boolean on) {
        if (on == (agentsOff != null)) return;
        if (!on) {
            agentsOff.run();
            agentsOff = null;
            working = false;
            return;
        }
        agentsOff = WidgetSources.of(app, session).all().get(BuiltinWidgets.PANES).open(v -> {
            if (working == v.busy()) return;
            working = v.busy();
            main.post(this::changed);
        });
    }

    /** 위젯의 창이 열림·닫힘 ({@link DesktopBarLink}, 바뀔 때와 열린 동안 박자마다). which = connect·machine·usage 나 확장의 위젯 id, 닫히면 null */
    private void panel(String which) {
        if (!java.util.Objects.equals(which, open)) {
            open = which;
            watch.setFast("machine".equals(which));
            boolean connect = "connect".equals(which);
            connectOrder = connect ? ConnectDetail.order(directory.hosts(), directory::get, watch.target()) : null;
            directory.setFast(connect);
        }
        changed();
    }

    /** 모니터 앱이 바뀜: 데스크탑이 앞일 때만 아이콘이 움직이고(#429) 확장의 칩을 읽는다 */
    void frontChanged() {
        widgets.frontChanged();
        changed();
    }

    /** 값이 바뀜 (붙은 머신·머신 목록·사용량·카메라와 마이크·확장의 칩·칩의 차례): 위 막대 값을 다시 적는다. 같은 글이면 쓰지 않는다 */
    void changed() {
        session.showUsage(usageShown(started, session.monitorApp(), widgets.order(), open));
        long now = System.currentTimeMillis(), el = SystemClock.elapsedRealtime();
        ClaudeUsage u = session.claudeUsage();
        TopBarMeter usage = TopBarLine.usage(u);
        watchAgents(agentsShown(started && widgets.barUp(), widgets.order(), usage));
        String target = watch.target();
        MachineStats stats = watch.stats();
        boolean failing = watch.failing();
        long statsAt = watch.statsAt();

        List<String> hosts = directory.hosts();
        List<ConnectDetail.Row> rows = new ArrayList<>();
        for (String h : connectOrder != null ? connectOrder : ConnectDetail.order(hosts, directory::get, target))
            rows.add(ConnectDetail.Row.of(h, directory.get(h), target));
        int hidden = Math.max(0, hosts.size() - ConnectDetail.MAX_ROWS);
        long checked = checkedAt(hosts);
        String ck = ConnectDetail.key(rows, hidden, checked);
        if (!ck.equals(connectKey)) {
            connectKey = ck;
            panels[0] = DesktopBar.panel(measure, ConnectDetail.W, p -> ConnectDetail.render(p, 0, 0, rows, hidden, checked), checked);
        }
        if (!directory.on()) {   // 확장의 것이거나 없는 것이다 (#144)
            panels[0] = null;
            connectKey = null;
        }
        Object[] mk = {target, stats, failing, statsAt};
        if (!java.util.Arrays.equals(mk, machineKey)) {   // stats 는 받을 때마다 새 객체 (같은 객체 = 같은 값)
            machineKey = mk;
            panels[1] = DesktopBar.panel(measure, MachineDetail.W, p -> MachineDetail.render(p, 0, 0, target, stats, failing, statsAt), statsAt);
        }
        if (u != usageKey || panels[2] == null) {   // 사용량도 받을 때마다 새 객체
            usageKey = u;
            panels[2] = DesktopBar.panel(measure, UsageDetail.W, p -> UsageDetail.render(p, 0, 0, u, el), usageAt(u, now, el));
        }
        file.write(DesktopBar.body(measure, target, failing, TopBarLine.machine(target, stats, failing), usage,
                TopBarLine.clock(now), TopBarLine.zone(now), panels, anim(stats, failing), MediaInUse.now(),
                widgets.order(), widgets.chips(measure), widgets.desk(measure)), now);
    }

    /**
     * 위 막대 아이콘의 움직임 (#429): 데스크탑이 모니터 앱일 때만 (뒤에 있는 데스크탑이 다시 그리지 않게). 톱니바퀴는 붙은 머신 CPU 30% 부터.
     * 마스코트는 붙은 머신의 에이전트가 하나라도 일하는 동안 ({@link #watchAgents})
     */
    private DesktopBar.Anim anim(MachineStats s, boolean failing) {
        if (session.monitorApp() != MonitorApp.DESKTOP) return DesktopBar.Anim.NONE;
        return DesktopBar.Anim.of(s == null || failing ? Double.NaN : s.cpu * 100, working);
    }

    /** 마지막으로 머신 목록을 확인한 때 (벽시계 ms, 아직이면 0) */
    private long checkedAt(List<String> hosts) {
        long at = 0;
        for (String h : hosts) {
            MachineCheck.Info i = directory.get(h);
            if (i != null) at = Math.max(at, i.checkedAt);
        }
        return at;
    }

    /** 사용량을 게스트 스크립트가 받은 때 (벽시계 ms, 모르면 0) */
    private static long usageAt(ClaudeUsage u, long now, long elapsed) {
        if (u == null || u.syncedAgoSec < 0) return 0;
        return now - (u.syncedAgoSec + Math.max(0, elapsed - u.receivedMs) / 1000) * 1000;
    }

    /**
     * 디버그 {@code gui desktop-bar} (#421, docs/DEBUGGING.md): "" = 칩 id·너비, 창 크기, 열린 데스크탑 창, 마지막으로 쓴 때.
     * json = 마지막으로 쓴 pocketop-bar.json 글 그대로. 부를 때 값을 새로 만들어 쓴다 (같으면 쓰지 않음)
     */
    @NotShown("디버그 인텐트의 답")
    String debug(String c) {
        changed();
        String j = file.last();
        if ("json".equals(c)) return j.isEmpty() ? "아직 쓰지 않음 (게스트 없음)" : j;
        if (c != null && !c.isEmpty()) return "모르는 명령: " + c + " (빈 값 | json)";
        if (j.isEmpty()) return "아직 쓰지 않음 (게스트 없음)";
        try {
            org.json.JSONObject o = new org.json.JSONObject(j);
            StringBuilder b = new StringBuilder("칩");
            org.json.JSONArray chips = o.getJSONArray("chips");
            for (int i = 0; i < chips.length(); i++)
                b.append(' ').append(chips.getJSONObject(i).getString("id")).append('=').append(chips.getJSONObject(i).get("w"));
            b.append(" · 창");
            org.json.JSONObject ps = o.getJSONObject("panels");
            for (java.util.Iterator<String> it = ps.keys(); it.hasNext(); ) {
                String k = it.next();
                b.append(' ').append(k).append('=').append(ps.getJSONObject(k).get("w")).append('x').append(ps.getJSONObject(k).get("h"));
            }
            long ago = SystemClock.elapsedRealtime() - file.lastAt();
            return b.append(" · 열린 창 ").append(open == null ? "없음" : open).append(" · 들여다보기 ").append(started ? "켬" : "끔")
                    .append(" · 바탕 ").append(widgets.deskState()).append(" · 마지막 씀 ").append(ago / 1000).append("초 전").append(" · ").append(j.length()).append("바이트").toString();
        } catch (org.json.JSONException e) {
            return "값을 읽지 못함";
        }
    }
}
