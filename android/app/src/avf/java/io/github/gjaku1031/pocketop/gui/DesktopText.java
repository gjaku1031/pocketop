package io.github.gjaku1031.pocketop.gui;

/** Pocketop 이 조합한 글자와 키보드 배열을 게스트의 KWin 에 넣는다. 아직 없음 (카드 avf-clip-ime) */
final class DesktopText {
    /** 조합이 끝난 글자 */
    void commit(String text) { }

    /** 조합 중인 글자. 빈 글이면 조합이 없어졌다 */
    void preedit(String text) { }

    /** 앱 메뉴의 검색칸이 글자를 받을 때까지 기다린다 */
    void awaitField() { }

    /** 키를 풀 XKB 배열 */
    void layout(String xkb) { }
}
