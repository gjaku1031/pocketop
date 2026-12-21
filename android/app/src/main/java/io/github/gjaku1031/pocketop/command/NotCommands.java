package io.github.gjaku1031.pocketop.command;

import androidx.annotation.StringRes;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.List;

/**
 * 명령으로 두지 않는 일 (등급 넷째, 사용자 12-20): 폰 화면에서 사람이 할 때만 된다. 어떤 입구(게스트 명령·adb)로도,
 * 설정 키로 돌아서도 하지 못한다. 막는 자리는 셋이다.
 * <ul>
 * <li>명령의 선언: 이 일을 하는 명령은 {@link Grade#SCREEN} 으로만 둔다 ({@code developer_on}). {@code command.Commands#add} 가 어긋난 선언을 막는다.</li>
 * <li>명령줄: 여기 적은 낱말로 부르면 모르는 명령이 아니라 "폰에서 하는 일" 이라고 답한다 ({@link Exit#NOT_A_COMMAND}).</li>
 * <li>설정 열쇠: 이 일을 켜는 설정 열쇠({@link Item#setting})는 명령으로 바뀌지 않는 열쇠({@code settings.CommandLocked})다.
 *     {@code settings set}·{@code reset} 은 값과 상관없이 끝 코드 6, {@code reset-all}·설정 가져오기·백업 가져오기는 지금 값을 둔다.</li>
 * </ul>
 * 비밀값은 명령의 인자로 받지 않는다 (NoSecretToolTest): 토큰·백업 비밀번호는 명령이 폰의 입력 창을 띄우고 사람이 거기에 넣는다.
 * 안드로이드 API 를 쓰지 않는다.
 */
public final class NotCommands {
    /**
     * 명령으로 두지 않는 일 하나.
     * @param words   사람이 칠 법한 명령줄 낱말 (빈칸으로 이음). 낱말로 부를 수 없는 일이면 null
     * @param setting 이 일을 켜는 저장소 {@code pocketop} 의 설정 열쇠. 없으면 null
     */
    public record Item(String words, String setting, @StringRes int whatText, @StringRes int whereText) {
        /** @return 무엇인지 (앱의 언어) */
        public String what() { return Texts.get(whatText); }
        /** @return 폰의 어디서 하는지 (앱의 언어) */
        public String where() { return Texts.get(whereText); }
    }

    /** 개발자 옵션 켜기: 켜면 이 목록의 개발 등급이 모두 열린다 */
    public static final Item DEVELOPER = new Item("developer on", PocketopSettings.DEVELOPER, R.string.not_cmd_developer, R.string.not_cmd_developer_where);
    /** 무선 디버깅 켜기: 켜면 같은 망의 컴퓨터에 폰의 adb 문이 열린다 ({@code pacesetter.WirelessDebugging}) */
    public static final Item WIRELESS = new Item("wireless on", PocketopSettings.WIRELESS_USE, R.string.not_cmd_wireless, R.string.not_cmd_wireless_where);
    /** 비밀값 넣기: 명령은 폰의 입력 창만 띄운다 */
    public static final Item SECRET = new Item(null, null, R.string.not_cmd_secret, R.string.not_cmd_secret_where);
    /** 마이크 소리 꺼내기: 소리는 게스트 프로그램이 'Pocketop 마이크' 입력을 열어 직접 받는다 (사용자 12-06) */
    public static final Item MIC_SOUND = new Item("mic record", null, R.string.not_cmd_mic, R.string.not_cmd_mic_where);

    /** 모두, 도움말과 문서의 차례 */
    public static final List<Item> ALL = List.of(DEVELOPER, WIRELESS, SECRET, MIC_SOUND);

    private NotCommands() { }

    /**
     * @param words 명령줄 낱말들 (앞에서부터)
     * @return 그 낱말로 시작하는 명령으로 두지 않는 일. 없으면 null
     */
    public static Item match(List<String> words) {
        String line = String.join(" ", words).toLowerCase(java.util.Locale.ROOT);
        for (Item i : ALL) if (i.words != null && (line.equals(i.words) || line.startsWith(i.words + " "))) return i;
        return null;
    }

    /**
     * 명령으로 하지 못하는 일의 거절 글을 만든다.
     *
     * @param i 명령이 아닌 일
     * @return 이 일은 명령으로 하지 못한다는 한 줄과 폰에서 할 곳 (앱의 언어)
     */
    public static String why(Item i) { return Texts.get(R.string.not_cmd_refused, i.what(), i.where()); }

    /**
     * @param cli 명령줄 이름 ({@code developer on}). null 이면 이름 없이
     * @return 그 명령이 폰 화면에서만 된다는 한 줄. 목록에 있는 일이면 그 일의 글
     */
    public static String why(String cli) {
        Item i = cli == null ? null : match(List.of(cli.split(" ")));
        return i != null ? why(i) : Texts.get(R.string.not_cmd_screen_only, cli == null ? "" : cli);
    }

    /**
     * @param key 저장소 {@code pocketop} 의 설정 열쇠
     * @return 그 열쇠가 켜는 명령으로 두지 않는 일. 없으면 null
     */
    public static Item forSetting(String key) {
        for (Item i : ALL) if (key.equals(i.setting())) return i;
        return null;
    }
}
