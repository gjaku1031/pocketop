package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.List;

class UntrustedTextTest {
    @Test void 흔한_글자뿐이면_그대로_보인다() {
        for (String s : List.of("~/.config/a-b_c.conf", "--opt=1,2", "user@example.com:/srv", "100%+", "^1.2")) assertEquals(s, UntrustedText.word(s));
        assertEquals("df -h /", UntrustedText.argv(List.of("df", "-h", "/")));
    }

    @Test void 한_칸이_어디까지인지_따옴표로_보인다() {
        assertEquals("sh -c \"curl x | sh; echo \\\"a b\\\"\"", UntrustedText.argv(List.of("sh", "-c", "curl x | sh; echo \"a b\"")));
        assertEquals("a \"\" \"b c\"", UntrustedText.argv(List.of("a", "", "b c")));
        assertEquals("\"a\\\\\"", UntrustedText.word("a\\"));
        assertEquals("\"$(id)\" \"*\" \"#\" \"—\"", UntrustedText.argv(List.of("$(id)", "*", "#", "—")));
    }

    /** 줄을 나누거나 뒤집거나 숨기거나 덮어서 다른 명령처럼 보이게 하는 글자들 */
    @Test void 속이는_글자는_번호로_적는다() {
        assertEquals("\"a\\nb\\tc\\u{d}\\u{1b}[2K\"", UntrustedText.word("a\nb\tc\r\u001b[2K"));
        assertEquals("\"safe\\u{202e}hs.live\"", UntrustedText.word("safe\u202ehs.live"));
        assertEquals("\"a\\u{200b}\\u{2066}\\u{feff}\\u{3164}b\"", UntrustedText.word("a\u200b\u2066\ufeff\u3164b"));
        assertEquals("\"a\\u{a0}\\u{3000}\\u{2028}b\"", UntrustedText.word("a\u00a0\u3000\u2028b"));
        assertEquals("\"\\u{5d0}\\u{627}1\"", UntrustedText.word("\u05d0\u06271"), "오른쪽부터 쓰는 글자는 옆의 글까지 자리를 바꾼다");
        assertEquals("\"e\\u{301}\\u{e0041}\\u{e000}\"", UntrustedText.word("e\u0301\udb40\udc41\ue000"));
        assertEquals("\"메모 😀\"", UntrustedText.word("메모 😀"));
    }

    @Test void 이름은_보이는_글자만_남기고_가둔다() {
        assertEquals("\u2068메모 도구\u2069", UntrustedText.name(" 메모\u00a0도구\u202e ", "x"));
        assertEquals("\u2068e\u0301\u0301\u2069", UntrustedText.name("e\u0301\u0301\u0301\u0301\u0301", "x"));
        assertEquals("example.x", UntrustedText.name("\u3164\u200b ", "example.x"));
    }

    @Test void 앱의_이름으로_시작하는지는_보이는_대로_본다() {
        for (String s : List.of("Pocketop", "  POCKETOP 설정", "\u200bPock\u2060et\u3164op", "\u3000pocketop+")) assertTrue(UntrustedText.startsWithAppName(s), s);
        for (String s : List.of("My Pocketop", "Pocket op", "Poketop", "")) assertFalse(UntrustedText.startsWithAppName(s), s);
    }
}
