package io.github.gjaku1031.pocketop.terminal;

import io.github.gjaku1031.pocketop.vt.GhosttyVt;

/**
 * 터미널에 굴린 마우스 휠 한 번을 어디로 보낼지 정한다. 안드로이드와 엔진을 모르는 계산이라 JVM 시험이 지킨다.
 * <p>
 * 갈래는 ghostty·xterm 과 같다. 프로그램이 마우스 보고를 켰으면(htop·vim·tmux) 휠을 프로그램에 보낸다. 보고 없이 대체 화면이면
 * (less·man) 1007 이 켜져 있을 때 위·아래 화살표로 보낸다. 대체 화면에는 스크롤백이 없다. 그 밖(보통 화면의 셸)은 스크롤백을 본다.
 * 고해상도 휠과 터치패드는 한 칸보다 작은 값을 여러 번 보내므로, 모아서 한 칸이 찰 때마다 움직인다.
 * 터미널 하나에 하나 (모은 값을 들고 있다). 메인 스레드 전용.
 */
public final class TermWheel {
    /**
     * 휠 한 칸에 움직이는 줄 수 (스크롤백과 화살표). 안드로이드 목록이 휠 한 칸에 움직이는 64dp 가 폰 터미널 글자로 세 줄쯤이고,
     * xterm·VTE 도 세 줄이다. 마우스 보고는 칸마다 한 번이다 (프로그램이 제 단위로 움직인다)
     */
    public static final int LINES_PER_NOTCH = 3;

    /** 휠이 가는 곳 셋. 한 번의 휠은 이 가운데 하나로만 간다 */
    public interface Out {
        /**
         * 화면을 스크롤백 쪽으로 옮긴다.
         *
         * @param lines 줄 수. 음수면 위(지난 출력), 양수면 아래(맨 아래 쪽)
         */
        void scroll(int lines);

        /**
         * 프로그램에 휠 보고 한 번 (단추 4·5).
         *
         * @param up 위로 굴렸으면 true
         */
        void report(boolean up);

        /**
         * 프로그램에 위·아래 화살표 한 번 (대체 화면 스크롤).
         *
         * @param up 위 화살표면 true
         */
        void arrow(boolean up);
    }

    /** 아직 한 칸이 차지 않은 몫 (부호는 마지막 방향) */
    private float rest;

    /**
     * 휠 한 번을 받는다.
     *
     * @param notches 안드로이드 AXIS_VSCROLL 값: 위로 굴리면 양수, 보통 휠의 한 칸이 1. 고해상도 휠·터치패드는 소수
     * @param modes 지금 터미널 모드 ({@link GhosttyVt#modes} 의 비트: MODE_MOUSE·MODE_ALT_SCREEN·MODE_ALT_SCROLL 을 본다)
     * @param out 휠이 갈 곳
     */
    public void wheel(float notches, int modes, Out out) {
        if (notches == 0 || Float.isNaN(notches)) return;
        // 방향을 바꾸면 반대쪽으로 모아 둔 몫은 버린다: 남은 몫 때문에 첫 칸이 늦거나 일찍 오지 않게
        if (rest != 0 && Math.signum(rest) != Math.signum(notches)) rest = 0;
        rest += notches;
        int whole = (int) rest;   // 0 쪽으로 자른다
        if (whole == 0) return;
        rest -= whole;
        boolean up = whole > 0;
        int n = Math.abs(whole);
        if ((modes & GhosttyVt.MODE_MOUSE) != 0) {
            for (int i = 0; i < n; i++) out.report(up);
        } else if ((modes & GhosttyVt.MODE_ALT_SCREEN) != 0) {
            if ((modes & GhosttyVt.MODE_ALT_SCROLL) != 0) for (int i = 0; i < n * LINES_PER_NOTCH; i++) out.arrow(up);
        } else {
            out.scroll(up ? -n * LINES_PER_NOTCH : n * LINES_PER_NOTCH);
        }
    }
}
