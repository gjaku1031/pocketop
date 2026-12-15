package io.github.gjaku1031.pocketop.pacesetter;

/**
 * 종료 타일(#496)이 무선 디버깅을 끄려면 {@code Settings.Global adb_wifi_enabled} 를 써야 하고, 그러려면 {@code WRITE_SECURE_SETTINGS} 가 있어야 한다.
 * 개발 권한이라 설치로는 받지 못해 Pocketop 의 셸 길({@link PhoneCommand}: 게스트 adb → 이 폰의 무선 디버깅, ADR-0025)로 {@code pm grant} 한다 (#497 에서 옮김).
 * 여기는 언제 보낼지만 정한다: 무선 디버깅이 켜져 있고(셸 길이 있다) 권한이 없을 때, 셸에서 한 번 돈 뒤로는 이 프로세스에서 다시 보내지 않는다
 * (pm 이 거절해도 되풀이하지 않는다). 셸에 붙지 못해 돌지 않았으면 다음 때(무선 디버깅 켜짐 등)에 다시 본다.
 * 부르는 곳은 연결 순간 경주의 셸 길과 같은 때다 ({@code ConnectRace}: Pocketop 시작·무선 디버깅 켜짐). 안드로이드 클래스를 쓰지 않는다 (JVM 시험).
 */
public final class SecureSettingsGrant {
    public static final String PERMISSION = "android.permission.WRITE_SECURE_SETTINGS";

    /** 셸에서 pm grant 가 한 번 돌았다 */
    private boolean ran;

    /** 지금 보낼 때인가 */
    public synchronized boolean due(boolean wireless, boolean granted) { return wireless && !granted && !ran; }

    /** 셸에서 명령이 돌았다 (결과와 상관없이) */
    public synchronized void ran() { ran = true; }

    /** 셸에 보낼 명령 */
    public static String command(String pkg) { return "pm grant " + pkg + " " + PERMISSION; }
}
