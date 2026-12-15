package io.github.gjaku1031.pocketop.mcp;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Skills over MCP (SEP-2640, 확장 {@code io.modelcontextprotocol/skills}) 로 내놓는 스킬들 (#301: 사용법은 이 길로만, 게스트에 SKILL.md 를 깔지 않는다).
 * 스킬 하나 = {@code skill://<이름>/SKILL.md} 와 딸린 파일들. 원본은 APK 의 assets/mcp-skills/<이름>/ 이고 여기는 읽은 바이트만 쥔다.
 * Claude Code 에서는 {@code pocketop:<이름>} 으로 보인다. 안드로이드 API 를 쓰지 않는다 (SkillsTest).
 */
public final class Skills {
    public static final String SCHEME = "skill://";

    /** 스킬 하나: 이름, 설명(frontmatter), 파일들 (스킬 폴더 기준 상대 경로 → 내용) */
    public static final class Skill {
        public final String name, description;
        final Map<String, byte[]> files;

        Skill(String name, String description, Map<String, byte[]> files) { this.name = name; this.description = description; this.files = files; }
    }

    private final List<Skill> skills = new ArrayList<>();

    /**
     * 스킬을 더한다. SKILL.md 의 frontmatter 에서 name·description 을 읽고, name 이 폴더 이름과 다르면 받지 않는다
     * (확장 명세: URI 의 마지막 조각 = frontmatter name).
     * @param files 상대 경로 → 내용. "SKILL.md" 가 꼭 있어야 한다
     */
    public Skills add(String folder, Map<String, byte[]> files) {
        byte[] md = files.get("SKILL.md");
        if (md == null) throw new IllegalArgumentException(folder + ": SKILL.md 없음");
        Map<String, String> fm = frontmatter(new String(md, StandardCharsets.UTF_8));
        String name = fm.get("name"), desc = fm.get("description");
        if (!folder.equals(name)) throw new IllegalArgumentException(folder + ": frontmatter name 이 폴더 이름과 다름 (" + name + ")");
        if (desc == null || desc.isEmpty()) throw new IllegalArgumentException(folder + ": frontmatter description 없음");
        skills.add(new Skill(name, desc, new LinkedHashMap<>(files)));
        return this;
    }

    public boolean isEmpty() { return skills.isEmpty(); }
    public List<Skill> all() { return skills; }

    /** {@code ---} 사이의 {@code 키: 값} 줄들 (한 줄 값만) */
    static Map<String, String> frontmatter(String md) {
        Map<String, String> out = new LinkedHashMap<>();
        String[] lines = md.split("\n");
        if (lines.length == 0 || !lines[0].trim().equals("---")) return out;
        for (int i = 1; i < lines.length; i++) {
            String l = lines[i];
            if (l.trim().equals("---")) break;
            int c = l.indexOf(':');
            if (c <= 0 || Character.isWhitespace(l.charAt(0))) continue;
            String v = l.substring(c + 1).trim();
            if (v.length() >= 2 && (v.charAt(0) == '"' || v.charAt(0) == '\'') && v.charAt(v.length() - 1) == v.charAt(0)) v = v.substring(1, v.length() - 1);
            out.put(l.substring(0, c).trim(), v);
        }
        return out;
    }

    static String uri(Skill s, String path) { return SCHEME + s.name + "/" + path; }

    /** skills/list·skills/get 의 항목 */
    static JSONObject entry(Skill s) throws JSONException {
        JSONArray res = new JSONArray();
        for (Map.Entry<String, byte[]> f : s.files.entrySet())
            res.put(new JSONObject().put("uri", uri(s, f.getKey())).put("digest", "sha256:" + sha256(f.getValue())).put("size", f.getValue().length));
        return new JSONObject().put("uri", uri(s, "SKILL.md"))
                .put("frontmatter", new JSONObject().put("name", s.name).put("description", s.description))
                .put("resources", res);
    }

    /** 그 URI 의 스킬 (SKILL.md 의 URI). 없으면 null */
    Skill byUri(String uri) {
        for (Skill s : skills) if (uri(s, "SKILL.md").equals(uri)) return s;
        return null;
    }

    /** 그 URI 의 파일 내용. 없으면 null */
    byte[] read(String uri) {
        if (uri == null) return null;
        for (Skill s : skills) {
            String base = SCHEME + s.name + "/";
            if (uri.startsWith(base)) return s.files.get(uri.substring(base.length()));
        }
        return null;
    }

    static String mime(String uri) {
        return uri.endsWith(".md") ? "text/markdown" : uri.endsWith(".json") ? "application/json" : "text/plain";
    }

    static String sha256(byte[] b) {
        try {
            StringBuilder sb = new StringBuilder();
            for (byte x : MessageDigest.getInstance("SHA-256").digest(b)) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
