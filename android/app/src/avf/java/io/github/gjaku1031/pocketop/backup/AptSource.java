package io.github.gjaku1031.pocketop.backup;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * 사람이 더한 apt 저장소 하나. 백업의 글을 그대로 옮기지 않고 아는 칸만 읽어 새 우분투에서 다시 적는다: 저장소의 키는 root 의 믿음이라,
 * 화면에 보인 주소의 것만 들어가야 한다. 키는 늘 그 저장소에만 묶고({@code Signed-By}), 서명을 보지 않게 하는 설정은 옮기지 않는다.
 */
final class AptSource {
    /** 우분투의 저장소. 새 우분투가 제 것을 갖고 있다 */
    private static final Pattern UBUNTU = Pattern.compile("https?://([a-z0-9-]+\\.)*(ports|archive|security)\\.ubuntu\\.com/.*");
    /** 적을 수 있는 글: 빈칸과 줄바꿈이 있으면 다른 칸을 만들 수 있다 */
    private static final Pattern URI = Pattern.compile("https?://[!-~]+"), WORD = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._+~/:-]*/?|/|\\./");
    private static final String TRUSTED = "/etc/apt/trusted.gpg";

    /** 파일 이름에서 온 이름. 새 우분투의 파일 이름이 된다 */
    final String name;
    final List<String> uris, suites, components, architectures;
    /** 저장소의 공개 키. 글(armor)이거나 이진수. 찾지 못했으면 null 이고, 그러면 옮기지 않는다 */
    final byte[] key;

    private AptSource(String name, Map<String, List<String>> f, byte[] key) {
        this.name = name;
        uris = f.get("uris");
        suites = f.get("suites");
        components = f.getOrDefault("components", List.of());
        architectures = f.getOrDefault("architectures", List.of());
        this.key = key;
    }

    /** 사람에게 보일 주소. 하나씩 뺄 때의 이름이기도 하다 */
    String address() { return String.join(" ", uris); }

    boolean armored() { return new String(key, StandardCharsets.ISO_8859_1).contains("-----BEGIN PGP PUBLIC KEY BLOCK-----"); }

    /**
     * 백업의 파일들에서 저장소를 읽는다.
     *
     * @param files 우분투의 절대 경로 → 내용 ({@code /etc/apt} 와 {@code /usr/share/keyrings})
     * @return 우분투의 것과 읽을 수 없는 것을 뺀 저장소들. 파일 이름의 차례
     */
    static List<AptSource> read(Map<String, byte[]> files) {
        List<AptSource> out = new ArrayList<>();
        Map<String, Integer> names = new TreeMap<>();
        for (Map.Entry<String, byte[]> f : new TreeMap<>(files).entrySet()) {
            String path = f.getKey(), text = new String(f.getValue(), StandardCharsets.UTF_8);
            boolean old = path.equals("/etc/apt/sources.list") || path.startsWith("/etc/apt/sources.list.d/") && path.endsWith(".list");
            if (!old && !(path.startsWith("/etc/apt/sources.list.d/") && path.endsWith(".sources"))) continue;
            for (Map<String, List<String>> s : old ? lines(text) : stanzas(text)) {
                if (!usable(s)) continue;
                String base = path.substring(path.lastIndexOf('/') + 1).replaceFirst("\\.(list|sources)$", "").toLowerCase(java.util.Locale.ROOT)
                        .replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
                int n = names.merge(base, 1, Integer::sum);
                out.add(new AptSource(n == 1 ? base : base + "-" + n, s, key(s.get("signed-by"), files)));
            }
        }
        return out;
    }

    private static boolean usable(Map<String, List<String>> s) {
        if (!s.getOrDefault("types", List.of()).contains("deb") || s.getOrDefault("enabled", List.of("yes")).contains("no")) return false;
        List<String> uris = s.getOrDefault("uris", List.of()), suites = s.getOrDefault("suites", List.of());
        if (uris.isEmpty() || suites.isEmpty()) return false;
        for (String u : uris) if (!URI.matcher(u).matches() || UBUNTU.matcher(u + "/").matches()) return false;
        for (String k : List.of("suites", "components", "architectures"))
            for (String w : s.getOrDefault(k, List.of())) if (!WORD.matcher(w).matches()) return false;
        return true;
    }

    /** 옛 한 줄 꼴: {@code deb [arch=arm64 signed-by=/…] 주소 suite 칸…} */
    private static List<Map<String, List<String>>> lines(String text) {
        List<Map<String, List<String>>> out = new ArrayList<>();
        for (String raw : text.split("\n")) {
            String l = raw.replaceFirst("#.*", "").trim();
            Map<String, List<String>> s = new LinkedHashMap<>();
            int open = l.indexOf('['), close = l.indexOf(']');
            if (open > 0 && close > open) {
                for (String o : l.substring(open + 1, close).trim().split("\\s+")) {
                    int eq = o.indexOf('=');
                    if (eq < 0) continue;
                    String k = o.substring(0, eq);
                    s.put(k.equals("arch") ? "architectures" : k, Arrays.asList(o.substring(eq + 1).split(",")));
                }
                l = l.substring(0, open) + l.substring(close + 1);
            }
            List<String> w = Arrays.asList(l.trim().split("\\s+"));
            if (w.size() < 3) continue;
            s.put("types", w.subList(0, 1));
            s.put("uris", w.subList(1, 2));
            s.put("suites", w.subList(2, 3));
            s.put("components", w.subList(3, w.size()));
            out.add(s);
        }
        return out;
    }

    /** deb822 꼴. {@code Signed-By} 에 키가 통째로 들어 있으면 그 글을 줄째 남긴다 */
    private static List<Map<String, List<String>>> stanzas(String text) {
        List<Map<String, List<String>>> out = new ArrayList<>();
        Map<String, StringBuilder> now = new LinkedHashMap<>();
        StringBuilder field = null;
        for (String l : (text + "\n\n").split("\n", -1)) {
            if (l.startsWith("#")) continue;
            if (l.trim().isEmpty()) {
                if (!now.isEmpty()) out.add(words(now));
                now = new LinkedHashMap<>();
                field = null;
            } else if (l.charAt(0) == ' ' || l.charAt(0) == '\t') {
                if (field != null) field.append('\n').append(l.trim().equals(".") ? "" : l.trim());
            } else if (l.indexOf(':') > 0) {
                field = new StringBuilder(l.substring(l.indexOf(':') + 1).trim());
                now.put(l.substring(0, l.indexOf(':')).toLowerCase(java.util.Locale.ROOT), field);
            }
        }
        return out;
    }

    private static Map<String, List<String>> words(Map<String, StringBuilder> fields) {
        Map<String, List<String>> s = new LinkedHashMap<>();
        fields.forEach((k, v) -> {
            String t = v.toString().trim();
            if (!t.isEmpty()) s.put(k, t.contains("BEGIN PGP") ? List.of(t) : Arrays.asList(t.split("\\s+")));
        });
        return s;
    }

    private static byte[] key(List<String> signedBy, Map<String, byte[]> files) {
        String by = signedBy == null ? "" : signedBy.get(0);
        if (by.contains("BEGIN PGP")) return (by + "\n").getBytes(StandardCharsets.UTF_8);
        if (by.startsWith("/")) return files.get(by);
        // 키를 묶지 않은 옛 저장소, 또는 지문만 적은 것: apt 가 모두에게 믿던 키 가운데 하나다. 어느 것인지는 적혀 있지 않으므로 그것들을 하나로 묶어 이 저장소에만 준다
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        for (Map.Entry<String, byte[]> f : new TreeMap<>(files).entrySet()) {
            String p = f.getKey();
            if (!p.equals(TRUSTED) && !p.startsWith(TRUSTED + ".d/") || p.contains("/ubuntu-keyring-")) continue;
            byte[] k = f.getValue();
            byte[] plain = dearmor(new String(k, StandardCharsets.ISO_8859_1));
            byte[] one = plain == null ? k : plain;
            all.write(one, 0, one.length);
        }
        return all.size() == 0 ? null : all.toByteArray();
    }

    /** 글로 된 키의 이진수. 글이 아니거나 깨졌으면 null */
    static byte[] dearmor(String text) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        boolean in = false, body = false;
        StringBuilder b64 = new StringBuilder();
        for (String raw : text.split("\n")) {
            String l = raw.trim();
            if (l.startsWith("-----BEGIN PGP PUBLIC KEY BLOCK")) { in = true; body = false; b64.setLength(0); }
            else if (l.startsWith("-----END PGP PUBLIC KEY BLOCK") && in) {
                try {
                    byte[] key = Base64.getDecoder().decode(b64.toString());
                    out.write(key, 0, key.length);
                } catch (IllegalArgumentException e) { return null; }
                in = false;
            } else if (in && !body) body = l.isEmpty();                 // 머리 칸들과 빈 줄
            else if (in && !l.startsWith("=")) b64.append(l);        // "=" 로 시작하는 줄은 검사합
        }
        return out.size() == 0 ? null : out.toByteArray();
    }
}
