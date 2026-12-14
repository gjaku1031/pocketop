package io.github.gjaku1031.pocketop.extension;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 남이 쓴 JSON 을 엄격하게 읽는다 (규격 3장). 안드로이드의 {@code org.json} 을 쓰지 않는 까닭: 주석, 따옴표 없는 글, 같은 키 두 번을
 * 받아들여서, 사람이 확인창에서 본 것과 엔진(파이썬 json)이 읽은 것이 달라질 수 있다. 같은 키가 두 번이면 어느 쪽을 읽을지부터 갈린다.
 * <p>
 * 값은 {@code Map<String, Object>}(적힌 차례), {@code List<Object>}, {@code String}, {@code Boolean}, 정수 {@code Long}·{@code BigInteger},
 * 소수 {@code Double}, {@code null} 이다.
 */
@NotShown("틀린 곳: 로그와 만든 확장을 고치는 Claude 가 읽는다 (ADR-0064)")
final class StrictJson {
    /** manifest 의 상한 (규격 3장) */
    static final int MAX_BYTES = 256 * 1024;
    /** 객체와 배열이 겹치는 깊이의 상한. 규격의 manifest 는 열 겹이 안 된다 */
    static final int MAX_DEPTH = 32;
    /** 수 하나의 글자 수 상한. 아주 긴 정수는 읽는 데만 오래 걸린다 */
    static final int MAX_NUMBER = 64;

    private final String s;
    private int i;

    private StrictJson(String s) { this.s = s; }

    /** @throws BadManifestException 규칙 "file" */
    static Object parse(byte[] raw) throws BadManifestException {
        if (raw.length > MAX_BYTES) throw bad(raw.length + " 바이트: " + MAX_BYTES + " 바이트까지");
        if (raw.length >= 3 && raw[0] == (byte) 0xEF && raw[1] == (byte) 0xBB && raw[2] == (byte) 0xBF) throw bad("BOM 이 있음");
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(raw)).toString();
        } catch (CharacterCodingException e) {
            throw bad("UTF-8 이 아님");
        }
        StrictJson p = new StrictJson(text);
        p.space();
        Object v = p.value(1);
        p.space();
        if (p.i < text.length()) throw p.wrong("값 뒤에 다른 글이 있음");
        return v;
    }

    private static BadManifestException bad(String text) { return new BadManifestException("file", text); }

    private BadManifestException wrong(String why) {
        int line = 1, column = 1;
        for (int k = 0; k < i && k < s.length(); k++) {
            if (s.charAt(k) == '\n') { line++; column = 1; } else column++;
        }
        return bad("JSON 이 아님: " + why + " (" + line + "줄 " + column + "칸)");
    }

    private void space() {
        while (i < s.length() && " \t\n\r".indexOf(s.charAt(i)) >= 0) i++;
    }

    private boolean take(char c) {
        if (i >= s.length() || s.charAt(i) != c) return false;
        i++;
        return true;
    }

    private Object value(int depth) throws BadManifestException {
        if (i >= s.length()) throw wrong("값이 없음");
        char c = s.charAt(i);
        if ((c == '{' || c == '[') && depth > MAX_DEPTH) throw bad("너무 깊게 겹친 값: " + MAX_DEPTH + " 겹까지");
        switch (c) {
            case '{': return object(depth);
            case '[': return array(depth);
            case '"': return string();
            case 't': return word("true", Boolean.TRUE);
            case 'f': return word("false", Boolean.FALSE);
            case 'n': return word("null", null);
            default: return number();
        }
    }

    private Object word(String w, Object v) throws BadManifestException {
        if (!s.startsWith(w, i)) throw wrong("모르는 값");
        i += w.length();
        return v;
    }

    private Map<String, Object> object(int depth) throws BadManifestException {
        Map<String, Object> out = new LinkedHashMap<>();
        i++;
        space();
        if (take('}')) return out;
        do {
            space();
            if (i >= s.length() || s.charAt(i) != '"') throw wrong("키는 따옴표로 시작해야 함");
            String k = string();
            if (out.containsKey(k)) throw bad("같은 키가 두 번: " + k);
            space();
            if (!take(':')) throw wrong("':' 가 없음");
            space();
            out.put(k, value(depth + 1));
            space();
        } while (take(','));
        if (!take('}')) throw wrong("',' 나 '}' 가 없음");
        return out;
    }

    private List<Object> array(int depth) throws BadManifestException {
        List<Object> out = new ArrayList<>();
        i++;
        space();
        if (take(']')) return out;
        do {
            space();
            out.add(value(depth + 1));
            space();
        } while (take(','));
        if (!take(']')) throw wrong("',' 나 ']' 가 없음");
        return out;
    }

    private String string() throws BadManifestException {
        StringBuilder b = new StringBuilder();
        i++;
        while (true) {
            if (i >= s.length()) throw wrong("따옴표가 닫히지 않음");
            char c = s.charAt(i++);
            if (c == '"') break;
            if (c < 0x20) { i--; throw wrong("글 안에 제어 글자"); }
            b.append(c == '\\' ? escape() : c);
        }
        // 짝 없는 대리 글자는 UTF-8 로 적을 수 없다. 파이썬은 받아들였다가 파일 이름에서는 다른 바이트로 바꿔 쓴다
        for (int k = 0; k < b.length(); k++) {
            if (!Character.isSurrogate(b.charAt(k))) continue;
            if (k + 1 >= b.length() || !Character.isSurrogatePair(b.charAt(k), b.charAt(k + 1))) throw bad("글에 짝 없는 대리 글자");
            k++;
        }
        return b.toString();
    }

    private char escape() throws BadManifestException {
        if (i >= s.length()) throw wrong("따옴표가 닫히지 않음");
        char c = s.charAt(i++);
        switch (c) {
            case '"': case '\\': case '/': return c;
            case 'b': return '\b';
            case 'f': return '\f';
            case 'n': return '\n';
            case 'r': return '\r';
            case 't': return '\t';
            case 'u': {
                int v = 0;
                for (int k = 0; k < 4; k++, i++) {
                    // Character.digit 은 다른 문자의 숫자(전각 등)도 받는다
                    int d = i < s.length() && s.charAt(i) < 0x80 ? Character.digit(s.charAt(i), 16) : -1;
                    if (d < 0) throw wrong("\\u 뒤는 16진수 넷");
                    v = v * 16 + d;
                }
                return (char) v;
            }
            default: i--; throw wrong("모르는 이스케이프");
        }
    }

    private Object number() throws BadManifestException {
        int from = i;
        take('-');
        if (!take('0') && digits() == 0) { i = from; throw wrong("모르는 값"); }
        boolean whole = true;
        if (take('.')) { whole = false; if (digits() == 0) throw wrong("소수점 뒤에 숫자가 없음"); }
        if (take('e') || take('E')) {
            whole = false;
            if (!take('+')) take('-');
            if (digits() == 0) throw wrong("지수가 없음");
        }
        if (i - from > MAX_NUMBER) throw bad("너무 긴 수: " + MAX_NUMBER + " 글자까지");
        String n = s.substring(from, i);
        if (!whole) {
            double d = Double.parseDouble(n);
            if (Double.isInfinite(d)) throw bad("너무 큰 수: " + n);   // 목록(#37)이 다시 적을 수 없는 값
            return d;
        }
        BigInteger v = new BigInteger(n);
        return v.bitLength() < Long.SIZE ? (Object) v.longValue() : v;
    }

    private int digits() {
        int from = i;
        while (i < s.length() && s.charAt(i) >= '0' && s.charAt(i) <= '9') i++;
        return i - from;
    }
}
