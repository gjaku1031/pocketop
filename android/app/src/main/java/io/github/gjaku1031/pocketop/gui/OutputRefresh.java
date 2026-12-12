package io.github.gjaku1031.pocketop.gui;

import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 모니터 주사율 둘을 가른다 (#181, F-26). 안드로이드 클래스를 쓰지 않는다 (단위 테스트).
 * <ul>
 * <li>바라는 주사율: 모드 목록에서 고른 가장 높은 것 ({@code MonitorPresentation.maxRefresh()}).
 *     SurfaceFlinger 에 "이 화면은 이만큼 원한다" 고 요청할 때와 모니터 시계의 출발점(ADR-0019)에 쓴다.</li>
 * <li>도는 주사율: 모니터가 실제로 도는 것 (메인 프로세스의 {@code pacesetter.ActualRefresh}, #408). 게스트에는 이것을 알린다.
 *     경주로 120Hz 에 붙은 모니터를 DisplayManager 는 60 모드로 말해(F-39) 모드의 값이 아니다.</li>
 * </ul>
 * 삼성은 외부 모니터를 60Hz 에 묶어(F-01) 둘이 다르다. 바라는 120 을 게스트에 알렸더니 중첩 KWin 이
 * 60Hz 모니터에 120fps 로 그려 절반이 버려졌다: KWin 은 presentation feedback 의 refresh 를 제 주사율로 삼는다.
 */
public final class OutputRefresh {
    /** 주사율을 모를 때. 게스트에 실제보다 높게 알리는 쪽이 낮게 알리는 쪽보다 나쁘다 (버려지는 장, GPU 낭비) */
    static final float UNKNOWN_HZ = 60f;

    /** SurfaceFlinger 에 요청할 주사율이자 모니터 시계의 출발점 */
    final float wantedHz;
    /** 게스트에 알릴 주사율 (wl_output 모드, presentation feedback 의 refresh) */
    final float guestHz;

    /** @param wantedHz 바라는 주사율, @param activeHz 모니터가 지금 도는 주사율. 0 이하는 모름 */
    OutputRefresh(float wantedHz, float activeHz) {
        this.wantedHz = known(wantedHz);
        this.guestHz = guest(activeHz);
    }

    /** 게스트에 알릴 주사율: 모니터가 지금 도는 것. 모르면 바라는 것으로 채우지 않고 60 */
    static float guest(float activeHz) { return known(activeHz); }

    private static float known(float hz) { return hz > 1f ? hz : UNKNOWN_HZ; }

    @NotShown("로그")
    @Override public String toString() { return "바라는 " + wantedHz + "Hz, 게스트에 알린 " + guestHz + "Hz"; }
}
