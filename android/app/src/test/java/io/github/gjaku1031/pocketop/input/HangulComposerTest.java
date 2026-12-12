package io.github.gjaku1031.pocketop.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * 조합기를 키보드처럼 두드려 화면에 나갈 글자를 본다. 기대값은 두벌식 자판으로 직접 친 결과.
 * 표로 된 테스트의 왼쪽은 누른 qwerty 키(대문자는 Shift), 오른쪽은 확정까지 해서 나간 글자.
 */
class HangulComposerTest {
    private final HangulComposer composer = new HangulComposer();

    /** qwerty 키를 차례로 누른 뒤 확정까지 해서, 내보낸 글자를 모두 이어 붙인다. */
    private String typeAndCommit(String keys) {
        return type(keys) + composer.commit();
    }

    /** qwerty 키를 차례로 누르고, 그동안 확정되어 나간 글자만 돌려준다. 대문자는 Shift. */
    private String type(String keys) {
        StringBuilder out = new StringBuilder();
        for (char k : keys.toCharArray()) {
            out.append(composer.input(HangulComposer.jamoFor(Character.toLowerCase(k), Character.isUpperCase(k))));
        }
        return out.toString();
    }

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({
            "dkssud,       안녕",
            "dkssudgktpdy, 안녕하세요",   // 받침 뒤에 모음이 오면 받침이 다음 음절의 초성으로 넘어간다
    })
    void 두벌식으로_친_낱말이_음절로_조합된다(String keys, String expected) {
        assertEquals(expected, typeAndCommit(keys));
    }

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({
            "dlfrj, 일거",   // ㄺ + ㅓ
            "dkswk, 안자",   // ㄵ + ㅏ
    })
    void 겹받침_뒤에_모음이_오면_뒤쪽_자음만_넘어간다(String keys, String expected) {
        assertEquals(expected, typeAndCommit(keys));
    }

    @Test
    void 이어_친_두_모음이_복모음이_된다() {
        assertEquals("황의", typeAndCommit("ghkddml"));
    }

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({
            "Rkcl, 까치",
            "dO,   얘",   // Shift+o = ㅒ
            "dP,   예",   // Shift+p = ㅖ
    })
    void 시프트를_누르면_쌍자음과_ㅒ_ㅖ가_나온다(String keys, String expected) {
        assertEquals(expected, typeAndCommit(keys));
    }

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({
            "dkE,    아ㄸ",   // ㄸ 받침은 없다
            "ekfre,  닭ㄷ",   // ㄺ 에 ㄷ 을 더한 겹받침은 없다
            "ekfrek, 닭다",
    })
    void 받침이_될_수_없는_자음은_앞_글자에_붙지_않는다(String keys, String expected) {
        assertEquals(expected, typeAndCommit(keys));
    }

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({
            "kk,  ㅏㅏ",
            "rr,  ㄱㄱ",
            "kr,  ㅏㄱ",   // 초성 없는 모음 뒤의 자음은 받침이 아니다
            "krk, ㅏ가",
    })
    void 초성_없이_친_모음과_모음_없이_친_자음은_낱자로_나간다(String keys, String expected) {
        assertEquals(expected, typeAndCommit(keys));
    }

    @Test
    void 백스페이스는_조합_중인_글자의_마지막_자모만_지운다() {
        assertEquals("안", type("dkssud"));
        assertTrue(composer.backspace());
        assertEquals("녀", composer.composing());
        assertTrue(composer.backspace());
        assertEquals("ㄴ", composer.composing());
    }

    @ParameterizedTest(name = "{0} 에서 한 번 지우면 {1}")
    @CsvSource({
            "rkqt, 갑",   // 겹받침 ㅄ → ㅂ
            "ghk,  호",   // 복모음 ㅘ → ㅗ
    })
    void 백스페이스는_겹받침과_복모음을_한_자모씩_푼다(String keys, String expected) {
        type(keys);
        composer.backspace();
        assertEquals(expected, composer.composing());
    }

    @Test
    void 조합_중이_아니면_백스페이스는_false_를_돌려_앱이_글자를_지우게_한다() {
        assertFalse(composer.backspace());

        type("r");
        composer.backspace();
        assertFalse(composer.isComposing());
        assertFalse(composer.backspace());
    }

    @Test
    void 확정하면_조합_중이던_글자를_내보내고_새로_시작한다() {
        type("gks");
        assertEquals("한", composer.commit());
        assertFalse(composer.isComposing());
        assertEquals("", composer.composing());
        assertEquals("", composer.commit());
        assertEquals("글", typeAndCommit("rmf"));
    }
}
