package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 파이썬의 json 이 받는 것만 받는다: 사람이 본 것과 엔진이 읽은 것이 같아야 한다 */
class StrictJsonTest {
    private static Object parse(String s) throws BadManifestException { return StrictJson.parse(s.getBytes(StandardCharsets.UTF_8)); }

    private static void rejected(String s) { rejected(s.getBytes(StandardCharsets.UTF_8)); }

    private static void rejected(byte[] raw) {
        assertEquals("file", assertThrows(BadManifestException.class, () -> StrictJson.parse(raw)).problems.get(0).rule());
    }

    @Test void 값의_종류를_그대로_읽는다() throws Exception {
        Map<String, Object> want = new LinkedHashMap<>();
        want.put("글", "가\n\"\\/\u0041😀");
        want.put("수", Arrays.asList(0L, -12L, new BigInteger("9223372036854775808"), 1.0, -2.5e3));
        want.put("참", true);
        want.put("거짓", false);
        want.put("없음", null);
        want.put("빈", List.of(Map.of(), List.of()));
        Object got = parse(" { \"글\" : \"가\\n\\\"\\\\\\/\\u0041\\ud83d\\ude00\",\r\n\t\"수\":[0,-12,9223372036854775808,1.0,-2.5e+3],"
                + "\"참\":true,\"거짓\":false,\"없음\":null,\"빈\":[{}, [ ]] } \n");
        assertEquals(want, got);
        assertEquals(List.copyOf(want.keySet()), List.copyOf(((Map<?, ?>) got).keySet()));
    }

    /** 안드로이드의 org.json 이 받아들이는 것들이 들어 있다 */
    @ParameterizedTest
    @ValueSource(strings = {"", " ", "{", "[1", "{\"a\":1,}", "[1,]", "{a:1}", "{'a':1}", "{\"a\"=1}", "{\"a\":1;\"b\":2}", "// 주석\n{}", "{} #", "/* */{}",
            "{\"a\":b}", "TRUE", "nul", "NaN", "Infinity", "-", "01", "+1", "1.", ".5", "1e", "0x10", "\"열림", "\"줄\n바꿈\"", "\"\\x41\"", "\"\\u00g0\"",
            "\"\\u００４１\"", "\"\\u12\"", "{}{}", "[1 2]", "{\"a\":1 \"b\":2}", "\u00a0{}", "{\"id\":\"a\",\"id\":\"b\"}", "[{\"a\":1,\"\\u0061\":1}]"})
    void JSON_이_아니면_거절한다(String s) { rejected(s); }

    @Test void 글자_꼴이_어긋나면_거절한다() {
        rejected(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, '{', '}'});
        rejected("\"é\"".getBytes(StandardCharsets.ISO_8859_1));
        rejected(new byte[] {'"', (byte) 0xC0, (byte) 0x80, '"'});                    // 길게 적은 NUL
        rejected(new byte[] {'"', (byte) 0xED, (byte) 0xA0, (byte) 0x80, '"'});       // UTF-8 로 적은 대리 글자
        for (String lone : List.of("\\ud800", "\\udc80", "\\ude00\\ud83d", "a\\ud83d")) rejected(("\"" + lone + "\"").getBytes(StandardCharsets.UTF_8));
    }

    @Test void 상한까지만_받는다() throws Exception {
        byte[] full = ("\"" + "a".repeat(StrictJson.MAX_BYTES - 2) + "\"").getBytes(StandardCharsets.UTF_8);
        assertEquals(StrictJson.MAX_BYTES - 2, ((String) StrictJson.parse(full)).length());
        rejected(("\"" + "a".repeat(StrictJson.MAX_BYTES - 1) + "\"").getBytes(StandardCharsets.UTF_8));
        assertTrue(parse("[".repeat(StrictJson.MAX_DEPTH) + "1" + "]".repeat(StrictJson.MAX_DEPTH)) instanceof List);
        rejected("[".repeat(StrictJson.MAX_DEPTH + 1) + "]".repeat(StrictJson.MAX_DEPTH + 1));
        rejected("[".repeat(200_000));
        assertEquals(new BigInteger("9".repeat(StrictJson.MAX_NUMBER)), parse("9".repeat(StrictJson.MAX_NUMBER)));
        rejected("9".repeat(StrictJson.MAX_NUMBER + 1));
        assertEquals(1e308, parse("1e308"));
        for (String huge : List.of("1e309", "-1e999", "{\"x-a\": 1.5E+400}")) rejected(huge);
    }
}
