package io.github.gjaku1031.pocketop.connectrace;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** 예열용 가짜 연결 (#271): 진짜 고리가 가짜 표로 꽂기 → 걸기 → 이김까지 간다 (경주 길을 정말 지나는지) */
class RehearsalTest {
    @Test void 돌린_만큼_이긴다() {
        assertEquals(20, Rehearsal.run(120, 20));
        assertEquals(1, Rehearsal.run(120, 1));
    }

    @Test void 목표가_달라도_이긴다() {
        for (int hz : new int[] { 30, 60, 90, 100, 144, 165, 240, 360 }) assertEquals(3, Rehearsal.run(hz, 3), hz + "Hz");
    }
}
