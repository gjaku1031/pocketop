package io.github.gjaku1031.pocketop.text;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import io.github.gjaku1031.pocketop.R;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 두 언어의 글과 게스트 언어 (#10) */
class TextsTest {
    @Test void 언어마다_그_글이_나온다() {
        assertEquals("폰 터미널", Texts.get(R.string.home_phone_terminal));
        assertEquals("셸 권한: 연결 중", Texts.get(R.string.usage_shell, Texts.get(R.string.shell_connecting)));
        TestTexts.use("en");
        assertEquals("Phone terminal", Texts.get(R.string.home_phone_terminal));
        assertEquals("Shell access: connecting", Texts.get(R.string.usage_shell, Texts.get(R.string.shell_connecting)));
    }

    @Test void 게스트_언어는_앱_글과_같은_언어다() {
        assertEquals("ko_KR.UTF-8", GuestLanguage.lang());
        assertEquals("ko:en", GuestLanguage.language());
        assertEquals("ko", GuestLanguage.code());
        TestTexts.use("en");
        assertEquals("en_US.UTF-8", GuestLanguage.lang());
        assertEquals("en_US", GuestLanguage.language());
        assertEquals("en", GuestLanguage.code());
    }

    @Test void 따옴표_안의_빈칸은_남는다() {
        assertEquals(" · a  b, ", TestTexts.unescape("\" · a  b, \""));
        assertEquals("a b", TestTexts.unescape("  a \n  b "));
        assertEquals("“a” \"b\" c's", TestTexts.unescape("“a” \\\"b\\\" c\\'s"));
    }

    /** 이름이 빠진 것은 lint(MissingTranslation)도 잡지만, 차례와 끼울 자리는 여기서 본다 */
    @Test void 두_언어의_이름과_차례와_끼울_자리가_같다() {
        Map<String, String> en = TestTexts.all("en"), ko = TestTexts.all("ko");
        assertEquals(new ArrayList<>(en.keySet()), new ArrayList<>(ko.keySet()));
        for (String name : en.keySet()) assertEquals(slots(en.get(name)), slots(ko.get(name)), name);
    }

    @Test void 영어_글에는_한글이_없다() {
        TestTexts.all("en").forEach((name, s) -> assertFalse(s.matches("(?s).*[ㄱ-ㅎㅏ-ㅣ가-힣].*"), name + ": " + s));
    }

    /** 앱은 통신 방식을 재지 않고, 5G 를 쓰는 사람에게도 맞지 않는 말이다. 화면에는 '모바일 통신'·'모바일 데이터' 로 쓴다 */
    @Test void 화면의_글에_LTE_가_없다() {
        for (String language : new String[]{"en", "ko"})
            TestTexts.all(language).forEach((name, s) -> assertFalse(s.matches("(?s).*(?<![A-Za-z])LTE(?![A-Za-z]).*"), language + " " + name + ": " + s));
    }

    private static List<String> slots(String s) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile("%\\d+\\$[,.\\d]*[a-z]").matcher(s);
        while (m.find()) out.add(m.group());
        Collections.sort(out);
        return out;
    }
}
