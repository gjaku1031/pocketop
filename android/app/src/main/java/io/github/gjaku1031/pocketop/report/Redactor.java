package io.github.gjaku1031.pocketop.report;

import io.github.gjaku1031.pocketop.log.Masked;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 폰을 떠날 글에서 개인 값을 지운다 (결정 75, ADR-0047). 보고의 모든 줄이 여기를 지난다.
 * 세 겹이다: 로그를 적을 때 두른 값({@link Masked}), 이 폰이 아는 값(기기·PC·머신의 이름), 값의 꼴.
 * 애매하면 지운다: 줄 하나를 못 쓰게 되는 것이 값 하나가 새는 것보다 낫다. 무엇을 지우는지는 RedactorTest 가 정한다.
 */
@NotShown("보고에서 비밀 값을 지운 자리")
public final class Redactor {
    private static final String HIDDEN = Masked.HIDDEN, ADDRESS = "<주소>", FILE = "<파일>";

    /**
     * 이 낱말이 든 이름 뒤의 값은 줄 끝까지 지운다: 비밀번호에는 빈칸이 들 수 있다.
     * 맨 앞의 보기는 낱말의 처음에서만 찾게 한다: 이름의 앞머리가 같은 글자 무리라 맞는 자리는 그대로고, 긴 낱말의 글자마다 다시 훑지 않는다
     */
    static final Pattern SECRET_VALUE = Pattern.compile("(?i)(?<![\\w.-])([\\w.-]*(?:passw(?:or)?d|passphrase|token|secret|api[_-]?key|access[_-]?key|private[_-]?key|"
            + "authorization|cookie|credential|serial(?:[_-]?(?:no|number))?|android[_-]?id|unique[_-]?id|ssid|\\bpsk|\\bpin|\\botp|(?:pair(?:ing)?|auth|verification)[ _-]?code)"
            + "[\\w-]*[\"']?\\s*(?:[=:]|\\bis\\b))\\s*\\S.*");
    /** 명령줄의 깃발과 HTTP 의 자격 */
    private static final Pattern SECRET_FLAG = Pattern.compile("(?i)(--?(?:password|passphrase|token|secret|pin|api-key|key)|\\bbearer|\\bbasic)\\s+\\S.*");
    /** 우리 로그와 화면 글의 말. 조사가 붙는다 */
    private static final Pattern SECRET_KOREAN = Pattern.compile("(페어링 코드|인증 번호|비밀번호|암호|토큰|일련번호|핀 번호|PIN)([은는이가을를]?\\s*[:=]?\\s*)[A-Za-z0-9][^\\s,)]*");
    /** adb pair 127.0.0.1:37000 123456 */
    private static final Pattern PAIR = Pattern.compile("(?i)(\\bpair)\\s+\\S*\\d.*");
    /** 여섯 자리 숫자는 페어링 코드의 꼴이다. 단위가 붙은 크기와 소수의 뒷자리는 둔다 */
    private static final Pattern SIX_DIGITS = Pattern.compile("(?<![\\w.:#-])\\d{6}(?![\\d.:-])(?!\\s?(?:[kmg]?i?b|[mun]s|bytes|바이트)\\b)", Pattern.CASE_INSENSITIVE);

    private static final Pattern KNOWN_TOKEN = Pattern.compile("github_pat_\\w+|\\bgh[pousr]_\\w+|\\b(?:tskey|sk|pk|xox[a-z]|glpat)-[\\w-]{8,}|\\bAKIA[A-Z0-9]{12,}|\\beyJ[\\w-]+(?:\\.[\\w-]*)*");
    private static final Pattern UUID = Pattern.compile("(?i)(?<![\\w])[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}(?![\\w])");
    private static final Pattern HEX = Pattern.compile("(?i)(?<![\\w])(?=[0-9a-f]*[a-f])(?=[0-9a-f]*\\d)[0-9a-f]{20,}(?![\\w])");
    /** 대문자·소문자·숫자가 다 든 긴 글: 키와 인증서의 꼴 */
    private static final Pattern BLOB = Pattern.compile("(?<![A-Za-z0-9+_-])(?=[A-Za-z0-9+_-]*[a-z])(?=[A-Za-z0-9+_-]*[A-Z])(?=[A-Za-z0-9+_-]*\\d)[A-Za-z0-9+_-]{24,}=*");
    private static final Pattern KEY_BLOCK = Pattern.compile("-----BEGIN .*|\\b(?:ssh-(?:rsa|ed25519|dss)|ecdsa-sha2-\\S+)\\s+\\S+.*");
    /** 무선 디버깅의 mDNS 이름에는 폰의 일련번호가 든다 (adb-일련번호-임의) */
    private static final Pattern ADB_NAME = Pattern.compile("\\badb-[A-Za-z0-9]+(?:-[A-Za-z0-9]+)?");
    /** 삼성의 일련번호 */
    private static final Pattern SAMSUNG_SERIAL = Pattern.compile("\\bR(?=[0-9A-Z]*\\d)[0-9A-Z]{10}\\b");

