package io.github.gjaku1031.pocketop.settings;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 켜려면 폰 허용이 필요한 열쇠: 명령줄·adb 에서 켜는 것은 폰의 허용 창(지문·화면 잠금)을 지나야 하는 설정 값.
 * {@link CommandLocked}("명령으로 바뀌지 않는 열쇠")보다 한 칸 느슨하다: 끄는 것과 폰 화면에서 사람이 켜는 것은 그대로 된다.
 * 열쇠마다 "끈 값" 하나를 두고, 그 밖의 모든 값(값 없음이면 기본값)을 켜짐으로 본다 (카메라·마이크는 켜짐 값이 여럿이고 기본값이 켜짐이다).
 * <ul>
 * <li>입력 상주({@link PocketopSettings#SHELL_INPUT}, 끈 값 off·기본 끔): 켜면 셸 uid 상주가 폰 전체의 바깥 키보드·마우스를 읽어 앱에 넘긴다 (다른 앱에 친 글까지).
 *     켜는 명령은 {@code settings set shellInput on} (폰 허용).</li>
 * <li>카메라({@link PocketopSettings#CAMERA_FACING}, 끈 값 off·기본 front)·마이크({@link PocketopSettings#MIC_DEVICE}, 끈 값 mute·기본 builtin):
 *     켜 두면 우분투의 어떤 프로그램이든 열어 찍고 녹음한다. 켜는 명령은 {@code camera on}·{@code mic on} (폰 허용, 서버에서 안 됨)이고, {@code settings set} 으로는 켜지 않는다.</li>
 * <li>우분투에서 폰 파일 쓰기({@link PocketopSettings#PHONE_FILES}, 끈 값 off·기본 끔): 켜 두면 우분투의 모든 프로그램이 폰의 파일을 읽고 지운다.
 *     켜는 명령은 {@code phone-files on} (폰 허용 + 안드로이드 권한, 서버에서 안 됨).</li>
 * </ul>
 * 규칙: <b>명령으로 시작한 어떤 길도 꺼진 것을 켜지 않는다.</b> 길마다:
 * <ul>
 * <li>{@code settings set}: 켜는 값이면 입력 상주는 폰 허용을 받고, 켜는 명령이 따로 있는 열쇠는 그 명령으로 안내하며 거절한다 ({@code command.SettingsCommands}).</li>
 * <li>{@code settings reset}·{@code reset-all}: 기본값이 켜짐인 열쇠가 꺼져 있으면 지금 값 그대로 두고 답에 적는다 ({@link #held}).</li>
 * <li>설정 가져오기·백업 가져오기: 명령으로 시작했으면 꺼진 것을 켜는 값도, 열쇠가 빠져 기본값(켜짐)이 되는 것도 지금 값을 둔다 ({@link #held}·{@link #keepNow}). 끄는 값은 넣는다.</li>
 * </ul>
 * 안드로이드 API 를 쓰지 않는다.
 */
public final class AskToTurnOn {
    /**
     * 열쇠 하나의 규칙.
     * @param off       끈 값 (이것만 꺼짐, 그 밖의 값은 켜짐)
     * @param def       값이 없을 때의 값 ({@code PocketopSettings} 의 기본값과 같아야 한다: AskToTurnOnTest)
     * @param onCommand 켜는 명령이 따로 있으면 그 명령줄 ({@code settings set} 은 그리로 안내하고 거절한다), {@code settings set} 이 폰 허용으로 켜면 null
     */
    public record Rule(String off, String def, String onCommand) {
        /** @return 값이 없으면 켜짐인가 (되돌리기·가져오기의 지우기가 켜는 길이 된다) */
        public boolean onByDefault() { return !off.equals(def); }
    }

    /** 저장소 {@code pocketop} 의 열쇠와 규칙. 더하면 허용 창의 경고 글({@code R.string.set_ask_turn_on}, 입력 상주의 뜻)도 열쇠에 맞게 고친다 */
    public static final Map<String, Rule> RULES = Map.of(
            PocketopSettings.SHELL_INPUT, new Rule("off", "off", null),
            PocketopSettings.CAMERA_FACING, new Rule("off", "front", "pocketop camera on"),
            PocketopSettings.MIC_DEVICE, new Rule("mute", "builtin", "pocketop mic on"),
            PocketopSettings.PHONE_FILES, new Rule("off", "off", "pocketop phone-files on"));
    /** 저장소 {@code pocketop} 의 열쇠들 */
    public static final Set<String> POCKETOP = RULES.keySet();
    /** 입력 상주의 켜짐 값 */
    public static final String ON = "on";

    private AskToTurnOn() { }

    /**
     * @param store 저장소 이름 (SharedPreferences)
     * @param key   열쇠
     * @return 켜려면 폰 허용이 필요한 열쇠인가
     */
    public static boolean listed(String store, String key) { return "pocketop".equals(store) && RULES.containsKey(key); }

    /**
     * @param key 열쇠
     * @return 그 열쇠의 규칙, 목록에 없으면 null
     */
    public static Rule rule(String key) { return RULES.get(key); }

    /**
     * @param store 저장소 이름
     * @param key   열쇠
     * @param value 넣으려는 값 (null 이면 기본값)
     * @return 이 열쇠를 켜짐으로 두려는가
     */
    public static boolean turnsOn(String store, String key, Object value) {
        if (!listed(store, key)) return false;
        Rule r = RULES.get(key);
        return !r.off.equals(value == null ? r.def : String.valueOf(value));
    }

    /**
     * 명령으로 시작한 가져오기·복원·되돌리기에서 이 값을 넣지 않고 지금 값을 둘지.
     * @param store    저장소 이름
     * @param key      열쇠
     * @param incoming 넣으려는 값 (null 이면 열쇠를 지운다 = 기본값)
     * @param now      지금 저장소의 값
     * @return 꺼진 것을 켜려 하면 true
     */
    public static boolean held(String store, String key, Object incoming, Map<String, ?> now) {
        return turnsOn(store, key, incoming) && !turnsOn(store, key, now.get(key));
    }

    /**
     * 넣으려는 값 묶음에서 꺼진 것을 켜려는 열쇠(빠져서 기본값이 켜짐이 되는 것 포함)를 지금 값으로 바꾼다.
     * @param store    저장소 이름
     * @param incoming 넣으려는 값 (바꾼다)
     * @param now      지금 저장소의 값
     * @return 지금 값으로 둔 열쇠들 (답에 "이 열쇠는 그대로 둠" 으로 적는다)
     */
    public static List<String> keepNow(String store, Map<String, Object> incoming, Map<String, ?> now) {
        List<String> kept = new java.util.ArrayList<>();
        if (!"pocketop".equals(store)) return kept;
        for (String k : new java.util.TreeSet<>(POCKETOP)) {
            if (!held(store, k, incoming.get(k), now)) continue;
            incoming.remove(k);
            if (now.containsKey(k)) incoming.put(k, now.get(k));
            kept.add(k);
        }
        return kept;
    }
}
