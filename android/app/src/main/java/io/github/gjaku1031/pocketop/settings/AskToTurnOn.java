package io.github.gjaku1031.pocketop.settings;

import java.util.Map;
import java.util.Set;

/**
 * 켜려면 폰 허용이 필요한 열쇠: 명령줄·adb 에서 켜는 것은 폰의 허용 창(지문·화면 잠금)을 지나야 하는 설정 값.
 * {@link CommandLocked}("명령으로 바뀌지 않는 열쇠")보다 한 칸 느슨하다: 끄는 것과 폰 화면에서 사람이 켜는 것은 그대로 된다.
 * <ul>
 * <li>입력 상주({@link PocketopSettings#SHELL_INPUT}): 켜면 셸 uid 상주가 폰 전체의 바깥 키보드·마우스를 읽어 앱에 넘긴다 (다른 앱에 친 글까지).</li>
 * </ul>
 * 길마다 지키는 꼴:
 * <ul>
 * <li>{@code settings set}: 켜는 값이면 개발자 옵션에 더해 폰 허용을 받는다 ({@code command.SettingsCommands}).</li>
 * <li>{@code settings reset}·{@code reset-all}: 기본값이 끔이라 켜지지 않는다 ({@link #ON} 이 기본값이면 안 된다: AskToTurnOnTest).</li>
 * <li>설정 가져오기·백업 가져오기: 명령으로 시작했으면 켜는 값은 넣지 않고 지금 값을 둔다 ({@link #held}·{@link #keepNow}). 끄는 값은 넣는다.</li>
 * </ul>
 * 안드로이드 API 를 쓰지 않는다.
 */
public final class AskToTurnOn {
    /** 저장소 {@code pocketop} 의 열쇠들. 더하면 허용 창의 경고 글({@code R.string.set_ask_turn_on}, 입력 상주의 뜻)도 열쇠에 맞게 고친다 */
    public static final Set<String> POCKETOP = Set.of(PocketopSettings.SHELL_INPUT);
    /** 켜짐의 값 */
    public static final String ON = "on";

    private AskToTurnOn() { }

    /**
     * @param store 저장소 이름 (SharedPreferences)
     * @param key   열쇠
     * @return 켜려면 폰 허용이 필요한 열쇠인가
     */
    public static boolean listed(String store, String key) { return "pocketop".equals(store) && POCKETOP.contains(key); }

    /**
     * @param store 저장소 이름
     * @param key   열쇠
     * @param value 넣으려는 값 (null 이면 기본값)
     * @return 이 열쇠를 켜짐으로 두려는가
     */
    public static boolean turnsOn(String store, String key, Object value) { return listed(store, key) && ON.equals(value); }

    /**
     * 명령으로 시작한 가져오기·복원에서 이 값을 넣지 않고 지금 값을 둘지.
     * @param store    저장소 이름
     * @param key      열쇠
     * @param incoming 넣으려는 값
     * @param now      지금 저장소의 값
     * @return 켜지 않은 것을 켜려 하면 true
     */
    public static boolean held(String store, String key, Object incoming, Map<String, ?> now) {
        return turnsOn(store, key, incoming) && !ON.equals(now.get(key));
    }

    /**
     * 넣으려는 값 묶음에서 켜지 않은 것을 켜려는 열쇠를 지금 값으로 바꾼다 (지금 값이 없으면 넣지 않는다 = 기본값 끔).
     * @param store    저장소 이름
     * @param incoming 넣으려는 값 (바꾼다)
     * @param now      지금 저장소의 값
     */
    public static void keepNow(String store, Map<String, Object> incoming, Map<String, ?> now) {
        if (!"pocketop".equals(store)) return;
        for (String k : POCKETOP) {
            if (!held(store, k, incoming.get(k), now)) continue;
            incoming.remove(k);
            if (now.containsKey(k)) incoming.put(k, now.get(k));
        }
    }
}
