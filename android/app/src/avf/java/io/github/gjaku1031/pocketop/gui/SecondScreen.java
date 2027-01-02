package io.github.gjaku1031.pocketop.gui;

import android.util.Log;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.IOException;

/**
 * 폰의 화면을 게스트의 둘째 모니터로 꽂고 뺀다. 밖에서는 바라는 것과 일어난 일만 알리고(켬, 크기, 폰의 Surface, 데스크탑이 뜸), 꽂고 빼는 일은
 * 스레드 하나가 차례로 한다. 켜지 않은 동안 게스트에는 모니터가 하나뿐이고 여기에도 아무것도 없다. {@code S} 는 진짜로는 Surface.
 * <ul>
 * <li>켜져 있고, 크기를 알고, 데스크탑이 떠 있으면 꽂는다. 크기가 바뀌면(폰을 돌림) 새 크기로 바꿔 꽂는다.</li>
 * <li>Surface 만 없어진 것(폰의 화면이 꺼짐, 앱이 뒤로 감)은 뽑은 것이 아니다: 그 위의 창이 모니터로 몰려가지 않게 꽂아 둔 채 그리지만 않는다.</li>
 * <li>데스크탑이 다시 뜨면 새 이음에 다시 꽂는다. 꽂지 못하면 그렇게 알리고, 새로 켜거나 크기가 바뀌면 다시 한다.</li>
 * </ul>
 */
final class SecondScreen<S> implements AutoCloseable {
    /** 둘째를 꽂을 렌더러. 이미 닫힌 것에 부르면 아무 일도 없다 */
    interface Link<S> {
        /**
         * 이 크기로 꽂는다. 이미 꽂혀 있으면 바꾼다. 수십 ms 막힌다
         *
         * @param w 너비 (px). 0 이면 뺀다
         * @param h 높이
         * @throws IOException 꽂지 못했다: 빠진 채다
         */
        void second(int w, int h) throws IOException;

        /** 꽂힌 것을 이 창에 가득 편다. null 이면 손을 뗀다 */
        void showSecond(S surface, int w, int h);
    }

    /** 이쪽에서 알리는 것 */
    interface Port {
        /** 메인에 알릴 상태 ({@code DesktopCodes.PHONE_*}). 자물쇠를 쥐고 부르니 막히지 않아야 한다 */
        void state(int state);

        /** 곧 이 크기로 꽂는다. 0 이면 뺀다. 일하는 스레드에서 */
        void plugged(int w, int h);
    }

    private final Port port;
    /** 네이티브를 만지는 동안 쥔다: Surface 를 거두는 쪽은 이것을 기다려야 손을 뗀 것이다. this 보다 먼저 잡는다 */
    private final Object work = new Object();

    // 아래는 모두 this 를 쥐고
    private boolean on, closed;
    private int w, h;
    private S surface;
    private int surfaceW, surfaceH;
    /** 새 Surface 를 아직 펴지 않았다 */
    private boolean moved;
    /** 떠 있는 데스크탑의 렌더러. 없으면 null */
    private Link<S> link;
    /** 마지막으로 꽂은 곳과 크기. 빠져 있으면 null 과 0 */
    private Link<S> at;
    private int atW, atH;
    /** 지금 바라는 것을 꽂아 봤는데 안 됐다 */
    private boolean failed;
    private int state = DesktopCodes.PHONE_WAITING;

    /** @param port 알릴 곳 */
    SecondScreen(Port port) {
        this.port = port;
        Thread t = new Thread(this::run, "pocketop-second");
        t.setDaemon(true);
        t.start();
    }

    /** 켜거나 끈다 */
    synchronized void on(boolean on) {
        this.on = on;
        again();
    }

    /** 바라는 크기 (px) */
    synchronized void size(int w, int h) {
        if (w == this.w && h == this.h) return;
        this.w = w;
        this.h = h;
        again();
    }

