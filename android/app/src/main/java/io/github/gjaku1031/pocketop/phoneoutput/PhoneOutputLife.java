package io.github.gjaku1031.pocketop.phoneoutput;

/**
 * 폰 출력이 켜져 있는지와, 데스크탑·모니터에 생긴 일로 무엇을 할지. 하는 일은 {@link Port} 가 한다.
 * <p>
 * 켜면 도는 데스크탑에 모니터가 하나 꽂히고 끄면 빠진다: 데스크탑을 다시 띄우지 않는다.
 * 켜져 있는 동안 데스크탑이 내려가거나 모니터가 빠지면 끈다: 폰은 원래 화면으로 돌아온다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험). 메인 스레드 전용.
 */
public final class PhoneOutputLife {
    /** 지금 상태를 읽는 곳과 할 일을 시키는 곳 */
    public interface Port {
        /** @return 모니터의 앞이 우분투 데스크탑이면 true */
        boolean desktopFront();

        /** @return 데스크탑이 떠서 받고 있으면 true */
        boolean desktopUp();

        /** 폰 화면을 덮고 폰 출력의 크기를 데스크탑 쪽에 알린다 */
        void open();

        /** 폰 화면을 원래대로 */
        void close();

        /**
         * 게스트의 폰 출력을 켜거나 끈다. 데스크탑이 떠 있을 때만 부른다.
         *
         * @param on 켜려면 true
         */
        void guest(boolean on);
    }

    private final Port port;
    private boolean on;

    /**
     * 꺼진 채로 만든다.
     *
     * @param port 상태를 읽고 일을 시킬 곳
     */
    public PhoneOutputLife(Port port) { this.port = port; }

    /** @return 폰 화면을 폰 출력이 덮고 있으면 true */
    public boolean shown() { return on; }

    /** @return 켤 수 있으면 true: 데스크탑이 모니터에 떠 있다 */
    public boolean ready() { return port.desktopFront() && port.desktopUp(); }

    /**
     * 켠다. 이미 켜져 있으면 그대로다.
     *
     * @return 켰거나 켜져 있으면 true. 데스크탑이 모니터에 떠 있지 않으면 false
     */
    public boolean on() {
        if (on) return true;
        if (!ready()) return false;
        on = true;
        port.open();
        port.guest(true);
        return true;
    }

    /**
     * 끈다. 데스크탑이 떠 있으면 게스트의 폰 출력도 끈다: 그 위의 창은 KWin 이 모니터로 옮긴다. 폰의 Surface 를 먼저 거둔다: 거두는 것은
     * 기다리는 일이라, 빼는 일(수십 ms)의 뒤에 서면 그만큼 메인 스레드가 멈춘다.
     */
    public void off() {
        if (!on) return;
        on = false;
        port.close();
        if (port.desktopUp()) port.guest(false);
    }

    /** 데스크탑이 떴다 (메인 프로세스가 새로 떠서 이미 뜬 데스크탑을 안 것도): 켠 채로 메인만 다시 떴으면 게스트 쪽만 켜져 있다 */
    public void desktopUp() { port.guest(on); }

    /** 데스크탑의 상태나 모니터의 앞이 바뀌었다 */
    public void changed() {
        if (on && !ready()) off();
    }
}