    /**
     * SurfaceFlinger 의 화면 번호 (64비트 10진). 모니터의 모델에서 나온 값이라 그 모니터에 붙어 다닌다. 로그의 시각(부팅 뒤 나노초)은 16자리 아래다
     */
    private static final Pattern DISPLAY_ID = Pattern.compile("(?<![\\w.])\\d{17,20}(?!\\w|\\.\\d)");

    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[A-Za-z][\\w.-]*");
    private static final Pattern PHONE = Pattern.compile("(?<![\\w.])(?:\\+\\d{1,3}[ -]?\\d{1,2}|01\\d)[ -]?\\d{3,4}[ -]?\\d{4}(?!\\d)");
    private static final Pattern URL = Pattern.compile("(?i)\\b([a-z][a-z0-9+.-]*://)([^\\s\"'<>/?#]+)([^\\s\"'<>]*)");
    private static final Pattern IPV4 = Pattern.compile("(?<![\\w.])(?!127\\.0\\.0\\.1|0\\.0\\.0\\.0)\\d{1,3}(?:\\.\\d{1,3}){3}(?![\\w]|\\.\\d)");
    /** 콜론이 셋 이상이거나 '::' 가 든 것. MAC 주소도 걸린다. 시각(12:34:56)은 걸리지 않는다 */
    private static final Pattern IPV6 = Pattern.compile("(?<![\\w:.])(?:[0-9A-Fa-f]{1,4}(?::[0-9A-Fa-f]{0,4}){3,7}|[0-9A-Fa-f]{0,4}::[0-9A-Fa-f:]*)(?:%[\\w.-]+)?(?![\\w])");
    private static final Pattern MAC = Pattern.compile("(?i)(?<![\\w-])[0-9a-f]{2}(?:-[0-9a-f]{2}){5}(?![\\w-])");
    /** 호스트 이름. 앞이 com·org 같은 것은 패키지 이름이라 둔다 */
    private static final Pattern HOST = Pattern.compile("(?i)(?<![\\w./@-])(?!(?:com|org|net|io|dev|android|androidx|java|javax|kotlin|vendor)\\.)(?:[a-z0-9_-]+\\.)+"
            + "(?:com|net|org|io|dev|app|cloud|me|ai|co|kr|jp|cn|uk|de|fr|eu|us|info|biz|xyz|gg|tv|local|lan|home|internal|intranet|localdomain|arpa|test|example)(?::\\d+)?(?![\\w-]|\\.\\w)");
    /** 우분투를 깔 때 쓰는 공개 주소. 어디서 막혔는지 보이게 둔다 */
    private static final Set<String> PUBLIC = Set.of("ports.ubuntu.com", "archive.ubuntu.com", "cdimage.ubuntu.com", "dl.google.com", "github.com", "api.github.com");

    /** 홈과 저장소 아래의 파일은 이름부터 개인 것이다. 이름에 빈칸이 들 수 있어 따옴표나 줄 끝까지 지운다 */
    private static final Pattern USER_FILE = Pattern.compile("((?:/home/[^/\\s\"']+|/root|/storage/emulated/\\d+|/storage/[\\w-]+|/sdcard|/mnt/media_rw|/mnt/phone|(?<![\\w/])~)/)[^\"'\\n]+");
    private static final Pattern KEY = Pattern.compile("KEYCODE_\\w+|(?i:(?:key|scan)[ _]?code|keysym)\\s*[=: ]\\s*\\w+");

    /** 예외의 글에는 읽던 값이 그대로 들 수 있다. 종류와 errno 만 남긴다 */
    private static final Pattern EXCEPTION = Pattern.compile("((?:[a-zA-Z_$][\\w$]*\\.)+[\\w$]*(?:Exception|Error|Throwable|Failure))(: )(.+)");
    /** 글을 런타임이 짓는 예외: 우리 클래스와 메서드의 이름만 든다 */
    private static final Pattern RUNTIME_WORDS = Pattern.compile(".*\\.(?:NullPointerException|ClassCastException|(?:Array)?IndexOutOfBoundsException|StackOverflowError|"
            + "OutOfMemoryError|UnsatisfiedLinkError|NoSuchMethodError|NoClassDefFoundError|AbstractMethodError|DeadObjectException)");
    private static final Pattern ERRNO = Pattern.compile("\\bE[A-Z]{3,14}\\b");

