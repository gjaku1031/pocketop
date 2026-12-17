package io.github.gjaku1031.pocketop;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import io.github.gjaku1031.pocketop.moonlight.AndroidStreamEngine;
import io.github.gjaku1031.pocketop.moonlight.MoonlightStream;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 세션이 기기에 시키는 일의 운영 adapter (#48). 앱 Context 만 쓴다: Activity 가 없어도(최근 앱에서 지운 뒤)
 * 폰 터미널의 셸이 이어져야 한다.
 */
final class AndroidSessionPlatform implements Session.Platform {
    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());

    AndroidSessionPlatform(Context app) { this.app = app; }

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

    @Override public void startProgram(io.github.gjaku1031.pocketop.extension.ExtensionRun run, java.util.function.IntConsumer ended) {
        ((PocketopApp) app).actions().monitor(run, code -> main.post(() -> ended.accept(code)));
    }

    @Override public void stopProgram(io.github.gjaku1031.pocketop.extension.ExtensionRun run) { ((PocketopApp) app).actions().stop(run); }

}
