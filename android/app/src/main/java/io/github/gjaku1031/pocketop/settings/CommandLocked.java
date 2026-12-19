package io.github.gjaku1031.pocketop.settings;

import java.util.Map;
import java.util.Set;

/**
 * 명령으로 바뀌지 않는 열쇠 (ADR-0070 "명령 없음"): 사람이 폰 화면에서만 바꾸는 설정 값.
 * 명령줄·adb·MCP 에서 온 일은 어느 길로도 이 값을 바꾸지 못한다:
 * {@code settings set}·{@code reset}(끝 코드 6), {@code reset-all}·설정 가져오기·백업 가져오기(지금 값 그대로 둔다).
 * 폰 화면에서 사람이 한 가져오기·복원은 그대로 바꾼다.
 * <ul>
 * <li>개발자 옵션: 켜면 개발자 옵션 등급의 명령이 모두 열린다.</li>
 * <li>무선 디버깅 쓰기: 켜면 같은 망에 adb 문이 열린다.</li>
 * </ul>
 * 비밀값(업데이트 토큰)은 따로 둔 저장소 {@code pocketop-update} 에 있어 설정 파일({@link SettingsFile#STORES})과 백업 어디에도 들지 않는다.
 * 명령이 없는 일을 새 설정 열쇠로 더하면 여기에도 넣는다: {@code command.NotCommands} 의 열쇠와 이 목록이 같은지 시험이 본다 (NotCommandsTest).
 * 안드로이드 API 를 쓰지 않는다.
 */
public final class CommandLocked {
    /** 저장소 {@code pocketop} 의 잠긴 열쇠들 */
    public static final Set<String> POCKETOP = Set.of(PocketopSettings.DEVELOPER, PocketopSettings.WIRELESS_USE);

    private CommandLocked() { }

    /**
     * @param store 저장소 이름 (SharedPreferences)
     * @param key   열쇠
     * @return 명령으로 바뀌지 않는 열쇠인가
     */
    public static boolean locked(String store, String key) { return "pocketop".equals(store) && POCKETOP.contains(key); }

    /**
     * 넣으려는 값 묶음에서 잠긴 열쇠를 지금 값으로 바꾼다 (지금 값이 없으면 넣지 않는다).
     * @param store    저장소 이름
     * @param incoming 넣으려는 값 (바꾼다)
     * @param now      지금 저장소의 값
     */
    public static void keepNow(String store, Map<String, Object> incoming, Map<String, ?> now) {
        if (!"pocketop".equals(store)) return;
        for (String k : POCKETOP) {
            incoming.remove(k);
            if (now.containsKey(k)) incoming.put(k, now.get(k));
        }
    }
}
