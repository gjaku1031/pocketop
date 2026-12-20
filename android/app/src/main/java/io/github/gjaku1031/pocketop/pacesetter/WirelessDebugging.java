package io.github.gjaku1031.pocketop.pacesetter;

import android.content.Context;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.provider.Settings;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 이 폰의 무선 디버깅 켜짐 ({@code Settings.Global adb_wifi_enabled}, 숨은 이름). 읽기·관찰·쓰기를 모두 여기서 한다:
 * 기준 화면({@code MonitorPacesetter}·{@code PhoneShell})·연결 순간 경주({@code ConnectRace})는 읽고 지켜보고,
 * 설정의 무선 디버깅 타일이 뒤집고, 종료 타일이 끈다.
 * 쓰려면 {@code WRITE_SECURE_SETTINGS} 가 있어야 한다: 개발 권한이라 Pocketop 이 셸 길로 {@code pm grant} 해 둔다 ({@link SecureSettingsGrant}).
 * Pocketop 이 스스로 켜는 것은 폰을 다시 켠 뒤 한 번이다 ({@link WirelessReturn}). 명령으로는 두지 않는다: 켜면 같은 망의 컴퓨터에 폰의 adb 문이 열리므로
 * 에이전트는 켜 달라고 알리기만 한다 ({@code pacesetter_wireless_remind})
 */
public final class WirelessDebugging {
    public static final String SETTING = "adb_wifi_enabled";
    /** {@link #set} 이 못 바꾼 까닭 */
    public enum Failure {
        /** 권한(WRITE_SECURE_SETTINGS)이 없음 */
        NO_PERMISSION(R.string.wireless_no_permission),
        /** 권한은 있는데 설정에 쓰지 못함 */
        WRITE_FAILED(R.string.wireless_write_failed);

        private final int text;

        Failure(int text) { this.text = text; }

        /**
         * 까닭을 사용자 글로 (앱의 언어).
         *
         * @return 한 문장
         */
        public String text() { return Texts.get(text); }
    }

    private WirelessDebugging() { }

    /**
     * 지금 켜져 있는지.
     *
     * @param c 아무 Context
     * @return 켜져 있으면 true. 못 읽으면 켜졌다고 본다 (붙어 보는 쪽으로, 예전 기준 화면·경주와 같다)
     */
    public static boolean on(Context c) {
        try {
            return Settings.Global.getInt(c.getContentResolver(), SETTING, 0) == 1;
        } catch (SecurityException e) {
            return true;
        }
    }

    /**
     * 켜거나 끈다. 못 바꿨으면 그대로다.
     *
     * @param c  아무 Context
     * @param on 켜면 true
     * @return 바꿨으면 null, 아니면 까닭
     */
    public static Failure set(Context c, boolean on) {
        if (c.checkSelfPermission(SecureSettingsGrant.PERMISSION) != PackageManager.PERMISSION_GRANTED) return Failure.NO_PERMISSION;
        try {
            return Settings.Global.putInt(c.getContentResolver(), SETTING, on ? 1 : 0) ? null : Failure.WRITE_FAILED;
        } catch (SecurityException e) {
            return Failure.WRITE_FAILED;
        }
    }

    /**
     * 켜짐이 바뀌면 알린다 (손·개발자 옵션·시스템 어느 쪽이든). 풀기는 {@code unregisterContentObserver}.
     *
     * @param c 아무 Context
     * @param o 바뀔 때 불릴 것 (그것을 만든 Handler 의 스레드)
     */
    public static void watch(Context c, ContentObserver o) {
        c.getContentResolver().registerContentObserver(Settings.Global.getUriFor(SETTING), false, o);
    }
}
