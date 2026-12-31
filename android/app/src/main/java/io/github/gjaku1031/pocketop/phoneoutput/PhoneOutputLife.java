package io.github.gjaku1031.pocketop.phoneoutput;

/**
 * 폰 출력이 켜져 있는지와, 데스크탑·모니터에 생긴 일로 무엇을 할지. 하는 일은 {@link Port} 가 한다.
 * <p>
 * 데스크탑(KWin)은 폰 출력을 처음 켤 때 한 번 다시 떠야 한다: 그 전에는 출력이 하나뿐이다. 그때 열린 프로그램이 닫히므로
 * 부르는 쪽이 먼저 사람의 허락을 받는다 ({@link Need#RESTART}). 그 뒤로 데스크탑은 늘 출력 둘로 뜨고 둘째는 꺼 둔다.
 * 켜져 있는 동안 데스크탑이 내려가거나 모니터가 빠지면 끈다: 폰은 원래 화면으로 돌아온다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험). 메인 스레드 전용.
 */
public final class PhoneOutputLife {
    /** 켜기 전에 모자란 것 */
    public enum Need {
        /** 바로 켤 수 있다 */
        NONE,
        /** 데스크탑이 모니터에 떠 있지 않다 */
        DESKTOP,
        /** 이 판의 데스크탑은 둘째 출력을 만들지 못한다: 다시 띄워도 같다 */
        SUPPORT,
        /** 데스크탑이 출력 하나로 떠 있다: 다시 띄워야 하고 열린 프로그램이 닫힌다 */
        RESTART
    }

    /** 지금 상태를 읽는 곳과 할 일을 시키는 곳 */
    public interface Port {
        /** @return 모니터의 앞이 우분투 데스크탑이면 true */
        boolean desktopFront();

        /** @return 데스크탑이 떠서 받고 있으면 true */
        boolean desktopUp();

        /** @return 데스크탑이 잇달아 끝나 다시 띄우기를 그만뒀으면 true */
        boolean desktopGaveUp();

        /** @return 데스크탑을 다시 띄우면 둘째 출력이 생길 수 있거나 이미 있으면 true */
        boolean supported();

        /** @return 떠 있는 데스크탑에 둘째 출력이 있으면 true */
        boolean secondOutput();

        /** 폰 화면을 덮고 폰 출력의 크기를 컴포지터에 알린다 */
        void open();

        /** 폰 화면을 원래대로 */
        void close();

        /**
         * 게스트의 폰 출력을 켜거나 끈다. 데스크탑이 떠 있을 때만 부른다.
         *
         * @param on 켜려면 true
         */
        void guest(boolean on);

        /** 데스크탑을 다시 띄운다 */
        void restart();
    }

    private enum State { OFF, RESTARTING, ON }

    private final Port port;
    private State state = State.OFF;

    /**
     * 꺼진 채로 만든다.
     *
     * @param port 상태를 읽고 일을 시킬 곳
     */
    public PhoneOutputLife(Port port) { this.port = port; }

    /** @return 폰 화면을 폰 출력이 덮고 있으면 true (데스크탑을 다시 띄우는 동안도) */
    public boolean shown() { return state != State.OFF; }

    /** @return 처음 켜느라 데스크탑을 다시 띄우는 중이면 true */
    public boolean restarting() { return state == State.RESTARTING; }

    /** @return 켜기 전에 모자란 것 */
    public Need need() {
        if (!port.desktopFront() || !port.desktopUp()) return Need.DESKTOP;
        if (!port.supported()) return Need.SUPPORT;
        return port.secondOutput() ? Need.NONE : Need.RESTART;
    }

    /**
     * 켠다. 이미 켜져 있으면 그대로다.
     *
     * @param mayRestart 데스크탑을 다시 띄워도 된다 (열린 프로그램이 닫힌다고 알렸다)
     * @return 모자라서 켜지 않았으면 그것, 켰으면 {@link Need#NONE}
     */
    public Need on(boolean mayRestart) {
        if (shown()) return Need.NONE;
        Need need = need();
        if (need == Need.DESKTOP || need == Need.SUPPORT || need == Need.RESTART && !mayRestart) return need;
        state = need == Need.RESTART ? State.RESTARTING : State.ON;
        port.open();
        if (need == Need.RESTART) port.restart();
        else port.guest(true);
        return Need.NONE;
    }

    /** 끈다. 데스크탑이 떠 있으면 게스트의 폰 출력도 끈다: 그 위의 창은 KWin 이 모니터로 옮긴다 */
    public void off() {
        if (!shown()) return;
        state = State.OFF;
        if (port.desktopUp()) port.guest(false);
        port.close();
    }

    /** 데스크탑이 떴다 (메인 프로세스가 새로 떠서 이미 뜬 데스크탑을 안 것도) */
    public void desktopUp() {
        if (state == State.RESTARTING) {
            if (!port.secondOutput()) { off(); return; }   // 다시 떴는데도 출력이 하나다: 켤 수 없다
            state = State.ON;
        }
        // 꺼져 있는데 둘째 출력이 있으면 꺼 둔다: 켠 채로 메인 프로세스만 다시 떴으면 게스트 쪽만 켜져 있다
        if (port.secondOutput()) port.guest(state == State.ON);
    }

    /** 데스크탑의 상태나 모니터의 앞이 바뀌었다 */
    public void changed() {
        if (!shown()) return;
        boolean gone = state == State.RESTARTING ? port.desktopGaveUp() : !port.desktopUp();
        if (gone || !port.desktopFront()) off();
    }
}
