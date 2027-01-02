package io.github.gjaku1031.pocketop.shellworker;

import java.util.Locale;

/**
 * 일꾼 상주가 받는 일의 목록 (ADR-0073). 이 밖의 일은 받지 않는다: 상주는 셸 명령을 받지 않고, 인자는 {@link #FORCE} 의 화면 id(수)와
 * 다른 앱 끄기({@link #named})의 패키지 이름들뿐이다.
 * {@link #GRANT_SECURE}·{@link #CAPABILITY}·{@link #CHILD_LIMIT}·{@link #DEX} 는 꽂는 순간의 셸 일이다: 무선 디버깅 없이 하려고 옮겼다.
 * 일마다 시간 창 안에 받을 수 있는 횟수가 있다 ({@link WorkerLimits}). 앱이 여는 문이라도 같은 uid 의 게스트가 토큰을 읽을 수 있어
 * (ADR-0025 결과), 잇달아 부르지 못하게 막는 것은 상주 쪽에 둔다. 안드로이드 클래스를 쓰지 않는다 (JVM 시험).
 */
public enum WorkerVerb {
    /** 상주가 띄워진 APK 경로를 알려 준다: 앱이 새로 깔렸는지(갈아 끼울지) 본다 */
    WHO(60),
    /** 뒤 안드로이드 앱 정리: {@code am kill-all} 과 앞뒤 MemAvailable ({@code memory.MemoryTrim} 과 같은 출력) */
    TRIM(1),
    /** {@code dumpsys SurfaceFlinger --displays} */
    DISPLAYS(30),
    /** {@code dumpsys SurfaceFlinger --scheduler} */
    SCHEDULER(30),
    /** {@code sfdo force-pacesetter <화면 id>} */
    FORCE(10),
    /** {@code sfdo reset-forced-pacesetter} */
    RESET(10),
    /** 폰 사용량 한 묶음: {@code /proc/stat}·앱 uid 의 GPU 시간·HAL 온도 ({@code usage.ShellUsage} 가 읽는 줄) */
    USAGE(45),
    /** 상주를 끝낸다 (앱 종료·무선 디버깅 쓰기 끔) */
    QUIT(10),
    /** 앱에게 {@code WRITE_SECURE_SETTINGS} 를 준다 ({@code pm grant}, 패키지 이름은 상주가 띄워질 때 받은 것) */
    GRANT_SECURE(5),
    /** 앱에게 가상 머신을 켤 권한 둘을 준다. avf 판만 쓰고, 다른 판은 매니페스트에 없는 권한이라 {@code pm} 이 거절한다 */
    GRANT_VM(5),
    /** 안드로이드가 앱의 메모리에 한도를 거는지 읽는다 ({@code am memory-limiter status}). avf 판만 쓰고, 읽기만 한다 */
    MEMORY_LIMITER(5),
    /** 능력표의 셸 칸: {@code sfdo} 가 있나, QTI 디스플레이 HAL 이 있나 */
    CAPABILITY(10),
    /** 자식 프로세스 한도를 푼다 (안드로이드 판에 따른 고정 명령, 풀었는지 읽어 낸다) */
    CHILD_LIMIT(5),
    /** 새 DeX 가 모니터에서 도는지 읽는다 ({@code settings get system dex_on_external_display}) */
    DEX(30),
    /** 디버깅 설정 셋(USB·무선·개발자 옵션)의 진짜 값을 읽는다: 안드로이드 17 은 앱에 늘 0 을 줄 수 있다 (ADR-0076). 읽기만 한다 */
    DEBUG_FLAGS(20),
    /** 모니터 문제의 기록을 한 번 모은다: 시스템 로그에서 고른 줄, 상주들의 기록, 화면 타이밍 ({@link DisplayLog}) */
    DISPLAY_LOG(6),
    /** 폰 패널을 끈다: 지킴이 프로세스에 맡긴다 ({@code panel.PanelDesk}, ADR-0080) */
    PANEL_OFF(10),
    /** 폰 패널을 켠다 */
    PANEL_ON(30),
    /** 다른 앱 끄기: 무엇을 끄고 무엇을 남길지. 이름들은 남기라고 한 앱 ({@code appstop.StopDesk}). 창에서 남길 앱을 하나 고를 때마다 한 번이라 한도가 넉넉하다 */
    APPS_LIST(30),
    /** 다른 앱을 끄기 시작하거나, 끄는 중이면 남길 앱을 바꾼다. 이름들은 남기라고 한 앱. 끌 앱은 상주가 정한다: 앱이 이름을 대어 끄게 하지 못한다 */
    APPS_STOP(30),
    /** 다른 앱 끄기가 어디까지 됐나 */
    APPS_STATE(60),
    /** 그만 끄고 되돌린다. 이름들은 앱이 따로 적어 둔 막은 앱 */
    APPS_RESTORE(20),
    /** 폰의 절전 모드로 CPU 를 낮춘다 ({@code cpulimit.CpuDesk}, ADR-0088). 삼성 폰의 avf 판만 쓴다 */
    CPU_LIMIT(10),
    /** CPU 를 낮추고 있나, 절전 모드와 클럭 한도 */
    CPU_STATE(30),
    /** 낮춘 것을 처음 값으로 되돌린다 */
    CPU_RELEASE(20);

    /** 시간 창({@link WorkerLimits#WINDOW_MS}) 안에 받는 횟수 */
    final int perWindow;

    WorkerVerb(int perWindow) { this.perWindow = perWindow; }

    /** @return 하는 동안 다른 부탁을 받는다 ({@link DoorTurns}). 패널, 다른 앱 끄기, CPU 낮추기는 제 자리({@code panel.PanelDesk}, {@code appstop.StopDesk}, {@code cpulimit.CpuDesk})가 차례를 지킨다 */
    boolean yields() { return this == DISPLAY_LOG || slow() && this != TRIM; }

    /** @return 답이 몇 초 걸리는 일이다 (앱이 더 오래 기다린다) */
    boolean slow() {
        return switch (this) {
            case TRIM, PANEL_OFF, PANEL_ON, APPS_LIST, APPS_STOP, APPS_RESTORE, CPU_LIMIT, CPU_STATE, CPU_RELEASE -> true;
            default -> false;
        };
    }

    /** @return 패키지 이름들을 받는다 */
    boolean named() { return this == APPS_LIST || this == APPS_STOP || this == APPS_RESTORE; }

    /**
     * 문의 말에 쓰는 이름. enum 이름을 소문자로, {@code _} 를 {@code -} 로 바꾼 것이다.
     *
     * @return 문에서 쓰는 이름 (소문자)
     */
    public String wire() { return name().toLowerCase(Locale.ROOT).replace('_', '-'); }

    /**
     * 문에서 받은 이름.
     *
     * @param wire 소문자 이름
     * @return 그 일, 모르면 null
     */
    static WorkerVerb of(String wire) {
        for (WorkerVerb v : values()) if (v.wire().equals(wire)) return v;
        return null;
    }
}
