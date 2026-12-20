package io.github.gjaku1031.pocketop.shellworker;

import java.util.Locale;

/**
 * 일꾼 상주가 받는 일의 목록 (ADR-0073). 이 밖의 일은 받지 않는다: 상주는 셸 명령을 받지 않고, 인자는 {@link #FORCE} 의 화면 id(수) 하나뿐이다.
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
    QUIT(10);

    /** 시간 창({@link WorkerLimits#WINDOW_MS}) 안에 받는 횟수 */
    final int perWindow;

    WorkerVerb(int perWindow) { this.perWindow = perWindow; }

    /** @return 문에서 쓰는 이름 (소문자) */
    public String wire() { return name().toLowerCase(Locale.ROOT); }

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
