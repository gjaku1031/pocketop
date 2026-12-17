package io.github.gjaku1031.pocketop;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import io.github.gjaku1031.pocketop.media.MediaInUse;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.ui.CanvasPaint;
import io.github.gjaku1031.pocketop.ui.DesktopBar;
import io.github.gjaku1031.pocketop.ui.TopBarLine;

/**
 * 데스크탑 위 막대에 넘길 값 (ADR-0031 결정 5, #412 ② 에서 옛 모니터 상단 바의 칩이 하던 값 모으기를 옮겼다).
 * 칩(카메라와 마이크 사용 중·시계·확장의 칩)과 확장의 칩 아래 창을 같은 그리기 코드로 적어
 * {@code /run/pocketop/pocketop-bar.json} 에 쓴다 ({@link DesktopBarFile}, 같은 값이면 다시 쓰지 않음). 위젯이 창을 열고 닫은 것은
 * {@link DesktopBarLink} 로 듣는다. 앱의 연결 칩과 머신 칩(붙은 머신 들여다보기)은 머신 붙기와 함께 뺐다 (#187).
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
    private final DesktopBarFile file = new DesktopBarFile();
    private final DesktopBarLink link;
    /** 확장이 낸 칩 */
    final DesktopBarWidgets widgets;
    /** 글을 재는 붓 (그리지 않음) */
    private final CanvasPaint measure = new CanvasPaint();
    private boolean started;
    private android.content.Context app;
    /** 시간대 듣기를 그만두는 것 (started 인 동안) */
    private Runnable zoneOff;
    /** 카메라·마이크를 열고 닫은 것 (#159). 바꾼 스레드에서 온다 */
    private final Runnable media = () -> main.post(this::changed);
    /** 위젯에 열린 창 (확장의 위젯 id, 없으면 null) */
    private String open;

    private DesktopBarFeed(Session session) {
        this.session = session;
        widgets = new DesktopBarWidgets(session, this::changed);
        link = new DesktopBarLink(this::panel, widgets::press, widgets::deskSeen);
    }

    /** 모니터 화면이 생김: 위젯의 창 소식을 듣는다 */
    void start(android.content.Context app, DesktopBarWidgets.Host host) {
        this.app = app;
        widgets.start(app, host);
        if (started) return;
        started = true;
        link.start();
        zoneOff = TimeZoneWatch.on(app, this::changed);
        MediaInUse.addObserver(media);
        changed();
    }

    /** 모니터 화면이 닫힘 (모니터를 뽑음): 위 막대에는 마지막 값이 남는다 (위젯이 오래됨을 보인다) */
    void stop() {
        if (!started) return;
        started = false;
        widgets.stop();
        zoneOff.run();
        MediaInUse.removeObserver(media);
    }

    /** 위젯의 창이 열림·닫힘 ({@link DesktopBarLink}, 바뀔 때와 열린 동안 박자마다). which = 확장의 위젯 id, 닫히면 null */
    private void panel(String which) {
        open = which;
        changed();
    }

    /** 모니터 앱이 바뀜: 데스크탑이 앞일 때만 아이콘이 움직이고(#429) 확장의 칩을 읽는다 */
    void frontChanged() {
        widgets.frontChanged();
        changed();
    }

    /** 값이 바뀜 (카메라와 마이크·확장의 칩·칩의 차례·시간대): 위 막대 값을 다시 적는다. 같은 글이면 쓰지 않는다 */
    void changed() {
        long now = System.currentTimeMillis();
        // 아이콘의 움직임 (#429): 데스크탑이 모니터 앱일 때만 (뒤에 있는 데스크탑이 다시 그리지 않게)
        DesktopBar.Anim anim = session.monitorApp() == MonitorApp.DESKTOP ? DesktopBar.Anim.FRONT : DesktopBar.Anim.NONE;
        file.write(DesktopBar.body(measure, TopBarLine.clock(now), TopBarLine.zone(now), anim, MediaInUse.now(),
                widgets.order(), widgets.chips(measure), widgets.desk(measure)), now);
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
            return b.append(" · 열린 창 ").append(open == null ? "없음" : open).append(" · 듣기 ").append(started ? "켬" : "끔")
                    .append(" · 바탕 ").append(widgets.deskState()).append(" · 마지막 씀 ").append(ago / 1000).append("초 전").append(" · ").append(j.length()).append("바이트").toString();
        } catch (org.json.JSONException e) {
            return "값을 읽지 못함";
        }
    }
}
