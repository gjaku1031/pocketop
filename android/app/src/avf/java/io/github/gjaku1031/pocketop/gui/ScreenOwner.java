package io.github.gjaku1031.pocketop.gui;

import android.util.Log;

import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.vm.VmClient;

import java.io.IOException;

/**
 * 게스트의 화면을 모니터에 잇는 일의 주인. 밖에서는 바라는 것과 일어난 일만 알리고(모니터 창, 가상 머신의 상태, 데스크탑을 바라나, 렌더러가 멈춤),
 * 켜기·잇기·다시 잇기는 스레드 하나({@link #run})가 차례로 한다. {@code S} 는 진짜로는 Surface.
 * <p>
 * 정한 것 (단위 시험 {@code ScreenOwnerTest}):
 * <ul>
 * <li>모니터를 뽑아도 이음은 그대로다. 창만 떼고 마지막 그림을 쥐고 있다가, 다시 꽂으면 바로 올린다.</li>
 * <li>이음의 크기는 이을 때의 창으로 정해지고 도중에 바뀌지 않는다. 다른 크기의 창이 오면 그림을 맞춰 늘린다({@link ScreenFit}): 다시 이으면
 *     게스트의 GPU 를 쓰던 프로그램이 모두 죽는다. 새 크기로 잇는 것은 데스크탑을 껐다 켤 때다.</li>
 * <li>주사율은 이음에는 모니터가 낼 수 있는 가장 높은 것을 알리고, 박자는 지금 도는 것을 바로 따른다.</li>
 * <li>렌더러만 멈추면 우분투는 두고 다시 잇는다. 잇달아 멈추면 그만둔다 ({@link DesktopRestarts}). 새 창은 새 기회다.</li>
 * </ul>
 */
final class ScreenOwner<S> implements Runnable {
    /** 렌더러 하나와 그것이 그리는 창 */
    interface Link<S> {
        /** 게스트와 인사하고 돌기 시작한다. 몇 초까지 막힌다 */
        void start() throws IOException;

        /** 창에 올린다. 돌아온 뒤에는 앞의 창에 올리지 않는다 */
        void show(S surface, ScreenFit fit, float wantedHz);

        /** 창에서 손을 뗀다 */
        void hide();

        /** 모니터가 지금 도는 주사율 */
        void refresh(float hz);

        /** 렌더러를 끝낸다. 돌아온 뒤에는 {@link ScreenOwner#painted}·{@link ScreenOwner#stopped} 를 부르지 않는다 */
        void close();
    }

    /** 주인 스레드에서 부른다 ({@link #state}·{@link #fit} 만 다른 스레드에서도, 자물쇠를 쥔 채로) */
    interface Port<S> {
        void startMachine();

        /**
         * 이 크기의 화면을 만든다. 아직 돌지 않는다
         *
         * @throws IOException 이 폰에서는 안 된다: 다시 해도 같다
         */
        Link<S> open(int w, int h, float hz) throws IOException;

        /** 게스트의 데스크탑 세션을 띄우거나 내린다. 이미 그러면 아무 일도 없다 */
        void session(boolean on) throws IOException;

        /** 메인 프로세스에 알린다 ({@code DesktopCodes.DESKTOP_*}) */
        void state(int state);

        void fit(ScreenFit fit);

        /** 흐른 시각 (ms) */
        long now();
    }

    /** 이음이 안 됐거나 끊긴 뒤 다시 잇기까지 (ms) */
    static final long AGAIN_MS = 1_000;

    private enum Step { START, OPEN, CLOSE, STOP_SESSION, GIVE_UP, QUIT }

    private final Port<S> port;
    private final DesktopRestarts restarts = new DesktopRestarts();

