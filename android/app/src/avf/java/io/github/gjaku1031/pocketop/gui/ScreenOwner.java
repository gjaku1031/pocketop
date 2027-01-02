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
 * <li>크기나 주사율이 다른 모니터로 바뀌면 이음은 둔 채 데스크탑을 거기에 맞춘다({@link Link#resize}): 다시 이으면 게스트의 GPU 를 쓰던 프로그램이
 *     모두 죽는다. 창이 {@link #SETTLE_MS} 동안 그대로일 때 하므로 잇달아 바뀌면 마지막 것에만 맞춘다. 그때까지와 맞추지 못했을 때는 있던 그림을 맞춰
 *     늘린다({@link ScreenFit}). 같은 모니터로 돌아오면 아무것도 바뀌지 않는다.</li>
 * <li>주사율은 게스트에는 모니터가 낼 수 있는 가장 높은 것을 알리고, 박자는 지금 도는 것을 바로 따른다.</li>
 * <li>렌더러만 멈추면 우분투는 두고 다시 잇는다. 잇달아 멈추면 그만둔다 ({@link LinkEnds}). 새 창은 새 기회다.</li>
 * <li>렌더러를 끝내지 못하면 이 프로세스를 끝낸다: 메인이 새로 띄우고, 가상 머신은 {@code :vm} 에서 그대로 돈다. 새 프로세스는 이것도 렌더러가
 *     한 번 끝난 것으로 센다.</li>
 * <li>돌던 가상 머신이 스스로 죽으면 한 번 다시 켠다. 렌더러가 먼저 알든 나중에 알든, 그 사이 이 프로세스가 새로 떴든 같다. 일부러 끈 것은 켜지 않는다.</li>
 * <li>그만둘 때는 까닭을 가려 알린다: 우분투가 꺼짐, 켜거나 잇지 못함, 되풀이해 죽음. 우분투 안에서 끄면 끄는 중을 거치지 않고 이음부터 끊기므로,
 *     이음이 끝나면 가상 머신의 말을 잠깐({@link #settleMs}) 기다린 뒤에 정한다.</li>
 * <li>세션은 이음이 있고 디스크의 우분투가 답할 때 켠다 ({@link #ubuntu}). 가상 머신이 켜진 것만으로는 모자라다: 까는 동안에는 initrd 가 답하고
 *     거기에는 켤 것이 없다. 켜지 못하면 켜질 때까지 다시 하고, 오래면 모니터가 말한다.</li>
 * <li>게스트에 걸리지 않으면 걸릴 때까지 다시 하고, 걸렸는데 렌더러가 거절하면({@link Refused}) 몇 번 만에 그만둔다.</li>
 * </ul>
 */
final class ScreenOwner<S> implements Runnable {
    /** 게스트에 걸렸는데 렌더러가 돌지 못한다: 통로의 판이 다르거나 폰의 드라이버가 모자라다. 기다려도 같다 */
    static final class Refused extends IOException {
        Refused(String why) { super(why); }
    }

    /** 렌더러 하나와 그것이 그리는 창 */
    interface Link<S> {
        /**
         * 게스트와 인사하고 돌기 시작한다. 몇 초까지 막힌다
         *
         * @throws Refused     기다려도 되지 않는다
         * @throws IOException 게스트가 아직 듣지 않는다
         */
        void start() throws IOException;

        /** 창에 올린다. 돌아온 뒤에는 앞의 창에 올리지 않는다 */
        void show(S surface, ScreenFit fit, float wantedHz);

        /** 창에서 손을 뗀다 */
        void hide();

        /** 모니터가 지금 도는 주사율 */
        void refresh(float hz);

        /**
         * 데스크탑의 크기와 주사율을 바꾼다. 프로그램들은 그대로 돈다. 수십 ms 막힌다. 이 뒤에 {@link #show} 를 불러야 보인다
         *
         * @throws IOException 못 바꿨다: 앞의 크기 그대로다
         */
        void resize(int w, int h, float hz) throws IOException;

        /**
         * 렌더러를 끝낸다. 돌아온 뒤에는 {@link ScreenOwner#painted}·{@link ScreenOwner#stopped} 를 부르지 않는다
         *
         * @return false 면 렌더러가 멈추지 않아 아무것도 놓지 못했다: 이 프로세스에서는 다시 이을 수 없다
         */
        boolean close();
    }

    /** 주인 스레드에서 부른다 ({@link #state}·{@link #fit} 만 다른 스레드에서도, 자물쇠를 쥔 채로) */
    interface Port<S> {
        void startMachine();

        /** 이 프로세스를 끝낸다. 메인이 새로 띄운다 */
        void die();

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

        /**
         * 데스크탑이 이 모니터에 맞춰져 있다. 이을 때마다, 모니터가 바뀔 때마다 한 번
         *
         * @param w   너비 (px)
         * @param h   높이
         * @param dpi 1인치에 든 픽셀. 모르면 0
         */
        void monitor(int w, int h, int dpi);

        /** 흐른 시각 (ms) */
        long now();
    }

    /** 이음이 안 됐거나 끊긴 뒤 다시 잇기까지, 세션을 켜지 못한 뒤 다시 켜기까지 (ms) */
    static final long AGAIN_MS = 1_000;
    /** 잇따라 이만큼 거절당하면 그만둔다. 한 번이 아닌 것은 인사하는 사이 게스트가 끊긴 것도 거절로 보여서다 */
    static final int REFUSALS = 3;

    /** 모니터가 바뀐 뒤 데스크탑을 맞추기까지 (ms): 꽂는 동안 안드로이드가 크기를 한두 번 바꾼다 */
    static final long SETTLE_MS = 500;

    private enum Step { START, OPEN, CLOSE, FIT, START_SESSION, STOP_SESSION, QUIT }

    private final Port<S> port;
    /** 이음이 끝난 뒤 가상 머신도 꺼졌다는 말을 기다리는 한도 (ms). 어차피 {@link #AGAIN_MS} 뒤에 다시 잇는다 */
    private final long settleMs;

    // 아래는 모두 this 를 쥐고
    private final LinkEnds ends;
    private S surface;
    private int w, h, dpi;
    private OutputRefresh hz;
    /** 아직 모르면 null */
    private VmClient.State machine;
    private boolean wanted = true, quitting;
    /** 꺼져 있는 가상 머신을 켜도 된다: 새 창이 왔거나, 사용자가 켰거나, 돌다가 스스로 죽었다. 켜 보거나 켜지면 지운다 */
    private boolean mayStart;
    /** 데스크탑을 껐다: 세션을 내리고 이음을 끝내야 한다 */
    private boolean stopSession;
    /** 이 이음의 세션을 이미 내렸다: 끄기 뒤에 오는 끝내기가 또 내리지 않는다 */
    private boolean sessionDown;
    private VmClient.Ubuntu ubuntu = VmClient.Ubuntu.ABSENT;
    /**
     * 세션을 켜라고 해야 한다. 켜라는 말이 됐다고 세션이 켜진 것은 아니다: 데스크탑이 아직 깔리지 않은 우분투도 됐다고 답한다.
     * 그래서 켜질 수 있게 될 때마다 다시 말한다. 떠 있거나 뜨는 중인 세션에는 아무 일도 없다
     */
    private boolean sessionDue;
    /** 이보다 먼저 세션을 켜 보지 않는다 */
    private long sessionNotBefore;
    /** 마지막으로 세션을 켜지 못한 까닭. 켜지면 null */
    private IOException sessionTrouble;
    private boolean gaveUp, up;
    /** 꺼져 있는 가상 머신을 켜지 않기로 했을 때 메인에 알릴 것 ({@code DesktopCodes.DESKTOP_*}) */
    private int offAs = DesktopCodes.DESKTOP_UBUNTU_OFF;
    private Link<S> link;
    /** 이음의 크기와 게스트에 알린 주사율 */
    private int linkW, linkH;
    private float linkHz;
    /** 마지막으로 {@link Port#monitor} 에 알린 dpi. 이 이음에서 아직 안 알렸으면 -1 */
    private int toldDpi;
    /** 이보다 먼저 데스크탑을 창에 맞추지 않는다 */
    private long fitNotBefore;
    /** 지금 창에 맞춰 봤는데 안 됐다 */
    private boolean fitFailed;
    /** link 의 렌더러가 스스로 멈췄다 */
    private boolean linkDead;
    /** 이보다 먼저 잇지 않는다 ({@link Port#now}) */
    private long notBefore;
    /** 잇따라 잇지 못한 수와, 그 가운데 끝에서부터 잇따라 거절당한 수 */
    private int misses, refusals;
    /** 마지막으로 잇지 못한 까닭 (로그와 dumpsys 만 본다). 이어지면 null */
    private IOException trouble;

    ScreenOwner(Port<S> port, LinkEnds ends, long settleMs) {
        this.port = port;
        this.ends = ends;
        this.settleMs = settleMs;
    }

    // ================= 밖에서 =================
    /** 모니터의 창을 받았다. 이미 이어져 있으면 돌아왔을 때 올라가 있다 */
    synchronized void surface(S s, int w, int h, OutputRefresh hz, int dpi) {
        surface = s;
        this.w = w;
        this.h = h;
        this.hz = hz;
        this.dpi = dpi;
        unsettled();
        if (ends.takeDied()) {   // 죽은 프로세스를 이어받아 메인이 다시 준 창이다: 새로 꽂은 것이 아니니 세던 것을 잇는다
            mayStart = machine != VmClient.State.UP && !ends.machinesTooMany();
            if (ends.linksTooMany()) giveUp(DesktopCodes.DESKTOP_GAVE_UP);
            notifyAll();
        } else {
            again();
        }
        if (link != null) showLink();
    }

    /** 창이 곧 없어진다. 돌아왔을 때 손을 떼었다 */
    synchronized void clear() {
        surface = null;
        if (link != null) link.hide();
        ends.shown(false);
    }

    synchronized void refresh(float activeHz) {
        if (hz == null) return;
        hz = new OutputRefresh(hz.wantedHz, activeHz);
        if (link != null) link.refresh(hz.guestHz);
        if (resized()) unsettled();
    }

    /** 창의 크기나 주사율이 바뀌었을 수 있다: 이대로 잠깐 있으면 맞춘다. this 를 쥐고 */
    private void unsettled() {
        fitNotBefore = port.now() + SETTLE_MS;
        fitFailed = false;
        notifyAll();
    }

    /** 게스트에 알릴 주사율. this 를 쥐고 */
    private float most() { return Math.max(hz.wantedHz, hz.guestHz); }

    /** 데스크탑의 크기나 주사율이 창과 다르다. 59.94 와 60 은 같은 것으로 본다: 박자는 어차피 도는 것을 따른다. this 를 쥐고 */
    private boolean resized() { return w != linkW || h != linkH || Math.abs(most() - linkHz) >= 1; }

    synchronized void machine(VmClient.State now) {
        VmClient.State before = machine;
        machine = now;
        if (now != before) changed(before);   // 같은 상태가 다시 오기도 한다: 바뀐 것이 아니면 정해 둔 것을 건드리지 않는다
        notifyAll();
    }

    /** 가상 머신의 상태가 바뀌었다. this 를 쥐고 */
    private void changed(VmClient.State before) {
        switch (machine) {
            case STARTING:
                // 밖에서 켰거나(명령, 터미널) 우분투가 다시 시작했다. 이을 때까지 두면 모니터가 그동안 꺼졌다고 한다
                if (gaveUp && wanted && surface != null) port.state(DesktopCodes.DESKTOP_STARTING);
                gaveUp = false;
                if (before == VmClient.State.OFF || before == VmClient.State.UP) ends.forgetLinks();   // 일부러 껐다 켠 게스트에서는 처음부터다
                break;
            case UP:
                if (before != null) gaveUp = false;   // 처음 듣는 것이면 이 프로세스보다 먼저 켜져 있던 것이다: 새 기회가 아니다
                mayStart = false;
                misses = refusals = 0;
                break;
            case STOPPING:
                mayStart = false;
                offAs = DesktopCodes.DESKTOP_UBUNTU_OFF;
                break;
            case OFF:
                // 켜는 중에 꺼진 것은 켜지 못한 것이다. 돌다가 꺼졌으면 누가 끈 것이고, 렌더러를 그만둔 뒤였어도 이제는 꺼져서 안 보인다
                offAs = before == VmClient.State.STARTING ? DesktopCodes.DESKTOP_FAILED : DesktopCodes.DESKTOP_UBUNTU_OFF;
                if (before != null) gaveUp = false;
                break;
            case DIED:
                // 끄는 중을 거친 것은 일부러 끈 것이다. 이음은 이것보다 먼저 끊기기도 해서 여기서 정한다
                if (before == VmClient.State.UP && ends.machineDied(port.now())) {
                    mayStart = true;
                    gaveUp = false;   // 이음이 먼저 끊겨 렌더러를 그만둔 뒤일 수 있다
                }
                // 이음이 끊긴 것은 렌더러 탓이 아니었고, 새로 켠 게스트에서는 처음부터다. 처음 듣는 것이면 앞 프로세스의 일이라 모른다
                if (before != null) ends.forgetLinks();
                offAs = before == VmClient.State.STOPPING ? DesktopCodes.DESKTOP_UBUNTU_OFF
                        : ends.machinesTooMany() ? DesktopCodes.DESKTOP_GAVE_UP : DesktopCodes.DESKTOP_FAILED;
                break;
        }
    }

    /** 안의 우분투가 어디까지 됐는지. 나아갈 때마다 세션이 켜질 수 있게 됐을 수 있다 */
    synchronized void ubuntu(VmClient.Ubuntu now) {
        if (now.compareTo(ubuntu) > 0) startSession();
        ubuntu = now;
        notifyAll();
    }

    /** 세션을 켜라고 해 둔다. this 를 쥐고 */
    private void startSession() {
        sessionDue = true;
        sessionNotBefore = port.now();
        sessionTrouble = null;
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
            ends.reset();
            gaveUp = false;
            misses = refusals = 0;
            startSession();   // 이음은 멀쩡한데 세션이 뜨지 못한 것일 수 있다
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
                + (link == null ? "없음" : linkW + "x" + linkH + (linkDead ? " (멈춤)" : "")) + (up ? ", 뜸" : "") + (gaveUp ? ", 그만둠" : "") + (wanted ? "" : ", 끔")
                + ", 우분투 " + ubuntu
                + (trouble == null ? "" : ", 잇지 못함: " + trouble)
                + (link != null && fitFailed ? ", 모니터에 맞추지 못함" : "")
                + (sessionTrouble == null ? "" : ", 세션을 켜지 못함: " + sessionTrouble);
    }

    // ================= 주인 스레드 =================
    @Override public void run() {
        try {
            for (Step s; ; ) {
                s = next();
                if (!repeated(s)) Log.i(DesktopCodes.TAG, "화면: " + s + " — " + describe());
                switch (s) {
                    case START: start(); break;
                    case OPEN: open(); break;
                    case CLOSE: ended(); break;
                    case FIT: fit(); break;
                    case START_SESSION: openSession(); break;
                    case STOP_SESSION: stopSession(); break;
                    case QUIT:
                        stopSession();
                        return;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 잇따라 안 되는 일을 또 해 보는 것이다: 1초마다 같은 말을 되풀이하지 않는다 */
    private synchronized boolean repeated(Step s) { return s == Step.OPEN && misses > 0 || s == Step.START_SESSION && sessionTrouble != null; }

    /** 할 일이 생길 때까지 기다린다 */
    private synchronized Step next() throws InterruptedException {
        while (true) {
            if (quitting) return Step.QUIT;
            if (stopSession) return Step.STOP_SESSION;
            // 꺼지는 우분투에서는 다 꺼질 때까지 프로그램들이 화면을 쓴다: 먼저 끊으면 저장하던 것이 죽는다
            if (link != null && (linkDead || machine != VmClient.State.UP && machine != VmClient.State.STOPPING)) return Step.CLOSE;
            long wait = 0;
            if (link != null && sessionDue && surface != null && ubuntu != VmClient.Ubuntu.ABSENT) {
                wait = sessionNotBefore - port.now();
                if (wait <= 0) return Step.START_SESSION;
            }
            if (link != null && surface != null && machine == VmClient.State.UP && !fitFailed && (resized() || dpi != toldDpi)) {
                long left = fitNotBefore - port.now();
                if (left <= 0) return Step.FIT;
                wait = wait == 0 ? left : Math.min(wait, left);
            }
            if (link == null && wanted && surface != null && !gaveUp && machine != null) {
                switch (machine) {
                    case OFF: case DIED:
                        if (mayStart) return Step.START;
                        giveUp(offAs);
                        break;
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
            hz = most();
            up = false;
            // 다시 해 볼 때마다 알리면 메인이 재는 시간(MonitorNotice 90초)이 처음으로 돌아가 오래 걸린다는 안내가 나오지 않는다
            if (misses == 0) port.state(DesktopCodes.DESKTOP_STARTING);
            if (surface != null) ends.shown(true);   // 만들다가 드라이버가 프로세스를 죽이는 것도 센다
        }
        Link<S> l;
        try {
            l = port.open(w, h, hz);
        } catch (IOException e) {
            Log.e(DesktopCodes.TAG, "화면을 만들지 못함", e);
            synchronized (this) {
                trouble = e;
                ends.shown(false);
                giveUp(DesktopCodes.DESKTOP_FAILED);
            }
            return;
        }
        synchronized (this) {
            link = l;
            linkW = w;
            linkH = h;
            linkHz = hz;
            toldDpi = -1;
            fitFailed = false;
            linkDead = sessionDown = false;
            if (surface != null) showLink();
        }
        try {
            l.start();
        } catch (IOException e) {
            missed(e);
            return;
        }
        synchronized (this) {
            misses = refusals = 0;
            trouble = null;
            startSession();
        }
    }

    /** 데스크탑을 지금 모니터에 맞춘다. 창이 없어지는 것({@link #clear})을 막지 않게 네이티브는 this 를 놓고 부르고, 편 것은 다시 쥐고 편다 */
    private void fit() {
        Link<S> l;
        int w, h, dpi;
        float hz;
        boolean resized;
        synchronized (this) {
            if (surface == null) return;
            l = link;
            w = this.w;
            h = this.h;
            dpi = this.dpi;
            hz = most();
            resized = resized();
        }
        if (resized) {
            try {
                l.resize(w, h, hz);
            } catch (IOException e) {
                Log.w(DesktopCodes.TAG, "데스크탑을 모니터의 크기로 바꾸지 못함: 그림을 맞춰 늘린다", e);
                synchronized (this) {
                    // 그 사이 또 바뀌었으면 그것에는 해 본다
                    fitFailed = this.w == w && this.h == h && most() == hz;
                }
                return;
            }
        }
        synchronized (this) {
            linkW = w;
            linkH = h;
            linkHz = hz;
            toldDpi = dpi;
            if (resized && surface != null) showLink();
            else if (resized) l.hide();
        }
        port.monitor(w, h, dpi);
    }

    private void openSession() {
        synchronized (this) { sessionDue = false; }   // 부르기 전에: 부르는 사이 우분투가 나아갔으면 또 켜 본다
        IOException why = null;
        try {
            port.session(true);
        } catch (IOException e) {
            why = e;
        }
        synchronized (this) {
            if (why != null) {
                if (sessionTrouble == null) Log.w(DesktopCodes.TAG, "게스트의 데스크탑 세션을 켜지 못함: 다시 해 봄", why);
                sessionDue = true;
                sessionNotBefore = port.now() + AGAIN_MS;
            }
            sessionTrouble = why;
        }
    }

    /** 잇지 못했다. 게스트가 덜 떴으면 될 때까지 다시 하고, 너무 오래면 모니터 안내가 말한다 (MonitorNotice 90초) */
    private void missed(IOException e) {
        synchronized (this) {
            if (misses++ == 0) Log.w(DesktopCodes.TAG, "렌더러를 게스트에 잇지 못함: 다시 해 봄", e);
            refusals = e instanceof Refused ? refusals + 1 : 0;
            trouble = e;
        }
        close(AGAIN_MS);
        synchronized (this) {
            if (refusals >= REFUSALS) giveUp(DesktopCodes.DESKTOP_FAILED);   // 끝내는 사이 새 창이 왔으면 처음부터 다시 센다
        }
    }

    /** 이음을 창에 맞춘다. this 를 쥐고 */
    private void showLink() {
        ScreenFit fit = new ScreenFit(linkW, linkH, w, h);
        port.fit(fit);
        ends.shown(true);
        link.show(surface, fit, hz.wantedHz);
        link.refresh(hz.guestHz);
    }

    /** 렌더러나 가상 머신이 없어졌다 */
    private void ended() throws InterruptedException {
        long by = port.now() + settleMs;
        close(AGAIN_MS);
        synchronized (this) {
            boolean lost = up;
            up = false;
            for (long left; machine == VmClient.State.UP && wanted && surface != null && !quitting && (left = by - port.now()) > 0; ) wait(left);
            if (!wanted || surface == null) return;   // 볼 화면이 없다: 실패로 세지 않고 다음 창을 기다린다
            // 가상 머신을 일부러 껐으면(STOPPING·OFF) 바로 그만둔다. 죽은 것을 다시 켤지는 changed 가 정한다: 렌더러가 끝난 것으로 세지 않는다
            boolean off = machine == VmClient.State.STOPPING || machine == VmClient.State.OFF;
            if (!off && (machine != VmClient.State.UP || ends.linkEnded(port.now()))) {
                if (lost) port.state(DesktopCodes.DESKTOP_STARTING);
                return;
            }
            giveUp(off ? DesktopCodes.DESKTOP_UBUNTU_OFF : DesktopCodes.DESKTOP_GAVE_UP);
        }
    }

    /**
     * 새 기회({@link #again})까지 쉰다. 정한 그 자리에서 this 를 쥔 채 부른다: 놓았다 부르면 그 사이 온 새 창을 덮는다
     *
     * @param how 메인에 알릴 까닭 ({@code DesktopCodes.DESKTOP_*})
     */
    private void giveUp(int how) {
        gaveUp = true;
        up = false;
        Log.w(DesktopCodes.TAG, "화면: 그만둠 — " + describe());
        port.state(how);
    }

    private void stopSession() throws InterruptedException {
        boolean down;
        synchronized (this) { down = sessionDown || machine != VmClient.State.UP || ubuntu == VmClient.Ubuntu.ABSENT; }
        if (!down) {
            try {
                port.session(false);
            } catch (IOException e) {
                Log.w(DesktopCodes.TAG, "게스트의 데스크탑 세션을 내리지 못함", e);
            }
        }
        synchronized (this) {
            // 앱의 종료는 우분투도 함께 끈다. 그때 세션을 내리는 것은 우분투고, 이음은 그 뒤에 끝낸다
            while (link != null && !linkDead && machine == VmClient.State.STOPPING) wait();
            ends.shown(false);
        }   // 끄다가 못 멈춘 것은 세지 않는다: 다시 열 때 그만두지 않게
        close(0);
        synchronized (this) {
            sessionDown = true;
            stopSession = false;
        }
    }

    /**
     * 이음을 끝낸다. 렌더러가 끝나기를 기다리는 사이 창이 없어질 수 있어 ({@link #clear}) 손부터 뗀다
     *
     * @param rest 다시 잇기까지 둘 틈 (ms)
     */
    private void close(long rest) {
        Link<S> l;
        synchronized (this) {
            notBefore = port.now() + rest;
            l = link;
            if (l != null) l.hide();
            link = null;
        }
        if (l == null) return;
        if (!l.close()) {
            Log.w(DesktopCodes.TAG, "렌더러가 멈추지 않음: 프로세스를 끝내고 새로 뜬다");
            synchronized (this) {
                up = false;
                // 드라이버가 커널에서 막혔으면 프로세스가 남아 메인이 끊긴 줄 모른다: 시계라도 가야 오래 걸린다는 안내가 나온다
                if (wanted && surface != null) port.state(DesktopCodes.DESKTOP_STARTING);
            }
            port.die();
            return;
        }
        synchronized (this) { ends.shown(false); }
    }
}
