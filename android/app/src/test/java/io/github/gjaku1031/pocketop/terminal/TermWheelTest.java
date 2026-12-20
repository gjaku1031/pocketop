package io.github.gjaku1031.pocketop.terminal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.github.gjaku1031.pocketop.vt.GhosttyVt;

/** 폰 터미널의 마우스 휠: 보통 화면은 스크롤백, 마우스 보고는 프로그램에, 대체 화면은 화살표로. 휠이 간 곳을 적어 견준다 */
class TermWheelTest {
    private final TermWheel wheel = new TermWheel();
    private final List<String> sent = new ArrayList<>();
    private final TermWheel.Out out = new TermWheel.Out() {
        @Override public void scroll(int lines) { sent.add("scroll " + lines); }
        @Override public void report(boolean up) { sent.add(up ? "report up" : "report down"); }
        @Override public void arrow(boolean up) { sent.add(up ? "arrow up" : "arrow down"); }
    };

    private static final int NORMAL = 0, MOUSE = GhosttyVt.MODE_MOUSE,
            ALT = GhosttyVt.MODE_ALT_SCREEN | GhosttyVt.MODE_ALT_SCROLL;

    private List<String> roll(float notches, int modes) {
        sent.clear();
        wheel.wheel(notches, modes, out);
        return new ArrayList<>(sent);
    }

    @Test
    void 보통_화면에서_위로_한_칸은_스크롤백_세_줄() {
        assertEquals(List.of("scroll -3"), roll(1, NORMAL));
        assertEquals(List.of("scroll 3"), roll(-1, NORMAL));
        assertEquals(List.of("scroll -6"), roll(2, NORMAL));
    }

    @Test
    void 고해상도_휠은_한_칸이_찰_때마다() {
        assertEquals(List.of(), roll(0.5f, NORMAL));
        assertEquals(List.of("scroll -3"), roll(0.5f, NORMAL));
        assertEquals(List.of(), roll(0.25f, NORMAL));
        assertEquals(List.of("scroll -3"), roll(1f, NORMAL));   // 남은 0.25 + 1 = 1.25: 한 칸, 0.25 남음
        assertEquals(List.of("scroll -3"), roll(0.75f, NORMAL));
    }

    @Test
    void 방향을_바꾸면_모아_둔_몫은_버린다() {
        assertEquals(List.of(), roll(0.75f, NORMAL));
        assertEquals(List.of(), roll(-0.5f, NORMAL));   // 0.25 로 남지 않고 -0.5 부터
        assertEquals(List.of("scroll 3"), roll(-0.5f, NORMAL));
    }

    @Test
    void 마우스_보고를_켠_프로그램에는_칸마다_보고_한_번() {
        assertEquals(List.of("report up"), roll(1, MOUSE));
        assertEquals(List.of("report down", "report down"), roll(-2, MOUSE));
        // 대체 화면이어도 마우스 보고가 먼저다 (htop·vim)
        assertEquals(List.of("report up"), roll(1, MOUSE | ALT));
    }

    @Test
    void 보고_없는_대체_화면은_칸마다_화살표_세_번() {
        assertEquals(List.of("arrow up", "arrow up", "arrow up"), roll(1, ALT));
        assertEquals(List.of("arrow down", "arrow down", "arrow down"), roll(-1, ALT));
    }

    @Test
    void 프로그램이_1007_을_끈_대체_화면에는_아무것도_가지_않는다() {
        assertEquals(List.of(), roll(1, GhosttyVt.MODE_ALT_SCREEN));
    }

    @Test
    void 영과_NaN_은_무시() {
        assertEquals(List.of(), roll(0, NORMAL));
        assertEquals(List.of(), roll(Float.NaN, NORMAL));
        assertEquals(List.of("scroll -3"), roll(1, NORMAL));   // NaN 이 모은 몫을 망치지 않았다
    }
}
