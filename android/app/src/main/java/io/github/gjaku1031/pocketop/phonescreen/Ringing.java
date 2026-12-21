package io.github.gjaku1031.pocketop.phonescreen;

import android.media.AudioManager;
import android.telephony.TelephonyManager;

/**
 * 폰이 사람을 부르는 중인지: 전화가 오거나 통화 중이거나, 알람이 울리거나 곧 울린다. 안드로이드의 상수만 쓴다 (JVM 시험).
 * 소리의 모드만으로는 모른다: 벨소리를 진동·무음으로 두면 안드로이드는 전화가 와도 모드를 바꾸지 않는다. 전화의 상태는 벨소리와 상관없고,
 * 안드로이드의 통화 화면을 쓰는 메신저 통화도 센다. 진동만 하는 나머지는 지킴이({@code panel.Buzz})가 안다.
 */
final class Ringing {
    /** 알람 시각의 앞뒤: 울리기 조금 전에 켜 두고, 시각이 지난 알람이 아직 목록에 있으면 울리는 중으로 본다 */
    private static final long ALARM_BEFORE_MS = 10_000, ALARM_AFTER_MS = 60_000;

    private Ringing() { }

    /**
     * 읽은 것들로 정한다.
     *
     * @param mode    소리의 모드 ({@code AudioManager.getMode})
     * @param call    전화의 상태 ({@code TelephonyManager.getCallState})
     * @param sound   알람이나 벨의 소리를 다른 앱이 내는 중
     * @param alarmIn 다음 알람까지 남은 시간. 없으면 {@link Long#MAX_VALUE}
     * @return 폰 화면을 켜 두어야 한다
     */
    static boolean now(int mode, int call, boolean sound, long alarmIn) {
        boolean talking = mode != AudioManager.MODE_NORMAL && mode != AudioManager.MODE_INVALID && mode != AudioManager.MODE_CURRENT;
        return talking || call != TelephonyManager.CALL_STATE_IDLE || sound || alarmIn <= ALARM_BEFORE_MS && alarmIn >= -ALARM_AFTER_MS;
    }
}
