package io.github.gjaku1031.pocketop;

import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.TopBarLine;

/** 폰 덱 오른쪽 칸(#464 부터 절반)의 시계 글자 (#72) */
final class SideClock {
    private SideClock() { }

    /**
     * 예: {@code 11.28 05:49 (토)}, 영어면 {@code 11.28 05:49 (Sat)}. 모니터 상단 바 시계({@link TopBarLine#clock})와 같은 꼴:
     * 한국 시간(11-27, #32), 24시간제, 한국어 요일은 한 글자 (사용자 12-05: 영문 대문자 SAT 대신)
     */
    static String format(long ms) { return TopBarLine.clock(ms, Texts.locale()); }
}
