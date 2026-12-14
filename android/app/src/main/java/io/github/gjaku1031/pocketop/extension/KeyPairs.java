package io.github.gjaku1031.pocketop.extension;

import io.github.gjaku1031.pocketop.favourite.Shortcut;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 단축키와 앱의 짝들 (규격 3.8 의 {@code keys}). 값은 글 하나다: 한 줄에 하나씩 {@code 키=앱}. 키는 {@link Shortcut#text} 의 꼴이고 앱은 실행 항목의
 * id 나 {@link #ROLES}. 글 하나로 두는 까닭: 확장이 {@code pocketop-ext get} 과 {@code POCKETOP_VALUE} 로 다른 항목과 같은 길로 받는다.
 * 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
public record KeyPairs(List<Pair> all) {
    public record Pair(String key, String app) {
        String text() { return key + "=" + app; }
    }

    public static final int MAX = 16;
    /** 그때의 기본 앱: 특정 앱이 아니라 하는 일을 적은 것 */
    public static final List<String> ROLES = List.of("browser", "terminal", "files", "settings");

    /** 게스트의 파일에 그대로 들어가는 글이다: 스키마의 {@code keyPairs} 와 같은 것만 받는다 */
    private static final Pattern KEY = Pattern.compile("(Ctrl\\+)?(Shift\\+)?(Alt\\+)?(Meta\\+)?([A-Z0-9,./;'\\[\\]=`-]|F[1-9]|F1[0-2]|Esc|Backspace|Tab|Enter|Space|Print|Home|End|Up|Down|Left|Right|PageUp|PageDown|Insert|Delete)");
    private static final Pattern APP = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._@+-]{0,127}");

    /** 저장할 키의 글. 짝지을 수 없는 키면 null: 글자만으로는 짝짓지 않는다 (그 글자를 칠 수 없게 된다) */
    public static String key(String typed) {
        Shortcut s = Shortcut.parse(typed);
        return s != null && s.command() && KEY.matcher(s.text()).matches() ? s.text() : null;
    }

    public static boolean app(String id) { return APP.matcher(id).matches(); }

    /** 값을 읽는다. 꼴이 아니면 null */
    public static KeyPairs of(String value) {
        List<Pair> out = new ArrayList<>();
        if (!value.isEmpty()) for (String line : value.split("\n", -1)) {
            int at = line.lastIndexOf('=');
            if (at < 0) return null;
            Pair p = new Pair(line.substring(0, at), line.substring(at + 1));
            if (!p.key.equals(key(p.key)) || !app(p.app) || out.stream().anyMatch(o -> o.key.equals(p.key))) return null;
            out.add(p);
        }
        return out.size() > MAX ? null : new KeyPairs(List.copyOf(out));
    }

    /** 저장할 꼴 */
    public String text() {
        List<String> out = new ArrayList<>();
        for (Pair p : all) out.add(p.text());
        return String.join("\n", out);
    }

    public Pair find(String key) { return all.stream().filter(p -> p.key.equals(key)).findFirst().orElse(null); }

    public boolean full() { return all.size() >= MAX; }

    public KeyPairs without(String key) { return new KeyPairs(all.stream().filter(p -> !p.key.equals(key)).collect(Collectors.toList())); }

    /** 같은 키가 있으면 그 자리에서 앱을 바꾸고, 없으면 끝에 */
    public KeyPairs with(String key, String app) {
        List<Pair> out = new ArrayList<>();
        boolean put = false;
        for (Pair p : all) {
            out.add(p.key.equals(key) ? new Pair(key, app) : p);
            put |= p.key.equals(key);
        }
        if (!put) out.add(new Pair(key, app));
        return new KeyPairs(List.copyOf(out));
    }

    /** 그 짝의 키를 바꾼다. 차례는 그대로다 */
    public KeyPairs moved(String key, String to) { return new KeyPairs(all.stream().map(p -> p.key.equals(key) ? new Pair(to, p.app) : p).collect(Collectors.toList())); }
}
