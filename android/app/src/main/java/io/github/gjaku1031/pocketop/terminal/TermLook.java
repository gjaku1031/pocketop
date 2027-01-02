package io.github.gjaku1031.pocketop.terminal;

import io.github.gjaku1031.pocketop.vt.GhosttyVt;

/** 폰 터미널의 모양. 고르는 설정은 없다: 검정 바탕에 밝은 회색 글자, libghostty 의 내장 팔레트, 깜박이지 않는 블록 커서 (결정 142) */
final class TermLook {
    private static final int TEXT = 0xE6E6E6, BACKGROUND = 0x000000;
    /** 커서 색: 글자색을 따른다 */
    private static final int CURSOR = -1;
    /** 커서 모양: GhosttyCursorStyle 의 블록 (0 막대, 1 블록, 2 밑줄) */
    private static final int BLOCK = 1;

    private TermLook() { }

    /** 모양을 입힌 새 터미널 */
    static GhosttyVt newVt(int cols, int rows) {
        GhosttyVt vt = new GhosttyVt(cols, rows, 10000);
        vt.setColors(new int[]{TEXT, BACKGROUND, CURSOR});
        vt.setCursorStyle(BLOCK, false);
        return vt;
    }
}
