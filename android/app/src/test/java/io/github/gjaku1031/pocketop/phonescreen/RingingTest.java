package io.github.gjaku1031.pocketop.phonescreen;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.media.AudioManager;
import android.telephony.TelephonyManager;

import org.junit.jupiter.api.Test;

/** 폰이 사람을 부르는 중인지. 벨소리를 진동·무음으로 두면 소리의 모드는 전화가 와도 보통 그대로다 */
class RingingTest {
    private static final long NONE = Long.MAX_VALUE;

    private static boolean now(int mode, int call, boolean sound, long alarmIn) { return Ringing.now(mode, call, sound, alarmIn); }

    @Test void 진동으로_둔_폰에_전화가_와도_안다() { assertTrue(now(AudioManager.MODE_NORMAL, TelephonyManager.CALL_STATE_RINGING, false, NONE)); }
    @Test void 통화_중을_안다() {
        assertTrue(now(AudioManager.MODE_NORMAL, TelephonyManager.CALL_STATE_OFFHOOK, false, NONE));
        assertTrue(now(AudioManager.MODE_IN_COMMUNICATION, TelephonyManager.CALL_STATE_IDLE, false, NONE), "메신저 통화");
        assertTrue(now(AudioManager.MODE_RINGTONE, TelephonyManager.CALL_STATE_IDLE, false, NONE));
    }
    @Test void 알람과_타이머의_소리를_안다() { assertTrue(now(AudioManager.MODE_NORMAL, TelephonyManager.CALL_STATE_IDLE, true, NONE)); }
    @Test void 알람_시각이_되기_조금_전부터_안다() {
        assertTrue(now(AudioManager.MODE_NORMAL, TelephonyManager.CALL_STATE_IDLE, false, 5_000));
        assertTrue(now(AudioManager.MODE_NORMAL, TelephonyManager.CALL_STATE_IDLE, false, -5_000), "막 울리기 시작했다");
        assertFalse(now(AudioManager.MODE_NORMAL, TelephonyManager.CALL_STATE_IDLE, false, 3_600_000));
    }
    @Test void 조용하면_아니다() { assertFalse(now(AudioManager.MODE_NORMAL, TelephonyManager.CALL_STATE_IDLE, false, NONE)); }
}
