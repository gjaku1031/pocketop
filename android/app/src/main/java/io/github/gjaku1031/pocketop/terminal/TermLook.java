package io.github.gjaku1031.pocketop.terminal;

import io.github.gjaku1031.pocketop.vt.GhosttyVt;

/**
 * 모든 Ghostty 터미널(로컬·원격)이 함께 쓰는 모양: 색 테마와 커서 모양. 커서는 깜박이지 않는 블록 하나다 (커서 설정은 0.6.0 에서 없앴다, 결정 114). 테마가 바뀌면 {@link #set} 하고
 * 살아 있는 터미널은 {@link GhosttyBackend#applyLook} 으로 고친다. 메인 스레드 전용.
 */
public final class TermLook {
    /** 커서 모양: GhosttyCursorStyle 의 블록 (0 막대, 1 블록, 2 밑줄) */
    private static final int BLOCK = 1;

    private static TermTheme theme = TermTheme.BUILT_IN.get(0);

    private TermLook() { }

    /**
     * 색 테마를 바꾼다. 살아 있는 터미널은 {@link GhosttyBackend#applyLook} 으로 고친다
     * @param t 들어 있는 테마 가운데 하나
     */
    public static void set(TermTheme t) { theme = t; }

    /**
     * 지금 색 테마.
     *
     * @return 들어 있는 테마 가운데 하나 (처음에는 기본)
     */
    public static TermTheme theme() { return theme; }

    static void apply(GhosttyVt vt) {
        vt.setColors(theme.toNative());
        vt.setCursorStyle(BLOCK, false);
    }

    /** 지금 모양을 입힌 새 터미널 */
    static GhosttyVt newVt(int cols, int rows) {
        GhosttyVt vt = new GhosttyVt(cols, rows, 10000);
        apply(vt);
        return vt;
    }
}
