package io.github.gjaku1031.pocketop.moonlight;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 문라이트 기록에서 PC 이름·주소와 PC 에 깔린 앱(게임)의 이름을 가린다 (#65). 기록은 문제 보고(#29)로 나갈 수 있다.
 * 아는 PC 의 이름은 {@code PC-1a2b}(UUID 에서 만든 꼬리표: 같은 PC 인지는 알 수 있다)로, 아는 주소는 종류로 바꾼다.
 * 그 밖의 IP 주소(예외나 상류의 글에 든 것)는 모양으로 찾아 가린다. 엔진의 로그 줄은 모두 여기를 지나므로 줄마다 따로 챙기지 않아도 된다.
 */
@NotShown("로그에만 나가는 글")
final class StreamNames {
    private static final Pattern IPV4 = Pattern.compile("(?<![\\w.])\\d{1,3}(?:\\.\\d{1,3}){3}(?![\\w]|\\.\\d)");
    /** 콜론이 셋 이상이거나 '::' 가 든 것. 시각(12:34:56)은 걸리지 않고 MAC 주소는 걸린다 */
    private static final Pattern IPV6 = Pattern.compile(
            "(?<![\\w:.])(?:[0-9A-Fa-f]{1,4}(?::[0-9A-Fa-f]{0,4}){3,7}|[0-9A-Fa-f]{0,4}::[0-9A-Fa-f:]*)(?:%[\\w.-]+)?(?![\\w])");
    /** 아는 말 → 바꿀 말. 긴 것부터 (이름이 주소의 일부일 수 있다) */
    private final Map<String, String> known = new TreeMap<>((a, b) -> a.length() != b.length() ? b.length() - a.length() : a.compareTo(b));
    private volatile Pattern words;

    /** 이 PC 의 이름과 주소들을 앞으로 가린다 */
    synchronized void learn(StreamPc pc) {
        // 'PC' 라는 이름은 아무도 가리키지 않고, 가리면 "스트림 PC" 같은 우리 글이 깨진다
        if (!pc.name.isBlank() && !pc.name.equalsIgnoreCase("PC")) put(pc.name, tag(pc.uuid));
        for (StreamPc.Endpoint e : pc.routes()) learn(e);
    }

    /** 아직 모르는 PC 의 주소 (페어링할 때) */
    synchronized void learn(StreamPc.Endpoint e) { put(e.address, e.near() ? "<집 주소>" : "<다른 주소>"); }

    /** PC 의 앱 이름. 어떤 게임을 하는지는 남의 일이다. Apollo 가 처음부터 넣어 두는 둘은 누구의 것도 아니라 그대로 둔다 */
    synchronized void learnApp(String name) {
        if (name == null || name.trim().length() < 3 || name.equalsIgnoreCase("Desktop") || name.equalsIgnoreCase("Steam Big Picture")) return;
        put(name.trim(), "<PC 앱>");
    }

    private void put(String word, String as) {
        if (as.equals(known.put(word.toLowerCase(Locale.ROOT), as))) return;
        StringBuilder any = new StringBuilder();
        for (String w : known.keySet()) any.append(any.length() == 0 ? "" : "|").append(Pattern.quote(w));
        // 한글 조사가 바로 붙는다("집PC에"): 영문·숫자가 이어질 때만 다른 낱말로 본다
        words = Pattern.compile("(?<![A-Za-z0-9])(?:" + any + ")(?![A-Za-z0-9])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    String clean(String line) {
        if (line == null) return null;
        String s = line;
        Pattern p = words;
        if (p != null) {
            Map<String, String> map;
            synchronized (this) { map = new HashMap<>(known); }
            // Matcher.replaceAll(함수) 는 안드로이드 14 부터라 손으로 잇는다
            Matcher m = p.matcher(s);
            StringBuffer out = new StringBuffer();
            while (m.find()) m.appendReplacement(out, Matcher.quoteReplacement(map.getOrDefault(m.group().toLowerCase(Locale.ROOT), "<가림>")));
            s = m.appendTail(out).toString();
        }
        return IPV6.matcher(IPV4.matcher(s).replaceAll("<주소>")).replaceAll("<주소>");
    }

    private static String tag(String uuid) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(uuid.getBytes(StandardCharsets.UTF_8));
            return String.format(Locale.US, "PC-%02x%02x", h[0], h[1]);
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
