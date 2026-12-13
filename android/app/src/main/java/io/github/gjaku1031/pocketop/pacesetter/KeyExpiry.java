package io.github.gjaku1031.pocketop.pacesetter;

/**
 * 페어링한 키가 7일 뒤에 풀리지 않게 하는 규칙 (#72, F-47).
 * 안드로이드는 {@code Settings.Global} {@value #SETTING} 만큼 지난 adb 키를 지운다 (ms, 값이 없으면 7일, 0 이면 지우지 않는다).
 * USB 로 붙은 키는 붙어 있는 동안 때를 새로 적지만 무선 키는 <b>페어링한 때</b>만 적혀, 매일 써도 7일이면 지워진다
 * (AOSP 13·15·16 {@code AdbDebuggingManager}). 그래서 0 을 넣는다: 개발자 옵션의 'adb 승인 시간 제한 사용 중지' 와 같은 값이다.
 * 개발자 옵션을 끄면 설정 앱이 7일로 되돌린다 ({@code AdbAuthorizationTimeoutPreferenceController}): 바뀔 때마다 다시 본다.
 * 그때 이미 7일이 지난 키는 바로 지워지므로 되돌릴 수 없고, 다음에 붙을 때 거절을 보고 다시 페어링하라고 알린다 ({@link PairingRecord}).
 * 안드로이드 클래스를 쓰지 않는다 (JVM 시험). 운영은 {@link AndroidKeyExpiry}
 */
final class KeyExpiry {
    static final String SETTING = "adb_allowed_connection_time";
    static final String NEVER = "0";

    private KeyExpiry() { }

    /**
     * 지금 0 을 넣을 때인가. 무선 디버깅을 쓰기로 했고 페어링한 폰에서만: 이 값은 폰의 다른 adb 키(사람의 컴퓨터)에도 듣는다.
     * @param granted 설정을 쓸 권한이 있다 ({@link SecureSettingsGrant})
     * @param now 지금 값 (null = 없음 = 7일)
     */
    static boolean due(boolean use, boolean paired, boolean granted, String now) { return use && paired && granted && !NEVER.equals(now); }
}
