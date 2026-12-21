package io.github.gjaku1031.pocketop.pacesetter;

import android.content.Context;
import android.content.pm.PackageManager;
import android.provider.Settings;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 이 폰의 무선 디버깅 켜짐 ({@code Settings.Global adb_wifi_enabled}, 숨은 이름). 읽기·관찰·쓰기를 모두 여기서 한다:
 * 기준 화면({@code MonitorPacesetter}·{@code PhoneShell})·연결 순간 경주({@code ConnectRace})는 읽고 지켜보고,
 * 설정의 무선 디버깅 타일이 뒤집고, 종료 타일이 끈다.
 * 켜짐은 셋이다 ({@link Known}): 안드로이드 17 은 이 값을 앱에 가릴 수 있어 {@link DebugFlags} 가 가른다 (ADR-0076).
 * 쓰려면 {@code WRITE_SECURE_SETTINGS} 가 있어야 한다: 개발 권한이라 Pocketop 이 셸 길로 {@code pm grant} 해 둔다 ({@link SecureSettingsGrant}).
 * Pocketop 이 스스로 켜는 것은 폰을 다시 켠 뒤 한 번이다 ({@link WirelessReturn}). 명령으로는 두지 않는다: 켜면 같은 망의 컴퓨터에 폰의 adb 문이 열리므로
 * 에이전트는 켜 달라고 알리기만 한다 ({@code pacesetter_wireless_remind})
 */
public final class WirelessDebugging {
    public static final String SETTING = DebugFlag.WIRELESS.setting;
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
     * 지금 켜져 있는지 아는 만큼. 모름을 어느 쪽으로 볼지는 부르는 쪽이 정한다: 붙어 보는 일은 {@link DebugFlags#mayReach}, 사람에게 말하는 글은 모른다고.
     *
     * @param c 아무 Context
     * @return 켜짐·꺼짐·모름 ({@link DebugFlags#known})
     */
    public static Known known(Context c) { return DebugFlags.of(c).known(DebugFlag.WIRELESS); }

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
            if (!Settings.Global.putInt(c.getContentResolver(), SETTING, on ? 1 : 0)) return Failure.WRITE_FAILED;
            DebugFlags.of(c).expectChange();
            return null;
        } catch (SecurityException e) {
            return Failure.WRITE_FAILED;
        }
    }

    /**
     * 켜짐이 바뀌면 알린다 (손·개발자 옵션·시스템 어느 쪽이든).
     *
     * @param c 아무 Context
     * @param r 바뀔 때 불릴 것 (메인 스레드, {@link DebugFlags#watch})
     */
    public static void watch(Context c, Runnable r) { DebugFlags.of(c).watch(DebugFlag.WIRELESS, r); }

    /**
     * {@link #watch} 로 단 것을 뗀다.
     *
     * @param c 아무 Context
     * @param r 단 것과 같은 객체
     */
    public static void unwatch(Context c, Runnable r) { DebugFlags.of(c).unwatch(DebugFlag.WIRELESS, r); }
}