    /** 데스크탑이 이 렌더러로 떴다. null 이면 내려갔다 */
    synchronized void desktop(Link<S> link) {
        if (link == this.link) return;
        this.link = link;
        again();
    }

    /**
     * 폰의 Surface. null 이면 거둔다: 돌아왔을 때 손을 떼었다. 새 Surface 는 일하는 스레드가 펴므로 기다리지 않는다: 부르는 것은 메인의 UI
     * 스레드이고, 꽂는 동안(수십 ms) 막히면 모니터의 마우스까지 멈칫한다.
     */
    void surface(S s, int w, int h) {
        synchronized (this) {
            surface = s;
            surfaceW = w;
            surfaceH = h;
            moved = s != null;   // 거두는 것은 아래에서 바로
            notifyAll();
        }
        if (s == null) synchronized (work) { show(); }
    }

    /** 이 렌더러에서 둘째의 첫 장이 나왔다 */
    synchronized void painted(Link<S> from) {
        if (from == at) tell(DesktopCodes.PHONE_SHOWN);
    }

    /** 지금의 상태를 다시 알린다 (메인이 새로 붙었다) */
    synchronized void tell() { port.state(state); }

    @Override public synchronized void close() {
        closed = true;
        notifyAll();
    }

    /** 지금을 한 줄로 */
    @NotShown("dumpsys 의 답")
    synchronized String describe() {
        return "둘째 화면 " + (!on ? "꺼짐" : w + "x" + h + (failed ? ", 꽂지 못함" : at == null ? ", 기다림" : state == DesktopCodes.PHONE_SHOWN ? ", 보임" : ", 꽂음")
                + (surface == null ? ", 폰의 창 없음" : ""));
    }

    private void again() {
        failed = false;
        notifyAll();
    }

    private void tell(int now) {
        if (now == state) return;
        state = now;
        port.state(now);
    }

    /** work 를 쥐고 */
    private void show() {
        Link<S> to;
        S s;
        int sw, sh;
        synchronized (this) {
            to = at;
            s = surface;
            sw = surfaceW;
            sh = surfaceH;
            moved = false;
        }
        if (to != null) to.showSecond(s, sw, sh);
    }

    private synchronized boolean wanted() { return on && link != null && w > 0 && h > 0 && !failed; }

    private void run() {
        while (awaitChange()) {
            synchronized (work) {
                if (settled()) show();
                else settle();
            }
        }
    }

    /** 바라는 대로 꽂혀 있거나 빠져 있다 */
    private synchronized boolean settled() { return wanted() ? at == link && atW == w && atH == h : at == null; }

    /** 할 일이 생길 때까지 기다린다 */
    private synchronized boolean awaitChange() {
        try {
            while (!closed && settled() && !moved) wait();
        } catch (InterruptedException e) {
            return false;
        }
        return !closed;
    }

    /** work 를 쥐고 */
    private void settle() {
        Link<S> from, to;
        int w, h;
        synchronized (this) {
            from = at;
            to = wanted() ? link : null;
            w = to == null ? 0 : this.w;
            h = to == null ? 0 : this.h;
            at = to;   // 첫 장은 꽂는 중에도 온다
            atW = w;
            atH = h;
            // 크기만 바뀌면 보이는 채로 둔다: 곧 새 그림이 온다
            if (to == null || to != from) tell(DesktopCodes.PHONE_WAITING);
        }
        port.plugged(w, h);
        try {
            if (from != null && from != to) from.second(0, 0);
            if (to == null) return;
            to.second(w, h);
            Log.i(DesktopCodes.TAG, "둘째 화면 " + w + "x" + h);
        } catch (IOException e) {
            Log.w(DesktopCodes.TAG, "둘째 화면 " + w + "x" + h + " 를 꽂지 못함", e);
            synchronized (this) {
                at = null;
                failed = this.w == w && this.h == h && link == to;
                if (failed) tell(DesktopCodes.PHONE_FAILED);
            }
            port.plugged(0, 0);
            return;
        }
        show();
    }
}
