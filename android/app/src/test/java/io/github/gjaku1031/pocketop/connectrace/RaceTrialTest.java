package io.github.gjaku1031.pocketop.connectrace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** 연결 순간 경주의 이 기기 시험 값 (#270): 디버그 인텐트로 정하고, Pocketop 설정이 바뀌면 지운다 */
class RaceTrialTest {
    private final Map<String, Integer> prefs = new HashMap<>();
    /** Pocketop 설정 monitorHz */
    private int settingHz = 120;
    private final RaceTrial.Store store = new RaceTrial.Store() {
        @Override public boolean has(String key) { return prefs.containsKey(key); }
        @Override public int getInt(String key, int fallback) { return prefs.getOrDefault(key, fallback); }
        @Override public void putInt(String key, int value) { prefs.put(key, value); }
        @Override public void remove(String key) { prefs.remove(key); }
    };

    @Test
    void 예전_켬끔_키는_열_때_지운다() {
        // #270 전에는 이 저장소의 on 이 켬·끔이었다. 이제 Pocketop 설정 monitorHz (기본 120 = 켬): 예전에 꺼 둔 기기도 켜진다 (ADR-0030)
        prefs.put(RaceTrial.OLD_ON, 0);
        prefs.put(RaceTrial.HZ, 144);
        new RaceTrial(store, () -> settingHz);
        assertFalse(prefs.containsKey(RaceTrial.OLD_ON));
        assertEquals(144, prefs.get(RaceTrial.HZ), "시험 값은 그대로 (설정이 바뀔 때 지운다)");
    }

    @Test
    void 정하지_않았으면_기본값() {
        RaceTrial t = new RaceTrial(store, () -> settingHz);
        assertEquals(120, t.hz(), "Pocketop 설정의 주사율");
        assertEquals(RaceShell.DEFAULT_POLL_US, t.pollUs());
        assertFalse(t.chosen());
        assertEquals("목표 120Hz, 폴링 1000us", t.text());
        settingHz = 144;
        assertEquals("목표 144Hz, 폴링 1000us", t.text(), "설정을 144 로 바꾸면 목표도 (#389)");
    }

    @Test
    void 디버그로_정한_값은_Pocketop_설정이_바뀌면_지워_기본값으로_돌린다() {
        RaceTrial t = new RaceTrial(store, () -> settingHz);
        t.choose(144, 500);
        assertEquals(144, t.hz());
        assertEquals(500, t.pollUs());
        assertEquals("목표 144Hz, 폴링 500us (디버그 값)", t.text(), "남아 있으면 상태에 보인다");

        assertTrue(t.settingChanged(), "지운 것이 있었다");
        assertEquals(120, t.hz(), "Pocketop 설정의 것으로");
        assertEquals(RaceShell.DEFAULT_POLL_US, t.pollUs());
        assertTrue(prefs.isEmpty());
        assertFalse(t.settingChanged(), "지울 것이 없으면 false");
    }

    @Test
    void 목표를_주지_않은_디버그_값은_폴링만_정한다() {
        RaceTrial t = new RaceTrial(store, () -> settingHz);
        t.choose(0, 500);
        settingHz = 144;
        assertEquals(144, t.hz(), "목표는 설정의 것");
        assertEquals(500, t.pollUs());
    }
}
