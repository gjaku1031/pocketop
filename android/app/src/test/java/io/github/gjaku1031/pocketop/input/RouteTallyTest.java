package io.github.gjaku1031.pocketop.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * 키 갈래 세기 (#391): 키가 어디로 갔는지를 글자 없이 종류만 센 줄. 문라이트에서 키가 안 될 때
 * 키가 SYSTEM(안드로이드)으로 샜는지 PC 로 갔는지를 로그 한 줄로 본다.
 */
class RouteTallyTest {
    private final RouteTally tally = new RouteTally();

    @Test void 십초가_지나기_전에는_줄이_없다() {
        assertNull(tally.count(KeyRoute.Kind.STREAM, 0));
        assertNull(tally.count(KeyRoute.Kind.STREAM, 9_999));
    }

    @Test void 십초가_지나면_그때까지_센_것을_한_줄로_많은_순서대로() {
        tally.count(KeyRoute.Kind.STREAM, 0);
        tally.count(KeyRoute.Kind.SYSTEM, 1_000);
        tally.count(KeyRoute.Kind.STREAM, 2_000);
        assertEquals("키 갈래 10.5초: STREAM 3 · SYSTEM 1", tally.count(KeyRoute.Kind.STREAM, 10_500));
        assertNull(tally.count(KeyRoute.Kind.STREAM, 11_000), "센 것을 비우고 새로 센다");
    }

    @Test void 지금까지_센_것을_바로_꺼낼_수_있다() {
        // 잡기를 바꾸기 직전에 키가 어디로 갔는지 (잡기 켬·끔 줄 바로 앞에)
        assertNull(tally.flush(0), "센 것이 없으면 줄도 없다");
        tally.count(KeyRoute.Kind.SYSTEM, 0);
        tally.count(KeyRoute.Kind.SYSTEM, 400);
        assertEquals("키 갈래 1.2초: SYSTEM 2", tally.flush(1_200));
        assertNull(tally.flush(1_300));
    }

    @Test void 줄에는_키_글자가_없다() {
        tally.count(KeyRoute.Kind.GUI, 0);
        String line = tally.count(KeyRoute.Kind.GUI, 10_000);
        assertFalse(line.matches(".*KEYCODE.*|.*\\d{2,} .*"), line);
    }

    @Test void 십초보다_짧은_구간의_줄은_10_이상을_뭉뚱그린다() {
        // 잡기를 바꾸기 직전의 짧은 구간: 정확한 수가 방금 친 글(비밀번호)의 길이를 드러낼 수 있다
        for (int i = 0; i < 12; i++) tally.count(KeyRoute.Kind.STREAM, i * 100);
        tally.count(KeyRoute.Kind.SYSTEM, 1_500);
        assertEquals("키 갈래 2.0초: STREAM 10+ · SYSTEM 1", tally.flush(2_000));
        for (int i = 0; i < 12; i++) tally.count(KeyRoute.Kind.STREAM, 10_000 + i * 100);
        assertEquals("키 갈래 10.0초: STREAM 13", tally.count(KeyRoute.Kind.STREAM, 20_000), "10초를 채운 줄은 그대로");
    }
}
