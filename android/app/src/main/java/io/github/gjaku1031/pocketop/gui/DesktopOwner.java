package io.github.gjaku1031.pocketop.gui;

import android.util.Log;

/**
 * 데스크탑의 주인: 띄우기·끝나기를 기다리기·다시 띄우기를 스레드 하나가 맡는다.
 * 밖에서는 바라는 것만 알린다 — 모니터 Surface 가 있다·없다({@link #surface}), 설치가 끝났다({@link #installed}), 끝내는 중({@link #quit}).
 * 몇 번을 겹쳐 알려도 띄우는 곳은 {@link #run} 한 곳이라 둘이 되지 않는다.
 * (전에는 알릴 때마다 띄우는 스레드를 만들었고, '떠 있나'로 보던 Process 는 그 스레드가 나중에 채워 그 사이의 알림이 하나를 더 띄웠다.)
 * <p>
 * 게스트를 만지는 일은 {@link Port} 가 한다 (단위 시험은 가짜로).
 */
final class DesktopOwner implements Runnable {
    /** 주인 스레드에서만 불린다 */
    interface Port {
        /** 데스크탑이 깔려 있어 띄울 수 있다. 아니면 시도하지 않고, 실패로도 세지 않는다 */
        boolean usable();
        /** 앞 데스크탑이 남긴 프로세스를 치운다. 띄우기 바로 전마다 */
        void sweep();
        /** 소리와 데스크탑을 띄운다 */
        Process start() throws Exception;
        /** 띄운 것을 주인이 쥔 뒤에: 받기 시작하는지 지켜보다 {@link #cameUp} 을 부른다 */
        void started(Process p);
        /** 메인 프로세스에 알린다 ({@code GuiService.DESKTOP_*}) */
        void state(int state);
        /**
         * 데스크탑이 돌기 시작했다·끝났다. 도는 동안 Wi-Fi 의 멀티캐스트를 받게 한다 (ADR-0071): 게스트의 프로그램(Wine 의 메신저 등)이
         * 같은 망의 기기를 찾는 mDNS·SSDP 는 안드로이드가 막아 둔 멀티캐스트로 온다
         * @param on 돌기 시작했으면 true, 끝났으면 false
         */
        void running(boolean on);
        /** 흐른 시각 (ms) */
        long now();
    }

    private final Port port;
    private final long relaunchDelayMs;
    private final DesktopRestarts restarts = new DesktopRestarts();

    // 아래는 모두 this 를 쥐고
    private boolean surface, quitting, gaveUp, up;
    /** 떠 있거나 띄우는 중인 것을 일부러 내린다 ({@link #stop}): 그 끝은 실패가 아니다 */
    private boolean stopping;
    /** 설치되지 않은 것을 보았다: 다음 알림까지 다시 보지 않는다 */
    private boolean missing;
    private Process running;

    /** @param relaunchDelayMs 끝난 뒤 다시 띄우기까지: 게스트 프로그램이 내려가고 소켓이 닫힐 틈 */
    DesktopOwner(Port port, long relaunchDelayMs) {
        this.port = port;
        this.relaunchDelayMs = relaunchDelayMs;
    }

    /** 모니터 Surface 를 받았다·놓았다. 놓아도 떠 있는 데스크탑은 그대로 두고, 끝났을 때 다시 띄우지 않을 뿐이다 */
    synchronized void surface(boolean attached) {
        surface = attached;
        if (attached) again();
    }

    /** 설치 일이 끝났다: 깔려 있지 않아 기다렸거나 그만뒀으면 다시 해 본다 */
    synchronized void installed() { again(); }

    /** 새 기회: 떠 있지 않으면 그만둔 것을 풀고 처음부터 센다 */
    private void again() {
        if (!running()) { restarts.reset(); gaveUp = false; }
        missing = false;
        notifyAll();
    }

    /** 끝내는 중: 다시 띄우지 않는다. 떠 있는 데스크탑을 준다 (없으면 null) */
    synchronized Process quit() {
        quitting = true;
        notifyAll();
        return running;
    }

