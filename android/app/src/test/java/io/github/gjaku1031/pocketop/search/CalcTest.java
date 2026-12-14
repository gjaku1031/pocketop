package io.github.gjaku1031.pocketop.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

/** 검색창의 계산 (#160) */
class CalcTest {
    private static void is(String answer, String typed) { assertEquals(answer, Calc.of(typed), typed); }

    @Test void 곱하기와_나누기가_먼저고_괄호가_더_먼저다() {
        is("14", "2+3*4");
        is("20", "(2+3)*4");
        is("2.5", "10/4");
        is("-4", "-2^2");
        is("512", "2^3^2");
        is("1", "1/3*3");
        is("0.3", "0.1+0.2");
        is("7", " 3 - -4 ");
    }

    @Test void 사람이_쓰는_기호와_자리_쉼표를_읽는다() {
        is("6", "2×3");
        is("6", "2x3");
        is("2", "8÷4");
        is("1235", "1,234+1");
        assertNull(Calc.of("1,23+1"));
    }

    @Test void 퍼센트는_더하고_뺄_때_왼쪽_값의_몫이다() {
        is("220", "200+10%");
        is("180", "200-10%");
        is("20", "200*10%");
        is("0.1", "10%");
    }

    @Test void 계산이_아닌_글에는_답하지_않는다() {
        for (String s : List.of("", "42", "chrome", "1+", "(1+2", "1+2)", "1 2", "1..2+1", "5/0", "0^-1", "-5")) if (!s.equals("-5")) assertNull(Calc.of(s), s);
        assertNull(Calc.of("-5"), "숫자만 친 것은 계산이 아니다");
    }

    @Test void 큰_정수는_자르지_않고_너무_크면_답하지_않는다() {
        is("15241578750190521", "123456789*123456789");
        is("1267650600228229401496703205376", "2^100");
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
            assertNull(Calc.of("9^9^9"));
            assertNull(Calc.of("9^999*9^999"));
            assertNull(Calc.of("((10^1000)^1000)^1000*((10^1000)^1000)^1000*((10^1000)^1000)^147*(10^1000)^483*10^647"), "지수가 int 끝에서 넘치는 식");
            assertNull(Calc.of("((10^-1000)^1000)^1000*((10^-1000)^1000)^1000*((10^-1000)^1000)^1000"));
            is("10", "10^1000/10^999");
            is("0", "0^1000*10^1000");
            assertNull(Calc.of("(".repeat(199) + "1"));
            assertNull(Calc.of("-".repeat(150) + "1+1"));
        });
    }
}