    // 아래는 모두 this 를 쥐고
    private S surface;
    private int w, h;
    private OutputRefresh hz;
    /** 아직 모르면 null */
    private VmClient.State machine;
    private boolean wanted = true, quitting;
    /** 꺼져 있는 가상 머신을 켜도 된다: 새 창이 왔거나 사용자가 켰다. 한 번 켜 보면 지운다 */
    private boolean mayStart;
    /** 데스크탑을 껐다: 세션을 내리고 이음을 끝내야 한다 */
    private boolean stopSession;
    /** 이 이음의 세션을 이미 내렸다: 끄기 뒤에 오는 끝내기가 또 내리지 않는다 */
    private boolean sessionDown;
    private boolean gaveUp, up;
    private Link<S> link;
    /** 이음의 크기 */
    private int linkW, linkH;
    /** link 의 렌더러가 스스로 멈췄다 */
    private boolean linkDead;
    /** 이보다 먼저 잇지 않는다 ({@link Port#now}) */
    private long notBefore;

    ScreenOwner(Port<S> port) { this.port = port; }

    // ================= 밖에서 =================
    /** 모니터의 창을 받았다. 이미 이어져 있으면 돌아왔을 때 올라가 있다 */
    synchronized void surface(S s, int w, int h, OutputRefresh hz) {
        surface = s;
        this.w = w;
        this.h = h;
        this.hz = hz;
        again();
        if (link != null) showLink();
    }

    /** 창이 곧 없어진다. 돌아왔을 때 손을 떼었다 */
    synchronized void clear() {
        surface = null;
        if (link != null) link.hide();
    }

    synchronized void refresh(float activeHz) {
        if (hz == null) return;
        hz = new OutputRefresh(hz.wantedHz, activeHz);
        if (link != null) link.refresh(hz.guestHz);
    }

    synchronized void machine(VmClient.State now) {
        machine = now;
        if (now == VmClient.State.STARTING || now == VmClient.State.UP) gaveUp = false;   // 밖에서 켰다 (명령, 터미널)
        if (now == VmClient.State.UP || now == VmClient.State.STOPPING) mayStart = false;
        notifyAll();
    }

    synchronized void wanted(boolean on) {
        if (on == wanted) return;
        wanted = on;
        if (!on) {
            stopSession = true;
            up = false;
        }
        again();
    }

    /** 데스크탑이 막 깔렸다 */
    synchronized void installed() { again(); }

    /** 새 기회: 떠 있지 않으면 그만둔 것을 풀고 처음부터 센다 */
    private void again() {
        mayStart = machine != VmClient.State.UP;
        if (!up) {
            restarts.reset();
            gaveUp = false;
        }
        notifyAll();
    }

    /** 이 이음에 첫 장이 나왔다: 데스크탑이 떴다 */
    synchronized void painted(Link<S> from) {
        if (from != link || linkDead || stopSession) return;
        up = true;
        port.state(DesktopCodes.DESKTOP_UP);
    }

    /** 이 이음의 렌더러가 스스로 멈췄다 */
    synchronized void stopped(Link<S> from) {
        if (from != link) return;
        linkDead = true;
        notifyAll();
    }

    synchronized boolean up() { return up; }

    /** 끝낸다: {@link #run} 이 세션을 내리고 이음을 끝낸 뒤 돌아온다 */
    synchronized void quit() {
        quitting = true;
        notifyAll();
    }

    /** 지금을 한 줄로 */
    @NotShown("로그와 dumpsys 의 답")
    synchronized String describe() {
        return "가상 머신 " + machine + ", 창 " + (surface == null ? "없음" : w + "x" + h + " " + hz) + ", 이음 "
                + (link == null ? "없음" : linkW + "x" + linkH + (linkDead ? " (멈춤)" : "")) + (up ? ", 뜸" : "") + (gaveUp ? ", 그만둠" : "") + (wanted ? "" : ", 끔");
    }

    // ================= 주인 스레드 =================
    /** 잇따라 잇지 못하는 동안이다: 1초마다 같은 줄을 남기지 않는다 */
    private boolean refused;

