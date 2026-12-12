package io.github.gjaku1031.pocketop.shellinput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 셸 길의 수와 걸린 시간 (ADR-0037): 단계별로 견줄 수 있게 내는지 */
class InputTallyTest {
    @Test void 걸린_시간은_2배씩_커지는_칸의_윗값으로_낸다() {
        InputTally.Spans s = new InputTally.Spans();
        assertEquals("없음", s.text());
        for (int i = 0; i < 98; i++) s.add(300_000);   // 0.3ms → 0.256 이상 0.512 미만 칸
        s.add(3_000_000);                              // 3ms → 4.096 미만 칸
        s.add(40_000_000);                             // 40ms
        assertEquals(100, s.count());
        assertEquals(0.512, s.atMost(0.5), 1e-9);
        assertEquals(4.096, s.atMost(0.99), 1e-9);
        assertEquals("100번 중앙 ≤0.512 · p99 ≤4.096 · 최대 40.000 ms", s.text());
    }

    @Test void 아주_짧거나_긴_시간도_칸에_든다() {
        InputTally.Spans s = new InputTally.Spans();
        s.add(-5);          // 시계가 같아 음수는 없지만 있어도 0 으로
        s.add(0);
        s.add(999);
        assertEquals(0.001, s.atMost(1), 1e-9, "1µs 미만");
        s.add(3_600_000_000_000L);   // 한 시간: 마지막 칸
        assertEquals((1L << 25) / 1000.0, s.atMost(1), 1e-9);
    }

    @Test void 상주의_수는_지운_때부터의_차로_낸다() {
        InputTally t = new InputTally();
        assertTrue(t.text().startsWith("상주가 보냄 모름"));
        t.relay(new int[]{10, 9, 300, 150, 0, 0, 2, 1});
        assertTrue(t.text().startsWith("상주가 보냄 키 누름 10 · 키 뗌 9 · 이동·휠 300 · 묶음 끝 150 · 보내지 못함 0 · 커널이 버림 0 · 독점 안 한 장치의 키 사건 2 · 단축키 1 |"), t.text());
        t.rxKeyDown = 10;
        t.keyDown = 10;
        t.keyToLink.add(1_000);
        t.reset();
        assertEquals(0, t.rxKeyDown);
        assertEquals(0, t.keyDown);
        assertEquals(0, t.keyToLink.count());
        t.relay(new int[]{13, 12, 300, 160, 1, 0, 2, 1});
        assertTrue(t.text().startsWith("상주가 보냄 키 누름 3 · 키 뗌 3 · 이동·휠 0 · 묶음 끝 10 · 보내지 못함 1 ·"), t.text());
    }

    @Test void 한_줄에_단계마다의_수가_있다() {
        InputTally t = new InputTally();
        t.rxKeyDown = 4; t.rxKeyUp = 3; t.rxRel = 20; t.rxSyn = 12; t.late = 1;
        t.keyDown = 4; t.keyUp = 3; t.keyRepeat = 7; t.keyLifted = 1; t.keyDropped = 0;
        t.moves = 5; t.moveSamples = 9; t.buttons = 2; t.wheels = 1; t.mouseDropped = 0;
        t.toPhone = 2; t.noRoute = 1;
        String text = t.text();
        assertTrue(text.contains("연결이 받음 키 누름 4 · 키 뗌 3 · 이동·휠 20 · 묶음 끝 12 · 늦게 와 버림 1"), text);
        assertTrue(text.contains("키보드가 냄 누름 4 · 뗌 3 · 반복 7 · 억지 뗌 1 · 버림 0"), text);
        assertTrue(text.contains("마우스가 냄 이동 5 (묶인 보고 9) · 버튼 2 · 휠 1 · 받지 않음 0"), text);
        assertTrue(text.contains("폰으로 2 · 길 없음 1"), text);
        assertTrue(text.contains("키 상주→연결 없음, 연결→메인 없음"), text);
        assertFalse(text.contains("\n"));
    }
}
