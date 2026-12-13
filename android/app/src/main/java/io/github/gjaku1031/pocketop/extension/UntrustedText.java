package io.github.gjaku1031.pocketop.extension;

import java.util.List;
import java.util.Locale;

/**
 * 확장이 쓴 글을 사람에게 보일 때의 규칙 (규격 3.3, 8장). 확인창은 제작자가 적은 명령과 경로를 그대로 보여야 하는데,
 * 글자에는 순서를 뒤집어 그리거나 아예 안 보이는 것이 있다. 그런 글자는 번호로 적는다.
 */
final class UntrustedText {
    private static final String PLAIN = "_@%+=:,./~^-";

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

    /** 앞 글자에 덧그려지는 글자. 여럿이면 윗줄까지 덮는다 */
    private static boolean mark(int c) {
        int type = Character.getType(c);
        return type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK;
    }

    /** 명령과 경로에서 번호로 적을 글자: 안 보이는 것, 보통 빈칸처럼 보이는 것, 옆의 글을 뒤집거나 덮는 것, 글꼴마다 달리 그려지는 것 */
    private static boolean tricky(int c) {
        int type = Character.getType(c);
        byte way = Character.getDirectionality(c);
        return invisible(c) || mark(c) || Character.isSpaceChar(c) && c != ' ' || type == Character.UNASSIGNED || type == Character.PRIVATE_USE || type == Character.SURROGATE
                || way == Character.DIRECTIONALITY_RIGHT_TO_LEFT || way == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
                || way == Character.DIRECTIONALITY_ARABIC_NUMBER;
    }

    /** 명령의 한 칸이나 경로 하나. 흔한 글자뿐이면 그대로, 아니면 따옴표로 묶어 어디까지가 한 칸인지 보인다 */
    static String word(String s) {
        boolean plain = !s.isEmpty();
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0, c; i < s.length(); i += Character.charCount(c)) {
            c = s.codePointAt(i);
            if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || PLAIN.indexOf(c) >= 0)) plain = false;
            if (c == '"' || c == '\\') b.append('\\').append((char) c);
            else if (c == '\n') b.append("\\n");
            else if (c == '\t') b.append("\\t");
            else if (tricky(c)) b.append("\\u{").append(Integer.toHexString(c)).append('}');
            else b.appendCodePoint(c);
        }
        return plain ? s : b.append('"').toString();
    }

    /** 명령 (argv) 전부를 한 줄로 */
    static String argv(List<String> argv) {
        StringBuilder b = new StringBuilder();
        for (String a : argv) b.append(b.length() == 0 ? "" : " ").append(word(a));
        return b.toString();
    }

    /** 제작자가 지은 이름. 안 보이는 글자를 빼고, 다른 글의 차례를 바꾸지 못하게 가둔다. 남는 글자가 없으면 fallback */
    static String name(String s, String fallback) {
        StringBuilder b = new StringBuilder();
        int marks = 0;
        for (int i = 0, c; i < s.length(); i += Character.charCount(c)) {
            c = s.codePointAt(i);
            marks = mark(c) ? marks + 1 : 0;
            if (invisible(c) || marks > 2) continue;
            b.appendCodePoint(Character.isSpaceChar(c) ? ' ' : c);
        }
        String shown = b.toString().strip();
        return shown.isEmpty() ? fallback : '\u2068' + shown + '\u2069';   // FSI … PDI
    }

    /** 제작자가 쓴 여러 줄 글 (설명, 내린 까닭). 줄마다 {@link #name} 이라 한 줄이 다음 줄의 차례를 바꾸지 못한다 */
    static String prose(String s) {
        StringBuilder b = new StringBuilder();
        for (String line : s.split("\n", -1)) b.append(b.length() == 0 ? "" : "\n").append(name(line, ""));
        return b.toString().strip();
    }

    /** 사람 눈에 앱의 이름으로 시작하는가 (규격 3.1). 보이지 않는 글자와 앞의 빈칸은 없는 것으로 친다 */
    static boolean startsWithAppName(String name) {
        StringBuilder b = new StringBuilder();
        for (int i = 0, c; i < name.length(); i += Character.charCount(c)) {
            c = name.codePointAt(i);
            if (!invisible(c) && (b.length() > 0 || !Character.isSpaceChar(c))) b.appendCodePoint(c);
        }
        return b.toString().toLowerCase(Locale.ROOT).startsWith("pocketop");
    }
}
