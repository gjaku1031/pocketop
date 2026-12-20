package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 디버그 명령 debug pace ... 의 값 읽기와 저장 (#13) */
class PaceSettingTest {

    private static void same(int mode, int offsetUs, PaceSetting p) {
        assertEquals(mode, p.mode);
        assertEquals(offsetUs, p.offsetUs);
    }

    @Test
    void 켜고_끄는_글자를_읽는다() {
        same(PaceSetting.OFF, 0, PaceSetting.parse("off"));
        same(PaceSetting.ON, 0, PaceSetting.parse("on"));
        same(PaceSetting.COMMIT, 0, PaceSetting.parse("commit"));
        same(PaceSetting.ON, 0, PaceSetting.parse("  on  "));
    }

    @Test
    void 오프셋은_마이크로초이고_앞뒤_모두_된다() {
        same(PaceSetting.ON, 2500, PaceSetting.parse("on 2500"));
        same(PaceSetting.ON, -4000, PaceSetting.parse("on -4000"));
        same(PaceSetting.COMMIT, 16000, PaceSetting.parse("commit 16000"));
    }

    @Test
    void 모르는_글자와_범위_밖_오프셋은_받지_않는다() {
        assertNull(PaceSetting.parse(null));
        assertNull(PaceSetting.parse(""));
        assertNull(PaceSetting.parse("monitor"));
        assertNull(PaceSetting.parse("on 2.5"));
        assertNull(PaceSetting.parse("on 16001"));
        assertNull(PaceSetting.parse("on -16001"));
        assertNull(PaceSetting.parse("on 1 2"));
        // 꺼진 박자에 오프셋: 오타로 본다
        assertNull(PaceSetting.parse("off 1000"));
    }

    @Test
    void 저장한_글자를_그대로_다시_읽는다() {
        for (String text : new String[]{"off", "on", "on -4000", "commit 5500"}) {
            assertEquals(text, PaceSetting.parse(text).toString());
        }
        assertEquals("on", PaceSetting.parse("on 0").toString());
    }

    @Test
    void 저장한_값이_없거나_깨졌으면_기본_commit_이다() {
        same(PaceSetting.COMMIT, 0, PaceSetting.restore(null));
        same(PaceSetting.COMMIT, 0, PaceSetting.restore("ON 3"));
        same(PaceSetting.ON, 3000, PaceSetting.restore("on 3000"));
    }

    @Test
    void raw_는_박자_설정이_아니라_원시_기록_명령이다() {
        assertNull(PaceSetting.parse("raw"));
        assertNull(PaceSetting.parse("raw 30"));
        assertTrue(PaceSetting.Raw.is("raw"));
        assertTrue(PaceSetting.Raw.is("  raw 30 0"));
        assertTrue(PaceSetting.Raw.is("raw 오타"));
        assertFalse(PaceSetting.Raw.is("on"));
        assertFalse(PaceSetting.Raw.is("rawr"));
        assertFalse(PaceSetting.Raw.is(null));
        assertNull(PaceSetting.Raw.parse("on"));
    }

    @Test
    void 원시_기록의_길이와_기다림을_읽는다() {
        PaceSetting.Raw r = PaceSetting.Raw.parse("raw");
        assertEquals(PaceSetting.Raw.DEFAULT_SECONDS, r.seconds);
        assertEquals(PaceSetting.Raw.DEFAULT_WAIT, r.waitSeconds);
        r = PaceSetting.Raw.parse(" raw  60 ");
        assertEquals(60, r.seconds);
        assertEquals(PaceSetting.Raw.DEFAULT_WAIT, r.waitSeconds);
        r = PaceSetting.Raw.parse("raw 120 0");
        assertEquals(120, r.seconds);
        assertEquals(0, r.waitSeconds);
        assertEquals("raw 120 0", r.toString());
        for (String bad : new String[]{"raw 0", "raw 121", "raw 30 -1", "raw 30 61", "raw 삼십", "raw 30 8 1", "raw 2.5"}) {
            assertNull(PaceSetting.Raw.parse(bad), bad);
        }
    }

    @Test
    void 모드_값은_네이티브와_같다() {
        // cpp/pocketoppace/monitor_pace.h 의 enum monitor_pace_mode
        assertEquals(0, PaceSetting.OFF);
        assertEquals(1, PaceSetting.ON);
        assertEquals(2, PaceSetting.COMMIT);
    }
}
