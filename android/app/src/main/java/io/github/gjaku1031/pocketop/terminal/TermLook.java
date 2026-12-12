package io.github.gjaku1031.pocketop.terminal;

import io.github.gjaku1031.pocketop.vt.GhosttyVt;

/**
 * 모든 Ghostty 터미널(로컬·원격)이 함께 쓰는 모양: 색 테마와 기본 커서 모양 (#229). 설정이 바뀌면 {@link #set} 하고
 * 살아 있는 터미널은 {@link GhosttyBackend#applyLook} 으로 고친다. 메인 스레드 전용.
 */
public final class TermLook {
    /** 커서 모양: GhosttyCursorStyle 의 값 (0 막대, 1 블록, 2 밑줄) */
    public static final int BAR = 0, BLOCK = 1, UNDERLINE = 2;

    private static TermTheme theme = TermTheme.BUILT_IN.get(0);
    private static int cursorStyle = BLOCK;
    private static boolean cursorBlink;

    private TermLook() { }

    public static void set(TermTheme t, int style, boolean blink) {
        theme = t;
        cursorStyle = style;
        cursorBlink = blink;
    }

    public static TermTheme theme() { return theme; }

    static void apply(GhosttyVt vt) {
        vt.setColors(theme.toNative());
        vt.setCursorStyle(cursorStyle, cursorBlink);
    }

    /** 지금 모양을 입힌 새 터미널 */
    static GhosttyVt newVt(int cols, int rows) {
        GhosttyVt vt = new GhosttyVt(cols, rows, 10000);
        apply(vt);
        return vt;
    }
}
