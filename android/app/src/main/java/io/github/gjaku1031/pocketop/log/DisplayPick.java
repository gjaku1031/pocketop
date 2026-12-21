package io.github.gjaku1031.pocketop.log;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 폰의 시스템 로그에서 모니터 연결의 줄만 고르고, 그 줄의 개인 값을 가린다 (ADR-0047). 셸 권한으로는 모든 앱의 로그가 보이므로 적힌 것만 담는다:
 * 태그가 {@link #WHOLE} 이거나, 태그가 {@link #BY_WORD} 이면서 {@link #WORDS} 의 낱말이 든 줄. 나머지는 일꾼 상주 안에서 버려 앱에도 오지 않는다.
 * 여기의 가리기는 이 로그에만 나오는 꼴(모니터의 EDID 값, 다른 앱의 이름)이다. 주소·이메일·토큰·이름은 보고의 {@code report.Redactor} 가 이어서 지운다.
 * 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
@NotShown("보고에서 값을 지운 자리")
public final class DisplayPick {
    /** 담는 줄의 상한 (끝에서부터) */
    public static final int MAX_LINES = 400;

    /** 화면을 붙이고 떼는 일만 적는 태그: 퀄컴 디스플레이 HAL, 삼성의 DP 드라이버 */
    static final Set<String> WHOLE = Set.of("SDM", "sdm", "secdp");
    /** 다른 일도 적는 태그: 낱말이 든 줄만 */
    static final Set<String> BY_WORD = Set.of("SurfaceFlinger", "HWComposer", "Scheduler", "RefreshRateSelector", "DisplayDevice", "DisplayManagerService", "DisplayModeDirector",
            "LocalDisplayAdapter", "ExternalDisplayPolicy");
    /** 모든 프로세스가 쓰는 태그: 화면 서버가 죽은 줄만 */
    private static final String CRASH_TAG = "libc";
    static final Pattern WORDS = Pattern.compile("HWCSession::|SubmitDisplayConfig|\\[ActiveConfig\\] Set mode|HWTVDRM::|num_configs|setDesiredMode: Attempted"
            + "|(?i:initial mode|pacesetter|hotplug|display device (?:added|removed))");
    private static final Pattern SERVER_DIED = Pattern.compile("Fatal signal \\d+ .*, pid \\d+ \\([^)]*(?:surfaceflinger|composer)[^)]*\\)");
    /** 밝기 줄은 쉼 없이 나와 정작 볼 줄을 밀어낸다. 제목·클립보드는 사람의 글이고, EDID 줄은 모니터의 고유값이다 */
    private static final Pattern NEVER = Pattern.compile("(?i)brightness|backlight|surface lcd|caption|title|clip(?:board|data)|edid");

    private static final String HIDDEN = Masked.HIDDEN, APP = "<app>";
    private static final Pattern PRIVATE_FILE = Pattern.compile("/(?:data|storage|sdcard|mnt)/[^\\s\"',;)\\]}]+");
    /** EDID 에서 온 묶음: deviceProductInfo={name=…, manufacturerPnpId=…}, address {port=…, model=…} */
    private static final Pattern PRODUCT = Pattern.compile("(?i)\\b(?:device)?product_?info\\b[ =:]*(?:DeviceProductInfo)?\\{(?:[^{}]|\\{[^{}]*\\})*\\}?|\\baddress ?=? ?\\{[^{}]*\\}?");
    private static final Pattern QUOTED = Pattern.compile("\"[^\"]*\"?|(?<!\\w)'[^']*'");
    /** 모니터를 가리키는 값. 이름까지 지운다: Redactor 는 일련번호·고유 번호의 이름 뒤를 줄 끝까지 지워, 뒤의 해상도와 모드가 같이 사라진다 */
    private static final Pattern MONITOR_VALUE = Pattern.compile("(?i)(?<![a-z])(?:unique_?id|serial\\w*(?: (?:no|number))?|(?:(?:display|monitor|device|model|sink|product|screen)[_ ]?)?name|manufactur\\w*|"
            + "(?:manufacturer_?)?pnp_?id|product(?:_?(?:id|code))?|model(?:_?(?:id|year))?|vendor(?:_?id)?)\\s*[=:]\\s*[^\\s,;}\\])][^,;}\\])]*");
    private static final Pattern BYTES = Pattern.compile("(?i)(?<![\\w.])(?:0x)?[0-9a-f]{2}(?:[ ,:]+(?:0x)?[0-9a-f]{2}){7,}(?!\\w)");
    private static final Pattern LONG_HEX = Pattern.compile("(?i)\\b0x[0-9a-f]{9,}\\b");
    private static final Pattern LONG_WORD = Pattern.compile("[A-Za-z0-9_+=-]{40,}");
    /** 다른 앱의 이름. {@link LogPick#others} 보다 넓다: 두 마디 이름(com.example)과 com.android 아래의 앱도 지운다 */
    private static final Pattern OTHER_APP = Pattern.compile("(?<![\\w.])(?!" + Pattern.quote(LogPick.PACKAGE) + "(?![\\w.])|android\\.hardware\\.|vendor\\.)"
            + "(?:[a-zA-Z]\\w*(?:\\.[a-zA-Z_]\\w*){2,}|(?:com|org|net|io|me|app|dev|tv|co|kr|jp|cn|de|fr|uk|eu|us|ru|in|ai|air)\\.[a-zA-Z_]\\w*)(?:/[\\w.$]+)?");

    private DisplayPick() { }

    /**
     * 상주가 띄울 logcat 의 거르개: 적힌 태그만 청한다.
     *
     * @return {@code <태그>:V …} 와 {@code *:S}
     */
    public static List<String> filter() {
        Set<String> tags = new TreeSet<>(WHOLE);
        tags.addAll(BY_WORD);
        tags.add(CRASH_TAG);
        List<String> out = new java.util.ArrayList<>();
        for (String t : tags) out.add(t + ":V");
        out.add("*:S");
        return out;
    }

    /**
     * 시스템 로그 한 줄을 고르고 가린다.
     *
     * @param line logcat {@code -v threadtime} 한 줄
     * @return 가린 줄. 담지 않을 줄이면 null
     */
    public static String pick(String line) {
        Matcher m = LogPick.LINE.matcher(line);
        if (!m.matches()) return null;
        String tag = m.group(2), text = m.group(3);
        if (NEVER.matcher(text).find()) return null;
        boolean in = WHOLE.contains(tag) || BY_WORD.contains(tag) && WORDS.matcher(text).find() || tag.equals(CRASH_TAG) && SERVER_DIED.matcher(text).find();
        return in ? line.substring(0, m.start(3)) + mask(text) : null;
    }

    /**
     * 수를 세 자리마다 끊는다. 여섯 자리 수는 보고가 페어링 코드로 보고 지우는데, 링크 속도와 픽셀 클럭(kHz)이 그 꼴이다.
     *
     * @param number 십진수 (소수점이 있을 수 있다)
     * @return {@code 497750.5} 이면 {@code 497,750.5}
     */
    public static String grouped(String number) {
        int dot = number.indexOf('.');
        StringBuilder b = new StringBuilder(number);
        for (int at = (dot < 0 ? number.length() : dot) - 3; at > 0; at -= 3) b.insert(at, ',');
        return b.toString();
    }

    /** 링크 속도와 클럭의 이름이 바로 앞에 붙은 여섯 자리 */
    private static final Pattern RATE = Pattern.compile("(?i)((?<![a-z])(?:(?:link|pixel)[_ ]?)?(?:rate|clk|clock|pclk|bandwidth)(?:_?khz)?\\s*[=:]?\\s*)(\\d{6})(?![\\w.])");

    private static String rates(String s) {
        Matcher m = RATE.matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) m.appendReplacement(out, Matcher.quoteReplacement(m.group(1) + grouped(m.group(2))));
        return m.appendTail(out).toString();
    }

    /** 이 로그에만 나오는 개인 값의 꼴 */
    static String mask(String s) {
        s = PRIVATE_FILE.matcher(s).replaceAll("<파일>");
        s = PRODUCT.matcher(s).replaceAll(HIDDEN);
        s = QUOTED.matcher(s).replaceAll(HIDDEN);
        s = MONITOR_VALUE.matcher(s).replaceAll(HIDDEN);
        s = BYTES.matcher(s).replaceAll(HIDDEN);
        s = LONG_HEX.matcher(s).replaceAll(HIDDEN);
        s = OTHER_APP.matcher(s).replaceAll(APP);
        return rates(LONG_WORD.matcher(s).replaceAll(HIDDEN));
    }
}
