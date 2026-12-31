package io.github.gjaku1031.pocketop.session;

/**
 * 세션 서비스가 폰을 깨워 둘지 (설정 '화면 꺼져도 세션 유지'). 서비스를 누가 어떤 차례로 시작했는지는 보지 않고 지금 상태로만 정한다:
 * 설정이 켜져 있고 사용자가 앱을 연 적이 있거나, 우분투를 통째로 만지는 긴 일이 돌고 있다.
 * <p>
 * 앱을 연 적은 폰을 켜거나 앱을 업데이트한 뒤부터 센다: 자동 시작만 된 앱은 사용자가 열 때까지 배터리를 쓰지 않는다.
 * 그 뒤에 시스템이나 감시 작업이 서비스를 되살린 것은 연 앱이 이어지는 것이다. 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
public final class KeepAwake {
    /** 판단에 드는 값과 기록 ({@code PocketopService} 가 설정·긴 일·SharedPreferences 로 채운다) */
    public interface Port {
        /**
         * 설정 '화면 꺼져도 세션 유지'.
         *
         * @return 켜져 있고 앱이 지킬 것이면 true. 가상 머신을 쥔 프로세스가 지키는 판에서는 늘 false
         */
        boolean setting();
        /**
         * 긴 일(우분투 설치, 백업)이 돌고 있는지.
         *
         * @return 돌고 있으면 true (설정과 상관없이 깨워 둔다)
         */
        boolean busy();
        /**
         * 지금 '삶' 을 가르는 글.
         *
         * @return 폰을 켜거나 앱을 업데이트할 때마다 달라지는 글 (null 아님)
         */
        String life();
        /**
         * 앱을 연 때의 {@link #life}. 프로세스가 죽어도 남는다.
         *
         * @return 적어 둔 글. 연 적이 없으면 null
         */
        String openedLife();
        /**
         * 앱을 연 때의 {@link #life} 를 적는다 (프로세스가 죽어도 남게).
         *
         * @param life 지금의 {@link #life}
         */
        void openedLife(String life);
    }

    private final Port port;

    /**
     * 판단기를 만든다. 값은 물을 때마다 port 에서 새로 읽는다.
     *
     * @param port 설정·긴 일·기록
     */
    public KeepAwake(Port port) { this.port = port; }

    /** 사용자가 앱의 화면을 열었다 */
    public void opened() {
        String now = port.life();
        if (!now.equals(port.openedLife())) port.openedLife(now);
    }

    /**
     * 지금 폰을 깨워 둘지 (wake lock).
     *
     * @return 긴 일이 돌거나, 설정이 켜져 있고 이번 삶에 사용자가 앱을 열었으면 true
     */
    public boolean wanted() { return port.busy() || port.setting() && port.life().equals(port.openedLife()); }
}
