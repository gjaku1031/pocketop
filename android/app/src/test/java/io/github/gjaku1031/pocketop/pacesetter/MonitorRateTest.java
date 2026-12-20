package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * 모니터가 실제로 도는 주사율 (#270, F-39): DisplayManager 는 연결 순간 경주로 120Hz 에 붙은 모니터를 60Hz 모드로 안다.
 * 잰 박자를 모드와, SurfaceFlinger 가 확인한 대체 주사율에 견줘 고른다.
 */
class MonitorRateTest {
    private static final float[] RACE = {120f, 144f};

    @Test
    void 박자가_SF_가_확인한_대체_주사율과_맞으면_그_박자가_모니터의_주사율이다() {
        assertEquals(120f, MonitorRate.nominalHz(8_333_480L, 60f, RACE, 120));
        assertEquals(119.998, MonitorRate.actualHz(8_333_480L, 60f, RACE, 120), 0.001);
        assertEquals(120f, MonitorRate.nominalHz(8_333_480L, 60f, RACE, 119.99), "SF 의 vsyncRate 는 소수 둘째 자리까지");
        assertEquals(144f, MonitorRate.nominalHz(6_945_000L, 60f, RACE, 144));
    }

    @Test
    void SF_확인이_없으면_대체_주사율을_받지_않고_1퍼센트_모드_검사만_한다() {
        // #270 리뷰: 기준 화면이 막 바뀌었거나 다른 화면(120Hz 폰)의 박자가 섞이면 대체 주사율 120 과 맞아 버린다
        assertEquals(0f, MonitorRate.nominalHz(8_333_480L, 60f, RACE, 0), "모름");
        assertEquals(60.0, MonitorRate.actualHz(8_333_480L, 60f, RACE, 0), 1e-9, "모드의 값");
        assertEquals(0f, MonitorRate.nominalHz(8_333_480L, 60f, RACE, 60), "SF 가 60 이라 하면 경주에 진 연결");
        assertEquals(0f, MonitorRate.nominalHz(6_945_000L, 60f, RACE, 120), "확인된 120 이 아닌 144 는 받지 않는다");
        assertEquals(60.000004f, MonitorRate.nominalHz(16_680_400L, 60.000004f, RACE, 0), "모드와는 확인 없이 견준다 (#270 전과 같다)");
    }

    @Test
    void 박자가_모드와_맞으면_모드의_박자다() {
        assertEquals(60.000004f, MonitorRate.nominalHz(16_680_400L, 60.000004f, RACE, 60));
        assertEquals(59.951, MonitorRate.actualHz(16_680_400L, 60.000004f, RACE, 60), 0.001);
        assertEquals(60f, MonitorRate.nominalHz(16_680_400L, 0, null, 0), "모드를 모르면 60 으로 견준다");
    }

    @Test
    void 어느_것과도_1퍼센트_넘게_다르면_박자를_쓰지_않고_모드의_값이다() {
        assertEquals(0f, MonitorRate.nominalHz(8_333_480L, 60f, new float[0], 120), "대체 주사율이 없는 모니터에 120Hz 박자: 폰 화면의 것");
        assertEquals(60.0, MonitorRate.actualHz(8_333_480L, 60f, new float[0], 120), 1e-9);
        assertEquals(0f, MonitorRate.nominalHz(9_000_000L, 60f, RACE, 120), "111Hz");
        assertEquals(60.0, MonitorRate.actualHz(0, 60f, RACE, 120), 1e-9, "박자를 모르면 모드의 값");
        assertEquals(0.0, MonitorRate.actualHz(0, 0, RACE, 120), 1e-9, "모드도 모르면 0");
    }

    @Test
    void 여럿과_맞으면_가까운_것() {
        assertEquals(120f, MonitorRate.nominalHz(8_330_000L, 60f, new float[]{119.5f, 120f, 120.5f}, 120));
    }

    @Test void 걸_수_있는_주사율은_지금_해상도의_모드와_대체_주사율() {
        int[] w = {2560, 2560, 1920};
        int[] h = {1440, 1440, 1080};
        float[] hz = {59.951f, 100f, 144f};
        float[][] alt = {{119.998f}, null, {72f}};
        assertEquals(List.of(60, 100, 120), MonitorRate.rates(2560, 1440, w, h, hz, alt));
    }
}