    /**
     * 데스크탑만 내린다 (#40): 컴포지터와 그 위에 뜬 확장의 모니터 앱은 남는다. 다음 {@link #surface} 알림까지 다시 띄우지 않는다.
     * 떠 있는 데스크탑을 준다 (없으면 null): 부른 쪽이 끝내고, 남은 프로세스는 주인 스레드가 치운다 (새로 띄우는 것과 겹치지 않게)
     */
    synchronized Process stop() {
        surface = false;
        stopping = true;
        return running;
    }

    synchronized boolean running() { return running != null && running.isAlive(); }

    /** 데스크탑이 떠서 받고 있다 */
    synchronized boolean up() { return up; }

    /** p 가 받기 시작했다. 그새 끝나 다른 것으로 바뀌었으면 false */
    synchronized boolean cameUp(Process p) {
        if (running != p) return false;
        up = true;
        return true;
    }

    @Override public void run() {
        try {
            while (awaitWanted()) {
                if (!port.usable()) {
                    Log.i(GuiService.TAG, "데스크탑이 깔려 있지 않음: 설치가 끝나면 띄운다");
                    continue;
                }
                synchronized (this) { missing = false; }
                port.state(GuiService.DESKTOP_STARTING);
                port.sweep();
                int code = -1;   // 띄우지 못했다
                try {
                    Process p = port.start();
                    boolean late;
                    synchronized (this) { running = p; late = quitting || stopping; }
                    port.running(true);
                    try {
                        if (late) p.destroy();   // 띄우는 사이에 끝내라고 했다: quit·stop 은 이 프로세스를 못 봤다
                        else port.started(p);
                        code = p.waitFor();
                    } finally {
                        port.running(false);
                    }
                    Log.i(GuiService.TAG, "데스크탑 종료 " + code);
                } catch (InterruptedException e) {
                    throw e;
                } catch (Exception e) {
                    Log.e(GuiService.TAG, "데스크탑 실행 실패", e);
                }
                ended(code);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 띄워야 할 때까지 기다린다. 끝내는 중이면 false. 깔려 있는지 보는 동안 온 알림을 놓치지 않게 missing 을 미리 세운다 */
    private synchronized boolean awaitWanted() throws InterruptedException {
        while (!quitting && (!surface || gaveUp || missing)) wait();
        missing = true;
        stopping = false;
        return !quitting;
    }

    private void ended(int code) throws InterruptedException {
        boolean again, stopped, loggedOut;
        synchronized (this) {
            running = null;
            // 사람이 시작 메뉴에서 로그아웃했다 (#169): 떠 있던 세션이 0 으로 끝난다. KWin 이 죽은 것은 pocketop-kwin 이 신호로 끝내 143 이다 (F-61, kwin-death-test)
            loggedOut = up && code == 0;
            up = false;
            stopped = stopping && !quitting;
            if (stopped) missing = false;   // 그새 다시 띄우라고 했으면 바로 띄운다
        }
        if (stopped) {
            port.sweep();
            return;
        }
        synchronized (this) {
            if (quitting || !surface) return;   // 볼 화면이 없다: 실패로 세지 않고 다음 Surface 를 기다린다
            again = loggedOut || restarts.ended(port.now());
            gaveUp = !again;
        }
        if (!again) {
            Log.w(GuiService.TAG, "데스크탑이 " + DesktopRestarts.WINDOW_MS / 1000 + "초 안에 " + DesktopRestarts.MAX + "번 끝나 다시 띄우지 않음 (files/gui/app.log)");
            port.state(GuiService.DESKTOP_GAVE_UP);
            return;
        }
        port.state(GuiService.DESKTOP_STARTING);
        synchronized (this) {
            long until = System.nanoTime() + relaunchDelayMs * 1_000_000;
            for (long left; !quitting && (left = until - System.nanoTime()) > 0; ) wait(left / 1_000_000 + 1);
        }
    }
}
