package io.github.gjaku1031.pocketop.extension;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 스키마 파일(extensions/schema/extension-v1.schema.json)로 manifest 의 꼴을 본다. 스키마가 쓰는 키워드({@link #KEYWORDS})만 아는 작은 검사기이고,
 * 그 밖의 키워드를 만나면 읽을 때 실패한다: 모르는 규칙을 조용히 지나가지 않는다. 검사 도구(tools/ci/ext-manifest-check.py)의 Schema 와 같은 답을 낸다.
 * <p>
 * 남이 쓴 글을 보는 코드라, 개수나 길이가 상한을 넘은 값은 거기서 멈추고 안을 보지 않는다 (이미 틀린 것이다).
 */
@NotShown("틀린 곳: 로그와 만든 확장을 고치는 Claude 가 읽는다 (ADR-0064)")
final class ManifestSchema {
    private static final Set<String> KEYWORDS = Set.of("type", "const", "enum", "required", "properties", "patternProperties",
            "additionalProperties", "propertyNames", "minProperties", "maxProperties", "items", "minItems", "maxItems", "uniqueItems",
            "minLength", "maxLength", "pattern", "minimum", "maximum", "oneOf", "anyOf", "$ref");
    private static final Set<String> ANNOTATIONS = Set.of("$schema", "$id", "$defs", "title", "description");
    private static final Set<String> TYPES = Set.of("object", "array", "string", "boolean", "integer", "number");

    /** @param kind 무슨 꼴인지 정하는 값(type·mode)이 다르다: {@code oneOf} 의 오류 가운데 가까운 꼴을 고를 때 쓴다 */
    private record Wrong(String at, String text, boolean kind) { }

    private final Map<String, Object> root;
    private final Map<String, Pattern> patterns = new HashMap<>();

    /** @param schema {@link StrictJson} 으로 읽은 스키마 */
    ManifestSchema(Object schema) {
        root = map(schema);
        walk(schema);
    }

    /** 비어 있으면 맞다 */
    List<Problem> check(Object value) { return problems(check(value, root, "")); }

    /** 맨 위 항목 하나만 본다 (두 번에 나눠 읽기, 규격 7장) */
    List<Problem> checkField(String field, Object value) {
        return problems(check(value, map(root.get("properties")).get(field), "/" + field));
    }

    private static List<Problem> problems(List<Wrong> wrongs) {
        List<Problem> out = new ArrayList<>();
        for (Wrong w : wrongs) out.add(new Problem(w.at.isEmpty() ? "/" : w.at, "schema", w.text));
        return out;
    }

    // ================= 스키마 읽기 =================
    private void walk(Object node) {
        if (node instanceof List<?> l) for (Object sub : l) walk(sub);
        if (!(node instanceof Map<?, ?>)) return;
        for (Map.Entry<String, Object> e : map(node).entrySet()) {
            switch (e.getKey()) {
                case "properties": case "patternProperties": case "$defs":
                    for (Map.Entry<String, Object> sub : map(e.getValue()).entrySet()) {
                        if (e.getKey().equals("patternProperties")) compile(sub.getKey());
                        walk(sub.getValue());
                    }
                    break;
                case "pattern": compile((String) e.getValue()); break;
                case "type":
                    if (!TYPES.contains((String) e.getValue())) throw new IllegalArgumentException("스키마에 모르는 type: " + e.getValue());
                    break;
                case "const": case "enum": case "required": break;
                default:
                    if (!KEYWORDS.contains(e.getKey()) && !ANNOTATIONS.contains(e.getKey()))
                        throw new IllegalArgumentException("스키마에 모르는 키워드: " + e.getKey());
                    walk(e.getValue());
            }
        }
    }

    /**
     * {@code $} 를 글의 맨 끝으로만: Java 의 {@code $} 는 끝의 줄바꿈 앞에서도 맞는다 (규격 3.0). 그리고 UNIX_LINES: 없으면 {@code .} 이
     * U+2028 같은 글자 앞에서 멈춰, {@code ..} 칸을 찾는 앞보기가 그 뒤를 못 본다 (파이썬의 {@code .} 은 {@code \n} 에서만 멈춘다)
     */
    private void compile(String pattern) {
        StringBuilder b = new StringBuilder();
        boolean inClass = false;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '\\') { b.append(c).append(pattern.charAt(++i)); continue; }
            if (c == '[') inClass = true;
            if (c == ']') inClass = false;
            if (c == '$' && !inClass) b.append("\\z"); else b.append(c);
        }
        patterns.put(pattern, Pattern.compile(b.toString(), Pattern.UNIX_LINES));
    }

    private boolean matches(String pattern, String value) { return patterns.get(pattern).matcher(value).find(); }

    private Object ref(String ref) {
        if (!ref.startsWith("#/")) throw new IllegalArgumentException("스키마 밖을 가리키는 $ref: " + ref);
        Object node = root;
        for (String part : ref.substring(2).split("/")) node = map(node).get(part);
        return Objects.requireNonNull(node, ref);
    }

    // ================= 보기 =================
    private List<Wrong> check(Object value, Object schema, String at) {
        List<Wrong> out = new ArrayList<>();
        Map<String, Object> node = map(schema);
        if (node.containsKey("$ref")) out.addAll(check(value, ref((String) node.get("$ref")), at));
        if (node.containsKey("type") && !isType(value, (String) node.get("type"))) {
            out.add(new Wrong(at, node.get("type") + " 이어야 함", false));
            return out;
        }
        if (node.containsKey("const") && !same(value, node.get("const")))
            out.add(new Wrong(at, node.get("const") + " 이어야 함", node.get("const") instanceof String));
        if (node.containsKey("enum") && list(node.get("enum")).stream().noneMatch(e -> same(value, e)))
            out.add(new Wrong(at, "고를 수 있는 값: " + node.get("enum"), false));
        if (value instanceof String s) text(s, node, at, out);
        if (value instanceof Number n) {
            BigDecimal v = new BigDecimal(n.toString());
            if (node.containsKey("minimum") && v.compareTo(decimal(node.get("minimum"))) < 0) out.add(new Wrong(at, node.get("minimum") + " 이상", false));
            if (node.containsKey("maximum") && v.compareTo(decimal(node.get("maximum"))) > 0) out.add(new Wrong(at, node.get("maximum") + " 이하", false));
        }
        if (value instanceof List<?>) array(list(value), node, at, out);
        if (value instanceof Map<?, ?>) object(map(value), node, at, out);
        if (node.containsKey("anyOf") && list(node.get("anyOf")).stream().noneMatch(sub -> check(value, sub, at).isEmpty()))
            out.add(new Wrong(at, "어느 꼴에도 맞지 않음: " + node.get("anyOf"), false));
        if (node.containsKey("oneOf")) oneOf(value, list(node.get("oneOf")), at, out);
        return out;
    }

    private void text(String s, Map<String, Object> node, String at, List<Wrong> out) {
        int length = s.codePointCount(0, s.length());
        if (length < size(node, "minLength", 0)) out.add(new Wrong(at, node.get("minLength") + " 글자 이상", false));
        if (length > size(node, "maxLength", Integer.MAX_VALUE)) {
            out.add(new Wrong(at, node.get("maxLength") + " 글자까지 (" + length + " 글자)", false));
            return;
        }
        if (node.containsKey("pattern") && !matches((String) node.get("pattern"), s))
            out.add(new Wrong(at, "꼴이 맞지 않음: " + node.getOrDefault("description", node.get("pattern")), false));
    }

    private void array(List<Object> l, Map<String, Object> node, String at, List<Wrong> out) {
        if (l.size() < size(node, "minItems", 0)) out.add(new Wrong(at, node.get("minItems") + " 개 이상", false));
        if (l.size() > size(node, "maxItems", Integer.MAX_VALUE)) {
            out.add(new Wrong(at, node.get("maxItems") + " 개까지", false));
            return;
        }
        if (Boolean.TRUE.equals(node.get("uniqueItems")))
            for (int i = 0; i < l.size(); i++)
                for (int k = 0; k < i; k++)
                    if (same(l.get(i), l.get(k))) { out.add(new Wrong(at, "같은 값이 두 번", false)); i = l.size(); break; }
        if (node.containsKey("items"))
            for (int i = 0; i < l.size(); i++) out.addAll(check(l.get(i), node.get("items"), at + "/" + i));
    }

    private void object(Map<String, Object> m, Map<String, Object> node, String at, List<Wrong> out) {
        if (node.containsKey("required"))
            for (Object k : list(node.get("required"))) if (!m.containsKey(k)) out.add(new Wrong(at, k + " 이(가) 없음", false));
        if (m.size() < size(node, "minProperties", 0)) out.add(new Wrong(at, node.get("minProperties") + " 개 이상의 항목", false));
        if (m.size() > size(node, "maxProperties", Integer.MAX_VALUE)) {
            out.add(new Wrong(at, node.get("maxProperties") + " 개까지", false));
            return;
        }
        Map<String, Object> props = map(node.getOrDefault("properties", Map.of())), patterned = map(node.getOrDefault("patternProperties", Map.of()));
        for (Map.Entry<String, Object> e : m.entrySet()) {
            String k = e.getKey(), where = at + "/" + pointerPart(k);
            if (node.containsKey("propertyNames"))
                for (Wrong w : check(k, node.get("propertyNames"), where)) out.add(new Wrong(where, "이름의 " + w.text, false));
            boolean known = props.containsKey(k);
            if (known) out.addAll(check(e.getValue(), props.get(k), where));
            for (Map.Entry<String, Object> p : patterned.entrySet()) {
                if (!matches(p.getKey(), k)) continue;
                known = true;
                out.addAll(check(e.getValue(), p.getValue(), where));
            }
            if (known || !node.containsKey("additionalProperties")) continue;
            Object extra = node.get("additionalProperties");
            if (Boolean.FALSE.equals(extra)) out.add(new Wrong(where, "모르는 항목", false));
            else out.addAll(check(e.getValue(), extra, where));
        }
    }

    private void oneOf(Object value, List<Object> subs, String at, List<Wrong> out) {
        int passed = 0;
        List<Wrong> best = null;
        for (Object sub : subs) {
            List<Wrong> r = check(value, sub, at);
            if (r.isEmpty()) passed++;
            // 무슨 꼴인지 정하는 값이 맞는 것, 그다음 틀린 것이 적은 것을 보인다
            if (best == null || kinds(r) < kinds(best) || kinds(r) == kinds(best) && r.size() < best.size()) best = r;
        }
        if (passed > 1) out.add(new Wrong(at, "여러 꼴에 한꺼번에 맞음", false));
        if (passed == 0 && best != null) out.addAll(best);
    }

    private static long kinds(List<Wrong> l) { return l.stream().filter(Wrong::kind).count(); }

    private static boolean isType(Object v, String name) {
        switch (name) {
            case "object": return v instanceof Map;
            case "array": return v instanceof List;
            case "string": return v instanceof String;
            case "boolean": return v instanceof Boolean;
            case "integer": return v instanceof Number && !(v instanceof Double);
            default: return v instanceof Number;
        }
    }

    /** {@link StrictJson} 의 값끼리는 종류가 다르면 equals 도 다르다 (1 과 1.0, 1 과 true) */
    private static boolean same(Object a, Object b) { return Objects.equals(a, b); }

    private static BigDecimal decimal(Object n) { return new BigDecimal(n.toString()); }

    private static int size(Map<String, Object> node, String keyword, int none) {
        return node.get(keyword) instanceof Long n ? Math.toIntExact(n) : none;
    }

    private static String pointerPart(String key) { return key.replace("~", "~0").replace("/", "~1"); }

    @SuppressWarnings("unchecked")   // StrictJson 의 객체는 키가 늘 글이다
    private static Map<String, Object> map(Object o) { return (Map<String, Object>) o; }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object o) { return (List<Object>) o; }
}
