package io.github.gjaku1031.pocketop;

/**
 * 감시 작업({@link WatchdogJob})·자동 시작({@link AutoStartReceiver})의 판단. 안드로이드 API 없이 단위 테스트한다 (#65).
 * 세션(터미널·herdr 연결)은 PocketopService 가 붙잡는다: 서비스가 꺼진 채 남지 않게 한다.
 * 다만 사용자가 끈 Pocketop 은 띄우지 않는다: 자동 시작 설정을 껐거나(#230) 종료 타일로 껐을 때(꺼둠 표시 {@link PocketopOff}, #496).
 * VM 의 adb 통로는 공식 Tailscale 앱 몫이라 여기서 보지 않는다 (ADR-0017).
 */
final class Watchdog {
    enum Action { START_SERVICE, NOTHING }

    static final String BOOT = "android.intent.action.BOOT_COMPLETED", UPDATE = "android.intent.action.MY_PACKAGE_REPLACED";

    private Watchdog() { }

    /**
     * 감시 작업이 깨어났을 때.
     * @param autoStart 자동 시작 설정 ({@code PocketopSettings.autoStart})
     * @param off 종료 타일로 꺼 둠 ({@link PocketopOff}): Pocketop 화면이 열릴 때까지 띄우지 않는다
     */
    static Action decide(boolean autoStart, boolean off, boolean serviceRunning) {
        if (!autoStart || off) return Action.NOTHING;
        return serviceRunning ? Action.NOTHING : Action.START_SERVICE;
    }

    /** 재부팅·업데이트 방송에 PocketopService 를 띄울지 (그 밖의 방송은 아니다) */
    static boolean startOnBroadcast(String action, boolean autoStart, boolean off) {
        return (BOOT.equals(action) || UPDATE.equals(action)) && autoStart && !off;
    }

    /**
     * 자동 시작 뒤 몇 초 있다 한 번 더 확인할지. 업데이트 때는 MY_PACKAGE_REPLACED 로 띄운 직후
     * 설치 마무리가 프로세스를 한 번 더 죽일 수 있다(11-28 events 로그: am_kill "pkg removed", #65).
     */
    static boolean recheckAfter(String action) {
        return UPDATE.equals(action);
    }
}
