package io.github.gjaku1031.pocketop;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import io.github.gjaku1031.pocketop.connect.AgentList;
import io.github.gjaku1031.pocketop.connect.HerdrTarget;
import io.github.gjaku1031.pocketop.connect.MachineLink;
import io.github.gjaku1031.pocketop.connect.MachineWatch;
import io.github.gjaku1031.pocketop.herdr.GuestHerdr;
import io.github.gjaku1031.pocketop.moonlight.AndroidStreamEngine;
import io.github.gjaku1031.pocketop.moonlight.MoonlightStream;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 세션이 기기에 시키는 일의 운영 adapter (#48). 앱 Context 만 쓴다: Activity 가 없어도(최근 앱에서 지운 뒤)
 * 폰 터미널의 셸과 herdr 알림이 이어져야 한다.
 */
final class AndroidSessionPlatform implements Session.Platform {
    /** 알림 쪽 읽기가 다른 요청을 기다리는 상한 (ms): 세션의 패인 찾기 기한 안에 읽을 틈을 남긴다 */
    private static final long LINK_WAIT_MS = 1_000;
    /** 에이전트 목록 한 번의 답을 기다리는 상한 (ms). 넘으면 연결을 닫으므로 세션의 기한보다 길게 둔다 */
    private static final long AGENTS_DEADLINE_MS = 5_000;

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());

    AndroidSessionPlatform(Context app) { this.app = app; }

    /** 게스트 준비는 한 줄로 (겹쳐도 차례로) */
    private final java.util.concurrent.ExecutorService prepareIo = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pocketop-herdr-prepare");
        t.setDaemon(true);
        return t;
    });

    @Override public void prepareGuest() {
        prepareIo.execute(() -> {
            try { GuestHerdr.prepare(); }
            catch (java.io.IOException | RuntimeException e) {
                // 셸은 기다리지 않는다: herdr 가 없으면 pocketop-herdr 가 셸에 말한다. 다음 붙기(앱 다시 켜기)에 다시
                Log.w(GuestHerdr.TAG, "게스트 herdr 준비를 하지 못함", e);
            }
        });
    }

    @Override public java.util.function.Consumer<Boolean> watchUsage(java.util.function.Consumer<io.github.gjaku1031.pocketop.usage.ClaudeUsage> got) {
        return new io.github.gjaku1031.pocketop.usage.GuestClaudeUsage(got)::show;
    }

    @Override public void listenAlerts(io.github.gjaku1031.pocketop.herdr.GuestAlerts.Listener got) {
        new io.github.gjaku1031.pocketop.herdr.GuestAlerts(got).start();
    }

    @Override public void listenOpen(io.github.gjaku1031.pocketop.web.GuestOpen.Opener open) { new io.github.gjaku1031.pocketop.web.GuestOpen(open).start(); }

    @Override public boolean gameStreaming() {
        return ((PocketopApp) app).features().on(io.github.gjaku1031.pocketop.extension.AppFeatures.Feature.GAME_STREAMING);
    }

    @Override public MoonlightStream newMoonlight() {
        // 문라이트의 자체 페이서와 스트림 주사율은 기준 화면이 모니터라는 전제로 돈다 (#217, ADR-0025). 모니터가 실제로 도는 주사율(#270,
        // F-39)은 기준 화면 옆의 도는 주사율 module 이 재고 알린다 (#408): 스트림은 그것만 본다
        // 기준 화면이 모니터인지는 모니터 module 이 판단한다 (#353)
        io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter pacesetter = io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter.of(app);
        io.github.gjaku1031.pocketop.pacesetter.Monitor monitor = io.github.gjaku1031.pocketop.pacesetter.MonitorFeed.of(app).monitor();
        io.github.gjaku1031.pocketop.pacesetter.ActualRefresh rate = io.github.gjaku1031.pocketop.pacesetter.ActualRefreshFeed.of(app);
        AndroidStreamEngine engine = new AndroidStreamEngine(app, () -> monitor.onPacesetter() ? null : Texts.get(R.string.pace_line, pacesetter.status().sub()), rate);
        return new MoonlightStream(engine, new AndroidStreamEngine.PrefsStore(app), rate);
    }

    @Override public void later(long ms, Runnable r) { main.postDelayed(r, ms); }

    /** 진동은 알림창의 채널이 낸다: 폰 화면이 화면에 있으면 목록에만 두고 떨지 않는다 (#195) */
    @Override public void vibrate() { }

    @Override public void startProgram(io.github.gjaku1031.pocketop.extension.ExtensionRun run, java.util.function.IntConsumer ended) {
        ((PocketopApp) app).actions().monitor(run, code -> main.post(() -> ended.accept(code)));
    }

    @Override public void stopProgram(io.github.gjaku1031.pocketop.extension.ExtensionRun run) { ((PocketopApp) app).actions().stop(run); }

    /**
     * herdr 의 터미널 알림 (앱이 머신 붙기를 준비해 주던 우분투의 옛 길, #187 에서 지운다): 확장의 에이전트 알림과 같은 규칙으로 오른쪽 칸의 목록에 (#195).
     * 앱의 줄이라 확장 id 는 비어 있다. 같은 key 의 줄은 하나로 (패인을 찾았으면 key = "머신 pane_id" #388)
     */
    @Override public void notify(String title, String body, String key) {
        ((PocketopApp) app).sideAlerts().add(new io.github.gjaku1031.pocketop.extension.ExtensionAlerts.Alert("", "herdr", key, title.isEmpty() ? "herdr" : title, body, true,
                "other", java.util.List.of()), System.currentTimeMillis());
    }

    /** 패인 찾기의 ssh 읽기 */
    private final java.util.concurrent.ExecutorService agentsIo = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pocketop-herdr-alert");
        t.setDaemon(true);
        return t;
    });

    /**
     * 패인 찾기의 목록 (#388). 그 머신 연결로 한 번 읽되, 다른 요청이 쥐고 있으면 오래 기다리지 않고(그 요청을 시간 넘김으로 닫게 하지 않게) 건너뛴다.
     * 마지막으로 붙은 머신이 아닌 머신의 연결은 남겨 두지 않는다 (MachineLink 가 쓰지 않으면 닫는다, #377)
     */
    @Override public void herdrAgents(String machine, java.util.function.BiConsumer<String, java.util.List<AgentList.Agent>> got) {
        agentsIo.execute(() -> {
            String m = machine != null ? machine : HerdrTarget.machine(MachineWatch.readAttached());
            java.util.List<AgentList.Agent> agents = m == null ? null
                    : MachineLink.of(m).tryAgents(LINK_WAIT_MS, AGENTS_DEADLINE_MS);
            main.post(() -> got.accept(agents == null ? null : m, agents));
        });
    }

}
