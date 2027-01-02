package io.github.gjaku1031.pocketop.settings;

import java.util.Set;

/**
 * 원격 통로(서버)에서 {@code settings set}·{@code settings reset} 으로 바꾸지 못하는 열쇠 (docs/REMOTE.md). 서버에서 열쇠를 거르는 곳은 여기 하나다.
 * <ul>
 * <li>{@link CommandLocked}: 어떤 명령으로도 안 바뀌는 열쇠 (서버에서도 같은 끝 6).</li>
 * <li>{@link AskToTurnOn}: 켜려면 폰 허용이 필요한 열쇠. 서버에서는 폰에 허용 창을 띄우지 않으므로 거절한다.</li>
 * <li>{@link #OWN}: 그 밖에 서버가 바꾸면 사람을 꾀거나 세션 밖까지 남는 열쇠. 판단이 서지 않는 열쇠도 여기 (거절 쪽).</li>
 * </ul>
 * 안드로이드 API 를 쓰지 않는다.
 */
public final class ServerLocked {
    /**
     * 위 둘 밖에서 서버가 바꾸지 못하는 열쇠:
     * 업데이트 채널(개발판을 '업데이트' 로 보이게 한다), 자동 시작(폰을 켤 때의 동작으로 세션 밖까지 남는다),
     * 언어(화면이 다시 그려지고 허용 창을 낯선 말로 읽게 한다), 기준 화면(무선 디버깅을 쓰는 기능을 켜고 끈다), 모니터 주사율(모드가 바뀌며 화면이 깜빡인다),
     * 무선 디버깅 스스로 끄기(폰의 무선 디버깅을 끄고 켠다), 폰 화면 저절로 끄기(잠기지 않은 폰의 화면을 끄는 일이 세션 밖까지 남는다),
     * 영상 하드웨어 해독(켜면 폰이 부품을 받아 깔고 끄면 지운다), 영상을 칩으로 만들기(다음 데스크톱부터의 동작으로 세션 밖까지 남는다).
     */
    public static final Set<String> OWN = Set.of(PocketopSettings.UPDATE_CHANNEL, PocketopSettings.AUTO_START, PocketopSettings.LANGUAGE,
            PocketopSettings.PACESETTER, PocketopSettings.MONITOR_HZ, PocketopSettings.WIRELESS_AUTO_OFF, PocketopSettings.PHONE_SCREEN_OFF, PocketopSettings.VIDEO_DECODE,
            PocketopSettings.VIDEO_ENCODE);

    private ServerLocked() { }

    /**
     * @param key 저장소 {@code pocketop} 의 열쇠
     * @return 서버에서 바꾸지 못하는가
     */
    public static boolean locked(String key) {
        return CommandLocked.POCKETOP.contains(key) || AskToTurnOn.POCKETOP.contains(key) || OWN.contains(key);
    }
}
