package io.github.gjaku1031.pocketop.panel;

import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 일꾼 상주가 패널을 끄고 켜는 자리. 끄기는 지킴이 프로세스를 띄워 맡기고, 그 뒤로 지킴이의 줄을 듣는다. 지킴이가 켰다는 말 없이 끝나면
 * (죽었거나 멈춤) 여기서 켠다. 상주가 죽으면 지킴이가 켠다: 둘이 서로를 받친다.
 * 폰에 닿는 일은 {@link Port} 뒤에 있다.
 */
@NotShown("상주가 앱에 넘기는 줄")
public final class PanelDesk {
    /** 지킴이가 뜨고, 끄고, 확인할 때까지 */
    static final long OFF_WAIT_MS = 11_000;
    /** 지킴이가 켜고 확인할 때까지. 전원 버튼 길이 가장 길다 */
    static final long ON_WAIT_MS = 8_000;
    /** 켰다고 말한 지킴이가 끝날 때까지 */
    private static final long LEAVE_MS = 2_000;
    /** 대신 켜기가 안 됐을 때 다시 하기까지 (처음, 끝) */
    private static final long AGAIN_MS = 500, AGAIN_MAX_MS = 30_000;

    /** 떠 있는 지킴이 */
    interface Guard {
        /** @return 다음 줄. 지킴이가 끝났으면 null */
        String next();

        /** 켜 달라고 한다 */
        void ask();

        /** 억지로 끝낸다 */
        void kill();
    }

    /** 상주가 폰에 닿는 길 */
    interface Port {
        /** @return 새 지킴이, 띄우지 못하면 null */
        Guard start();

        /** @return 패널을 켜고 켜진 것을 확인했다 (안드로이드가 잠들어 있어도 참) */
        boolean light();

        /** @return 상태 파일의 글, 없으면 null */
        String recorded();

        /**
         * 상태 파일에 적는다.
         *
         * @param why 켠 까닭
         */
        void recordOn(String why);

        /** @return 앞 상주가 띄운 지킴이가 아직 돈다 */
        boolean guardRuns();

        /**
         * 뒷 스레드에서 한다.
         *
         * @param job 일
         */
        void later(Runnable job);

        /**
         * 쉰다.
         *
         * @param ms 쉴 시간
         */
        void sleep(long ms);
    }

    /**
     * 부탁의 답.
     *
     * @param ok   한 대로 됐다
     * @param text 상태 줄 ({@link PanelState#line}) 이나 까닭
     */
    public record Answer(boolean ok, String text) { }

    private final Port port;
    /** 마지막에 띄운 지킴이. 끝났으면 null */
    private Guard guard;
    private PanelState last;

    PanelDesk(Port port) { this.port = port; }

    /**
     * 패널을 끈다. 끝나거나 시한까지 기다린다.
     *
     * @return 꺼졌으면 ok
     */
    public Answer off() {
        Guard g;
        synchronized (this) {
            // 막 켜고 끝나는 지킴이는 끝날 때까지 잠깐 기다린다
            long end = System.nanoTime() + LEAVE_MS * 1_000_000;
            while (guard != null && last != null && !last.dark() && pause(end)) { /* 기다림 */ }
            if (guard != null) return last != null && last.what() == PanelState.What.OFF ? new Answer(true, last.line()) : new Answer(false, "busy");
            g = guard = port.start();
            last = null;
        }
        if (g == null) return new Answer(false, "no-guard");
        port.later(() -> follow(g));
        PanelState s = await(OFF_WAIT_MS, g, true);
        if (s != null && s.what() == PanelState.What.OFF) return new Answer(true, s.line());
        if (s == null || s.what() == PanelState.What.TURNING) g.ask();   // 늦게라도 꺼지지 않게
        return new Answer(false, s == null ? "timeout" : s.line());
    }

    /**
     * 패널을 켠다. 지킴이가 있으면 지킴이가, 없으면 바로 켠다.
     *
     * @return 켜졌으면 ok
     */
    public Answer on() {
        Guard g;
        synchronized (this) { g = guard; }
        if (g == null) {
            boolean lit = port.light();
            if (lit) port.recordOn("asked");
            return new Answer(lit, lit ? "lit" : "dark");
        }
        g.ask();
        PanelState s = await(ON_WAIT_MS, g, false);
        if (s != null && !s.dark()) return new Answer(true, s.line());
        // 답이 없는 지킴이는 끝낸다: 듣던 스레드가 끝난 것을 보고 대신 켠다
        g.kill();
        return new Answer(false, "timeout");
    }

    /** 상주가 뜰 때: 앞 상주와 지킴이가 함께 죽어 꺼진 채 남은 패널을 켠다. 앞 지킴이가 살아 있으면 그것이 켜므로 끝날 때까지 본다 */
    public void recover() {
        if (!darkOnFile()) return;
        port.later(() -> {
            while (port.guardRuns()) port.sleep(1_000);
            synchronized (this) { if (guard != null) return; }   // 그새 새로 끈 것이다
            if (darkOnFile()) relight("recovered");
        });
    }

    private boolean darkOnFile() {
        PanelState s = PanelState.parse(port.recorded());
        return s != null && s.dark();
    }

    private void follow(Guard g) {
        for (String l; (l = g.next()) != null; ) {
            PanelState s = PanelState.parse(l);
            if (s == null) continue;
            synchronized (this) {
                last = s;
                notifyAll();
            }
        }
        PanelState s;
        synchronized (this) { s = last; }
        if (s == null || s.dark()) relight("guard-died");
        synchronized (this) {
            if (guard == g) guard = null;
            notifyAll();
        }
    }

    private void relight(String why) {
        for (long wait = AGAIN_MS; !port.light(); wait = Math.min(2 * wait, AGAIN_MAX_MS)) port.sleep(wait);
        port.recordOn(why);
        synchronized (this) { last = new PanelState(PanelState.What.ON, why, 0); }
    }

    /** 끄기는 켜는 중이 아닌 첫 줄을, 켜기는 어둡지 않은 줄을 기다린다. 지킴이가 끝나면 그때의 마지막 줄 */
    private synchronized PanelState await(long ms, Guard g, boolean anything) {
        long end = System.nanoTime() + ms * 1_000_000;
        while (guard == g && (last == null || (last.dark() && !(anything && last.what() == PanelState.What.OFF)))) {
            if (!pause(end)) break;
        }
        return last;
    }

    /** 바뀜을 기다린다. 시한이 지났으면 거짓 */
    private synchronized boolean pause(long end) {
        long left = (end - System.nanoTime()) / 1_000_000;
        if (left <= 0) return false;
        try {
            wait(left);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
