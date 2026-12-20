package io.github.gjaku1031.pocketop.session;

/**
 * 세션 서비스가 폰을 깨워 둘지 (설정 '화면 꺼져도 세션 유지'). 서비스를 누가 어떤 차례로 시작했는지는 보지 않고 지금 상태로만 정한다:
 * 설정이 켜져 있고 사용자가 앱을 연 적이 있거나, 우분투를 통째로 만지는 긴 일이 돌고 있다.
 * <p>
 * 앱을 연 적은 폰을 켜거나 앱을 업데이트한 뒤부터 센다: 자동 시작만 된 앱은 사용자가 열 때까지 배터리를 쓰지 않는다 (#28).
 * 그 뒤에 시스템이나 감시 작업이 서비스를 되살린 것은 연 앱이 이어지는 것이다. 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
public final class KeepAwake {
    public interface Port {
        /** 설정 '화면 꺼져도 세션 유지' */
        boolean setting();
        /** 긴 일(우분투 설치, 백업)이 돌고 있다 */
        boolean busy();
        /** 폰을 켜거나 앱을 업데이트할 때마다 달라지는 글 */
        String life();
        /** 앱을 연 때의 {@link #life}. 프로세스가 죽어도 남는다. 없으면 null */
        String openedLife();
        void openedLife(String life);
    }

    private final Port port;

    public KeepAwake(Port port) { this.port = port; }

    /** 사용자가 앱의 화면을 열었다 */
    public void opened() {
        String now = port.life();
        if (!now.equals(port.openedLife())) port.openedLife(now);
    }

    public boolean wanted() { return port.busy() || port.setting() && port.life().equals(port.openedLife()); }
}
