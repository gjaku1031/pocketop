package io.github.gjaku1031.pocketop.log;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 로그에 개인 값을 적을 때 두르는 표시. 폰의 로그에는 값이 남고, 폰을 떠날 글에서는 표시째 지운다.
 * 꼴로 알아볼 수 없는 값(이어폰·키보드의 이름, 사람이 친 명령)에 쓴다. 안드로이드 API 를 쓰지 않는다.
 */
public final class Masked {
    private static final char OPEN = '⟦', CLOSE = '⟧';
    /** 닫는 표시가 없으면(logcat 이 긴 줄을 자름) 줄 끝까지 */
    private static final Pattern MARKED = Pattern.compile(OPEN + "[^" + CLOSE + "]*(?:" + CLOSE + "|$)");
    @NotShown("로그의 비밀 값 자리")
    public static final String HIDDEN = "<가림>";

    private Masked() { }

    /**
     * 개인 값을 로그에 적을 꼴로 두른다: {@code ⟦값⟧}.
     *
     * @param v 개인 값 (null 이면 "null"). 줄바꿈과 값 안의 표시는 뺀다: 값이 표시 밖으로 새지 않게
     * @return 두른 글. 로그 줄에 그대로 이어 붙인다
     */
    public static String of(Object v) {
        return OPEN + String.valueOf(v).replace(OPEN, ' ').replace(CLOSE, ' ').replace('\n', ' ').replace('\r', ' ') + CLOSE;
    }

    /** 그 줄에 두른 값들. 잘려서 닫히지 않은 것은 뺀다 */
    static List<String> in(String line) {
        List<String> out = new ArrayList<>();
        Matcher m = MARKED.matcher(line);
        while (m.find()) if (m.group().charAt(m.group().length() - 1) == CLOSE) out.add(m.group().substring(1, m.group().length() - 1));
        return out;
    }

    /**
     * 두른 값을 표시째 {@code <가림>} 으로 바꾼다. 잘려서 닫히지 않은 값은 줄 끝까지 지운다.
     *
     * @param line 로그 한 줄
     * @return 지운 줄
     */
    public static String hide(String line) { return MARKED.matcher(line).replaceAll(HIDDEN); }
}
