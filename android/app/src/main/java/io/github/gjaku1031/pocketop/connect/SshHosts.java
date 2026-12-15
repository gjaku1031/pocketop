package io.github.gjaku1031.pocketop.connect;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 게스트 ~/.ssh/config 글에서 연결 버튼에 보일 머신 이름들 (#349). 안드로이드 API 를 쓰지 않는다 (SshHostsTest).
 * 고르는 규칙은 게스트 셸의 머신 alias({@code guest/assets/linux/pocketop-herdr-aliases})와 같다: 목록의 이름을 누르면
 * 셸에 {@code pocketop-herdr <이름>} 을 보내므로, 셸에 그대로 쳐도 되는 이름만 남긴다.
 * <ul>
 * <li>{@code Host a b} · {@code Host=a b} · 대소문자 무관 키워드. 한 줄의 여러 이름은 각각.</li>
 * <li>뺀다: 와일드카드·부정({@code * ? !})이 든 패턴, {@code [A-Za-z0-9_][A-Za-z0-9_.-]*} 가 아닌 이름 (따옴표 든 이름 포함), 겹친 이름.</li>
 * <li>{@code #} 뒤는 주석. {@code Include} 한 파일과 {@code Match} 블록은 읽지 않는다.</li>
 * </ul>
 */
public final class SshHosts {
    private SshHosts() { }

    /** 셸에 그대로 쳐도 되는 이름 (pocketop-herdr-aliases 의 것과 같은 꼴) */
    private static final java.util.regex.Pattern SAFE = java.util.regex.Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_.-]*");

    /** 나온 차례대로, 겹치지 않게 */
    public static List<String> parse(String config) {
        Set<String> out = new LinkedHashSet<>();
        if (config == null) return new ArrayList<>();
        for (String line : config.split("\r?\n", -1)) {
            int hash = line.indexOf('#');
            if (hash >= 0) line = line.substring(0, hash);
            line = line.trim();
            // "Host a b" 와 "Host=a b", "Host = a b"
            int cut = 0;
            while (cut < line.length() && !Character.isWhitespace(line.charAt(cut)) && line.charAt(cut) != '=') cut++;
            if (!line.substring(0, cut).toLowerCase(Locale.ROOT).equals("host")) continue;
            String rest = line.substring(cut).trim();
            if (rest.startsWith("=")) rest = rest.substring(1).trim();
            if (rest.isEmpty()) continue;
            for (String name : rest.split("\\s+")) if (SAFE.matcher(name).matches()) out.add(name);
        }
        return new ArrayList<>(out);
    }

    /** {@code ssh -G <머신>} 출력에서 실제로 붙는 주소 (hostname 줄, 없으면 null) */
    public static String resolvedHost(String sshG) {
        if (sshG == null) return null;
        for (String line : sshG.split("\r?\n")) {
            String[] f = line.trim().split("\\s+", 2);
            if (f.length == 2 && f[0].equalsIgnoreCase("hostname") && !f[1].trim().isEmpty()) return f[1].trim();
        }
        return null;
    }
}
