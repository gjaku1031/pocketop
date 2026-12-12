package io.github.gjaku1031.pocketop.extension;

import java.util.Locale;

/** 확장이 쓴 글을 다루는 규칙: 보이지 않는 글자로 이름을 꾸미지 못하게 한다 */
final class UntrustedText {
    private UntrustedText() { }

    /**
     * 화면에 보이지 않는 글자: 제어 글자, 꼴 바꿈 글자(글 방향, 폭 없는 빈칸), 빈칸처럼 그려지는 한글 채움 글자, 변형 고르기.
     * 검사 도구(tools/ci/ext-manifest-check.py)의 invisible() 과 같은 모음이다
     */
    static boolean invisible(int c) {
        int type = Character.getType(c);
        return type == Character.CONTROL || type == Character.FORMAT || c == 0x034F || c == 0x115F || c == 0x1160
                || c == 0x17B4 || c == 0x17B5 || c >= 0x180B && c <= 0x180D || c == 0x3164 || c == 0xFFA0
                || c >= 0xFE00 && c <= 0xFE0F || c >= 0xE0000 && c <= 0xE0FFF;
    }

    private static boolean space(int c) { return Character.isSpaceChar(c); }

    /** 사람 눈에 앱의 이름으로 시작하는가 (규격 3.1). 보이지 않는 글자와 앞의 빈칸은 없는 것으로 친다 */
    static boolean startsWithAppName(String name) {
        StringBuilder b = new StringBuilder();
        name.codePoints().filter(c -> !invisible(c)).dropWhile(UntrustedText::space).forEach(b::appendCodePoint);
        return b.toString().toLowerCase(Locale.ROOT).startsWith("pocketop");
    }
}