    @Override public void run() {
        try {
            for (Step s; ; ) {
                s = next();
                if (!refused) Log.i(DesktopCodes.TAG, "화면: " + s + " — " + describe());
                switch (s) {
                    case START: start(); break;
                    case OPEN: open(); break;
                    case CLOSE: ended(); break;
                    case STOP_SESSION: stopSession(); break;
                    case GIVE_UP: giveUp(); break;
                    case QUIT:
                        stopSession();
                        return;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 할 일이 생길 때까지 기다린다 */
    private synchronized Step next() throws InterruptedException {
        while (true) {
            if (quitting) return Step.QUIT;
            if (stopSession) return Step.STOP_SESSION;
            if (link != null && (linkDead || machine != VmClient.State.UP)) return Step.CLOSE;
            long wait = 0;
            if (link == null && wanted && surface != null && !gaveUp && machine != null) {
                switch (machine) {
                    case OFF: case DIED: return mayStart ? Step.START : Step.GIVE_UP;
                    case UP:
                        wait = notBefore - port.now();
                        if (wait <= 0) return Step.OPEN;
                        break;
                    default:
                }
            }
            wait(wait);
        }
    }

    private void start() {
        synchronized (this) {
            mayStart = false;
            machine = VmClient.State.STARTING;   // 켜는 중이라는 말이 오기 전에 다시 보고 그만두지 않게
            port.state(DesktopCodes.DESKTOP_STARTING);
        }
        port.startMachine();
    }

    private void open() {
        int w, h;
        float hz;
        synchronized (this) {
            w = this.w;
            h = this.h;
            hz = Math.max(this.hz.wantedHz, this.hz.guestHz);
            up = false;
            port.state(DesktopCodes.DESKTOP_STARTING);
        }
        Link<S> l;
        try {
            l = port.open(w, h, hz);
        } catch (IOException e) {
            Log.e(DesktopCodes.TAG, "화면을 만들지 못함", e);
            giveUp();
            return;
        }
        synchronized (this) {
            link = l;
            linkW = w;
            linkH = h;
            linkDead = sessionDown = false;
            if (surface != null) showLink();
        }
        try {
            l.start();
        } catch (IOException e) {
            if (!refused) Log.w(DesktopCodes.TAG, "렌더러를 게스트에 잇지 못함: 될 때까지 다시 해 봄", e);
            refused = true;
            close();
            // 게스트가 덜 떴거나 앞의 이음을 아직 놓지 않았다: 될 때까지 다시. 너무 오래면 모니터 안내가 말한다 (MonitorNotice 90초)
            synchronized (this) { notBefore = port.now() + AGAIN_MS; }
            return;
        }
        refused = false;
        session(true);
    }

    /** 이음을 창에 맞춘다. this 를 쥐고 */
    private void showLink() {
        ScreenFit fit = new ScreenFit(linkW, linkH, w, h);
        port.fit(fit);
        link.show(surface, fit, hz.wantedHz);
        link.refresh(hz.guestHz);
    }

    /** 렌더러나 가상 머신이 없어졌다 */
    private void ended() {
        close();
        synchronized (this) {
            boolean lost = up;
            up = false;
            notBefore = port.now() + AGAIN_MS;
            if (!wanted || surface == null) return;   // 볼 화면이 없다: 실패로 세지 않고 다음 창을 기다린다
            // 가상 머신을 일부러 껐으면(STOPPING·OFF) 다시 켜지 않는다. 죽은 것은 한 번 다시 켠다
            boolean off = machine == VmClient.State.STOPPING || machine == VmClient.State.OFF;
            if (!off && restarts.ended(port.now())) {
                mayStart |= machine == VmClient.State.DIED;
                if (lost) port.state(DesktopCodes.DESKTOP_STARTING);
                return;
            }
        }
        giveUp();
    }

    private synchronized void giveUp() {
        gaveUp = true;
        up = false;
        port.state(DesktopCodes.DESKTOP_GAVE_UP);
    }

    private void stopSession() {
        boolean down;
        synchronized (this) { down = sessionDown || machine != VmClient.State.UP; }
        if (!down) session(false);
        close();
        synchronized (this) {
            sessionDown = true;
            stopSession = false;
        }
    }

    private void session(boolean on) {
        try {
            port.session(on);
        } catch (IOException e) {
            Log.w(DesktopCodes.TAG, "게스트의 데스크탑 세션을 " + (on ? "띄우지" : "내리지") + " 못함", e);
        }
    }

    private void close() {
        Link<S> l;
        synchronized (this) {
            l = link;
            link = null;
        }
        if (l != null) l.close();
    }
}
