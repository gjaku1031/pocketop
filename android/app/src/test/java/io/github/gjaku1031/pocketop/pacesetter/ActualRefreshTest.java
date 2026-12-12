package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * 도는 주사율 module (#408): 기준 화면·모드·박자 소식을 가짜로 넣고 값과 바뀜 소식만 본다.
 */
class ActualRefreshTest {
    /** 120Hz 로 도는 모니터의 박자 (119.998Hz) */
    private static final long BEAT_120 = 8_333_480L;
    /** 144Hz 로 도는 모니터의 박자 (143.974Hz) */
    private static final long BEAT_144 = 6_945_700L;
    /** 60Hz 폰 화면의 박자 (60.07Hz) */
    private static final long PHONE_60 = 16_646_000L;

    private final FakeRefresh fake = new FakeRefresh();
    private final ActualRefresh rate = fake.rate;
    private int news;

    { rate.listen(() -> news++); }

    @Test
    void 경주로_120Hz_에_붙은_모니터는_박자를_잰_뒤에야_120_이다() {
        // F-39: DisplayManager 는 60 모드(대체 120·144)로 말한다
        fake.display(60f, 120f, 144f);
        assertEquals(60.0, rate.hz(), 1e-6, "박자를 모르면 모드의 것");

        fake.measured(BEAT_120, 120);

        assertEquals(119.998, rate.hz(), 0.001);
        assertEquals(120f, rate.nominalHz());
        assertTrue(rate.describe().contains("모드 60.00Hz (대체 120·144, SF 모드 120Hz) → 도는 주사율 119.998Hz"), rate.describe());
    }

    @Test
    void 바뀜_소식은_기준_화면_모드_박자를_다_잰_때_온다() {
        fake.display(60f, 120f, 144f);
        assertEquals(1, news, "모드");
        rate.pacesetter(true, 120);
        assertEquals(2, news, "기준 화면");
        for (int i = 0; i < BeatMeter.MIN_BEATS; i++) rate.beat(fake.lastMeasure(), BEAT_120);
        assertEquals(2, news, "박자 하나하나에는 내지 않는다");
        rate.measured(fake.lastMeasure());
        assertEquals(3, news, "다 쟀다");

        rate.beat(BEAT_120 + 10);   // 스트림이 붙은 동안 디코더의 박자
        fake.display(60f, 120f, 144f);
        assertEquals(3, news, "같은 모드, 박자는 디코더 박자에 소식 없이");
    }

    @Test
    void 기준_화면이_걸리면_잰다_모니터가_아니면_재지_않는다() {
        fake.display(60f, 120f, 144f);
        assertEquals(List.of(), fake.measures, "폰이 기준 화면일 때의 박자는 모니터의 것이 아니다");

        rate.pacesetter(true, 120);

        assertEquals(1, fake.measures.size());
        assertTrue(rate.coming(), "재는 동안은 곧 안다 (문라이트가 첫 연결을 미룬다)");
    }

    @Test
    void 박자를_못_잰_채_모니터의_모드가_오면_다시_잰다() {
        // 기준 화면이 걸렸을 때 모니터 화면이 아직 없어 박자 소식이 비었다: 모니터의 모드가 오면(화면이 생기면) 다시 잰다
        rate.pacesetter(true, 120);
        rate.measured(fake.lastMeasure());
        assertEquals(0, rate.beatNs());
        assertEquals(1, fake.measures.size());

        fake.display(60f, 120f, 144f);

        assertEquals(2, fake.measures.size());
        fake.display(60f, 120f, 144f);
        assertEquals(2, fake.measures.size(), "재는 중이면 다시 부르지 않는다");
    }

    @Test
    void 기준_화면이_바뀌면_앞_기준_화면의_박자를_바로_잊는다() {
        // #275: 바뀐 직후 연결하면 앞 기준 화면(폰)의 박자가 모니터 주사율로 저장될 수 있었다
        fake.display(60f, 120f, 144f);
        fake.measured(BEAT_120, 120);
        assertTrue(rate.beatNs() > 0);

        fake.off();

        assertEquals(0, rate.beatNs(), "모니터가 아니면 박자를 내지 않는다");
        assertEquals(60.0, rate.hz(), 1e-6);
        rate.beat(PHONE_60);
        assertEquals(0, rate.beatNs(), "모니터가 아닌 동안 디코더가 넣은 폰 박자도 받지 않는다");
    }

    @Test
    void 기준_화면이_바뀐_뒤에_늦게_온_앞_세대의_박자는_버린다() {
        // #275: 폰 박자를 재던 소식이 기준 화면이 모니터로 걸린 뒤에 들어온다
        fake.display(60f, 120f, 144f);
        rate.pacesetter(true, 60);
        int phoneGen = fake.lastMeasure();
        fake.off();
        rate.pacesetter(true, 120);
        int monitorGen = fake.lastMeasure();

        for (int i = 0; i < BeatMeter.MIN_BEATS; i++) rate.beat(phoneGen, PHONE_60);
        rate.measured(phoneGen);
        assertEquals(0, rate.beatNs(), "앞 세대의 박자");
        assertTrue(rate.coming(), "앞 세대가 끝났다고 재기가 끝나지 않는다");

        for (int i = 0; i < BeatMeter.MIN_BEATS; i++) rate.beat(monitorGen, BEAT_120);
        rate.measured(monitorGen);
        assertEquals(BEAT_120, rate.beatNs());
        assertFalse(rate.coming());
    }

    @Test
    void SF_가_확인하지_않은_대체_주사율의_박자는_받지_않는다() {
        // #270 리뷰: 120Hz 폰의 박자가 대체 주사율 120 과 맞아 버리지 않게
        fake.display(60f, 120f, 144f);
        fake.measured(BEAT_120, 0);
        assertEquals(0f, rate.nominalHz());
        assertEquals(60.0, rate.hz(), 1e-6);
        assertTrue(rate.describe().contains("SF 모드 모름 — 대체 주사율은 받지 않음"), rate.describe());
    }

    @Test
    void 다시_꽂아_144_로_걸리면_144_로_바뀐다() {
        fake.display(60f, 120f, 144f);
        fake.measured(BEAT_120, 120);
        fake.off();
        fake.display(0f);   // 뽑음
        assertEquals(0.0, rate.hz(), "모니터가 없으면 0");

        fake.display(60f, 120f, 144f);
        fake.measured(BEAT_144, 144);

        assertEquals(143.974, rate.hz(), 0.001);
        assertEquals(144f, rate.nominalHz());
    }

    @Test
    void 곧_걸리면_기다린다_잴_길이_없으면_기다리지_않는다() {
        fake.display(60f, 120f, 144f);
        assertFalse(rate.coming());
        fake.coming = true;
        assertTrue(rate.coming(), "기준 화면을 거는 중");

        fake.cannotMeasure = true;   // 안드로이드 13 아래
        assertFalse(rate.coming());
        rate.pacesetter(true, 120);
        assertEquals(List.of(), fake.measures);
        assertFalse(rate.coming());
    }

    @Test
    void 모드를_모르면_앱에_보이는_주사율() {
        rate.display(0f, null, 59.94f);
        assertEquals(59.94, rate.hz(), 0.001);
        assertEquals(59.94f, rate.modeHz(), 0.001f);
    }

    @Test
    void 다시_거는_동안에는_모니터_박자를_쥐고_있어_게스트가_흔들리지_않는다() {
        // #415 리뷰: APPLIED → WORKING → APPLIED 사이에 박자를 잊으면 게스트에 알린 주사율이 120→60→120 으로 흔들린다.
        // 기준 화면 상태는 모니터 module 을 거쳐 온다 (#353, 운영 ActualRefreshFeed 와 같은 잇기)
        Monitor monitor = new Monitor(() -> new Monitor.Seen(2, "DELL", true, 1, 60f));
        monitor.listen(() -> rate.pacesetter(monitor.onPacesetter(), monitor.sfHz()));
        fake.display(60f, 120f, 144f);
        monitor.pacesetter(PacesetterStatus.APPLIED, 120);
        fake.measured(BEAT_120, 120);
        int before = news, measures = fake.measures.size();

        monitor.pacesetter(PacesetterStatus.WORKING, 0);
        assertEquals(119.998, rate.hz(), 0.001, "거는 중에도 앞 박자");
        monitor.pacesetter(PacesetterStatus.APPLIED, 120);

        assertEquals(119.998, rate.hz(), 0.001);
        assertEquals(before, news, "같은 기준 화면으로 다시 걸렸으면 소식도 없다");
        assertEquals(measures, fake.measures.size(), "다시 재지 않는다");

        monitor.pacesetter(PacesetterStatus.WORKING, 0);
        monitor.pacesetter(PacesetterStatus.FAILED, 0);
        assertEquals(60.0, rate.hz(), 1e-6, "거는 데 실패하면 모니터가 아니다");
    }

    @Test
    void 확인된_주사율과_적을_글은_박자가_확인될_때만() {
        fake.display(60f, 120f, 144f);
        assertEquals(0.0, rate.confirmedHz(), "박자를 모르면 0 (모드의 60 으로 채우지 않는다)");
        assertEquals(null, rate.measuredFps());
        fake.measured(BEAT_120, 120);
        assertEquals(119.998, rate.confirmedHz(), 0.001);
        assertEquals("119.998", rate.measuredFps());
        fake.measured(BEAT_120, 0);
        assertEquals(0.0, rate.confirmedHz(), "SF 확인이 없는 대체 주사율의 박자");
        assertEquals(null, ActualRefresh.measuredFps(8_333_333L, 120f), "이름 주사율의 길이 그대로는 잰 값이 아니다 (#285)");
    }
}
