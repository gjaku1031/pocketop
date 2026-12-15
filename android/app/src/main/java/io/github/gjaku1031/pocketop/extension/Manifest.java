package io.github.gjaku1031.pocketop.extension;

import java.util.List;
import java.util.Map;

/**
 * 스키마를 통과한 manifest. 꼴은 이미 본 것이라 있는 값을 꺼내기만 한다. 항목의 뜻은 docs/extension-spec.md 3장.
 * 통과하지 않은 것으로는 만들지 않는다: 만드는 길은 {@link ManifestReader} 뿐이다.
 */
record Manifest(Map<String, Object> json) {
    String id() { return (String) json.get("id"); }
    String version() { return (String) json.get("version"); }
    /** 우분투 단계: none·base·desktop */
    String ubuntu() { return (String) map(json.get("needs")).get("ubuntu"); }
    Map<String, Object> permissions() { return map(json.get("permissions")); }
    /** 사람이 이 확장의 어디에서 띄운 프로그램이 MCP 를 쓰나 (규격 3.3). 안 쓰면 null. 공식 확장만 청한다 ({@link Fit#trusted}) */
    String mcp() { return (String) permissions().get("mcp"); }
    /** {@link #mcp} 의 값: 이 확장이 연 터미널 안 */
    static final String TERMINAL = "terminal";
    /** {@link #mcp} 의 값: 이 확장의 서비스가 사람이 허용한 서버의 에이전트를 잇는다 (#210) */
    static final String SERVERS = "servers";
    /** 객체의 배열인 맨 위 항목 (tiles, widgets, …). 없으면 빈 목록 */
    List<Map<String, Object>> items(String field) { return maps(json, field); }

    /** 기기 언어의 글, 없으면 en (규격 3.0). language 는 "ko" 같은 언어 태그의 앞부분 */
    static String localized(Object text, String language) {
        Map<String, Object> m = map(text);
        return (String) m.getOrDefault(language, m.get("en"));
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object o) { return o == null ? Map.of() : (Map<String, Object>) o; }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> maps(Map<String, Object> m, String key) { return (List<Map<String, Object>>) m.getOrDefault(key, List.of()); }

    @SuppressWarnings("unchecked")
    static List<String> strings(Map<String, Object> m, String key) { return (List<String>) m.getOrDefault(key, List.of()); }
}