    /**
     * 네이티브 스택의 한 줄과 그 끝의 빌드 번호. 빌드 번호는 공개된 파일의 지문이라 개인 값이 아닌데, 앞이 여섯 숫자면 페어링 코드로, 길면 열쇠로 보였다.
     * 줄 전체가 이 꼴일 때만 알아보고, 앞 열여섯 자만 남긴다. 줄의 나머지는 다른 줄과 똑같이 가린다
     */
    private static final Pattern FRAME_BUILD = Pattern.compile("((?:^|^\\d\\d-\\d\\d .* F DEBUG\\s*: )\\s*#\\d{2,3} pc [0-9a-f]{8,16}  ?\\S.*) \\(BuildId: ([0-9a-f]{16})[0-9a-f]{0,24}\\)");

    private final Pattern known;
    private final Collection<String> names;
    private final boolean complete;

    /**
     * 이름을 다 모은 것으로 치는 걸러 내기를 만든다.
     *
     * @param known 이 폰이 아는 개인 값
     */
    public Redactor(Collection<String> known) { this(known, true); }

    /**
     * @param known    이 폰이 아는 개인 값 (기기·PC·머신의 이름과 주소, 저장된 토큰). 두 글자 이하와 흔한 말은 건너뛴다({@link #nobody}):
     *                 다른 글이 깨진다
     * @param complete 아는 값을 다 모았다. 아니면 보고는 로그를 뺀다 ({@link KnownNames})
     */
    Redactor(Collection<String> known, boolean complete) {
        this.names = known;
        this.complete = complete;
        // 긴 것부터: 이름이 다른 이름의 일부일 수 있다
        Set<String> words = new TreeSet<>((a, b) -> a.length() != b.length() ? b.length() - a.length() : a.compareTo(b));
        for (String k : known) {
            String w = k == null ? "" : k.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
            if (!nobody(w)) words.add(w);
        }
        StringBuilder any = new StringBuilder();
        for (String w : words) any.append(any.length() == 0 ? "" : "|").append(Pattern.quote(w).replace(" ", "\\E\\s+\\Q"));
        // 한글 조사가 바로 붙는다("집컴퓨터에"): 영문·숫자가 이어질 때만 다른 낱말로 본다
        // 기계 이름 뒤의 도메인까지 지운다: 이름만 지우면 뒤의 호스트 규칙이 "<가림>.도메인" 을 알아보지 못한다
        this.known = words.isEmpty() ? null : Pattern.compile("(?<![A-Za-z0-9])(?:" + any + ")(?![A-Za-z0-9])(?:\\.[A-Za-z0-9-]+)*", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    /** 아무도 가리키지 않는 이름 */
    private static final Set<String> COMMON = Set.of("root", "ubuntu", "user", "host", "localhost", "127.0.0.1", "0.0.0.0", "desktop", "pocketop", "git", "github.com");
    /** 기기의 종류를 부르는 말. 이런 말로만 된 이름("HDMI 화면", "USB Keyboard")은 누구의 것도 아니고, 지우면 로그의 같은 말이 다 사라진다 */
    private static final Set<String> KINDS = Set.of("monitor", "display", "screen", "tv", "hdmi", "dp", "displayport", "usb", "type", "c", "bluetooth", "bt", "ble", "wireless", "wired",
            "external", "internal", "built", "in", "virtual", "default", "generic", "unknown", "null", "keyboard", "mouse", "touchpad", "trackpad", "gamepad", "controller", "receiver", "dongle",
            "hub", "dock", "consumer", "system", "control", "audio", "sound", "speaker", "speakers", "headphone", "headphones", "headset", "earphone", "earphones", "earbuds", "mic", "microphone",
            "camera", "webcam", "pnp", "hid", "device", "phone", "android", "pc", "computer", "server", "linux",
            "모니터", "화면", "디스플레이", "내장", "외부", "무선", "유선", "블루투스", "키보드", "마우스", "스피커", "이어폰", "헤드폰", "헤드셋", "마이크", "카메라", "기기", "장치", "폰", "컴퓨터");

    /** 지우지 않는 이름: 두 글자 이하(다른 글이 깨진다), 아무도 가리키지 않는 이름, 종류의 말과 숫자로만 된 이름 */
    private static boolean nobody(String name) {
        if (name.length() <= 2 || COMMON.contains(name)) return true;
        boolean kind = false;
        for (String w : name.split("[\\s_()/-]+")) {
            if (KINDS.contains(w)) kind = true;
            else if (!w.matches("[\\d.]*")) return false;
        }
        return kind;   // 숫자뿐인 것은 주소일 수 있다
    }

    /** 이 폰이 아는 이름을 다 알고 거른다. 아니면 로그에 이름이 남을 수 있다 */
    boolean complete() { return complete; }

    /** 이 이름들도 지운다 */
    Redactor and(Collection<String> more) {
        if (more.isEmpty()) return this;
        Collection<String> all = new ArrayList<>(names);
        all.addAll(more);
        return new Redactor(all, complete);
    }

    /**
     * 한 줄
     *
     * @param line 가릴 줄 (NUL 은 지운다)
     * @return 개인 값을 가린 줄
     */
    public String clean(String line) {
        String s = Masked.hide(line.replace("\u0000", ""));
        if (known != null) s = known.matcher(s).replaceAll(HIDDEN);
        Matcher frame = FRAME_BUILD.matcher(s);
        return frame.matches() ? shapes(frame.group(1)) + " (BuildId: " + frame.group(2) + ")" : shapes(s);
    }

    /** 값의 꼴로 지운다 */
    private static String shapes(String s) {
        s = exception(s);
        s = KEY_BLOCK.matcher(s).replaceAll(HIDDEN);
        s = KNOWN_TOKEN.matcher(s).replaceAll(HIDDEN);
        s = urls(s);
        s = SECRET_VALUE.matcher(s).replaceAll("$1" + HIDDEN);
        s = SECRET_FLAG.matcher(s).replaceAll("$1 " + HIDDEN);
        s = SECRET_KOREAN.matcher(s).replaceAll("$1$2" + HIDDEN);
        s = PAIR.matcher(s).replaceAll("$1 " + HIDDEN);
        s = USER_FILE.matcher(s).replaceAll("$1" + FILE);
        s = EMAIL.matcher(s).replaceAll(HIDDEN);
        s = UUID.matcher(s).replaceAll(HIDDEN);
        s = ADB_NAME.matcher(s).replaceAll(HIDDEN);
        s = SAMSUNG_SERIAL.matcher(s).replaceAll(HIDDEN);
        s = HEX.matcher(s).replaceAll(HIDDEN);
        s = BLOB.matcher(s).replaceAll(HIDDEN);
        s = PHONE.matcher(s).replaceAll(HIDDEN);
        s = MAC.matcher(s).replaceAll(ADDRESS);
        s = IPV6.matcher(IPV4.matcher(s).replaceAll(ADDRESS)).replaceAll(ADDRESS);
        s = hosts(s);
        s = displays(s);
        s = SIX_DIGITS.matcher(s).replaceAll(HIDDEN);
        return KEY.matcher(s).replaceAll(HIDDEN);
    }

    /**
     * 같은 화면인지 서로 견줄 수 있게 짧은 이름을 준다. 나온 차례로 세지 않는다: 따로 만든 보고끼리는 차례가 어긋난다.
     * 네 자리만 남겨 원래 번호로 되돌릴 수 없다
     */
    private static String displays(String s) {
        Matcher m = DISPLAY_ID.matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            int h = m.group().hashCode();
            m.appendReplacement(out, String.format(Locale.ROOT, "<화면 %04x>", (h ^ h >>> 16) & 0xffff));
        }
        return m.appendTail(out).toString();
    }

    /** 이 이름의 예외는 뒤의 글을 가릴 수 있다 */
    static boolean knowsException(String name) { return EXCEPTION.matcher(name + ": x").matches(); }

    private static String exception(String s) {
        Matcher m = EXCEPTION.matcher(s);
        if (!m.find() || RUNTIME_WORDS.matcher(m.group(1)).matches()) return s;
        Matcher e = ERRNO.matcher(m.group(3));
        return s.substring(0, m.start()) + m.group(1) + ": " + HIDDEN + (e.find() ? " " + e.group() : "");
    }

    /** 공개 주소는 호스트와 우분투 저장소의 길만 두고, 나머지 주소는 무엇으로 붙었는지(https, ssh)만 둔다 */
    private static String urls(String s) {
        Matcher m = URL.matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String host = m.group(2).toLowerCase(Locale.ROOT);
            // file:///usr/share/… 는 호스트가 없어 여기 걸리지 않는다
            String as = !PUBLIC.contains(host) ? ADDRESS : host.endsWith(".ubuntu.com") ? host + m.group(3).replaceAll("[?#].*", "") : host + "/…";
            m.appendReplacement(out, Matcher.quoteReplacement(m.group(1) + as));
        }
        return m.appendTail(out).toString();
    }

    private static String hosts(String s) {
        Matcher m = HOST.matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) m.appendReplacement(out, Matcher.quoteReplacement(PUBLIC.contains(m.group().toLowerCase(Locale.ROOT)) ? m.group() : ADDRESS));
        return m.appendTail(out).toString();
    }
}
