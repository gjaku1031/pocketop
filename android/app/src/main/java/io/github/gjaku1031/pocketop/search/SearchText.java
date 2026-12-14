package io.github.gjaku1031.pocketop.search;

import io.github.gjaku1031.pocketop.input.HangulComposer;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.text.Normalizer;
import java.util.Locale;

/**
 * 친 글과 이름 견주기 (#160). 한/영을 바꾸지 않고 쳐도 찾는다: 친 자판 그대로의 영문과, 그 자판으로 친 한글을 함께 견준다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
final class SearchText {
    private SearchText() { }

    @NotShown("견주는 표") private static final String CHO = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ";
    /** 맞지 않음 */
    static final int NONE = -1;
    private static final int WORDS = 1, INSIDE = 2, WORD = 3, PREFIX = 4, SAME = 5;

    /** 견줄 꼴: 소문자, 빈칸 없이 */
    static String plain(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFC).toLowerCase(Locale.ROOT).replace(" ", "");
    }

    /** 영문 자판으로 친 글자들을 두벌식으로 친 글 ("zmfha" → "크롬") */
    static String hangul(String latin) {
        HangulComposer c = new HangulComposer();
        StringBuilder out = new StringBuilder();
        for (char ch : latin.toCharArray()) {
            char lower = Character.toLowerCase(ch);
            if (lower >= 'a' && lower <= 'z') out.append(c.input(HangulComposer.jamoFor(lower, lower != ch)));
            else out.append(c.commit()).append(ch);
        }
        return out.append(c.commit()).toString();
    }

    /** 클수록 잘 맞는다. 안 맞으면 {@link #NONE}. q 는 {@link #plain} 을 지난 글 */
    static int score(String q, SearchItem it) {
        if (q.isEmpty()) return NONE;
        int s = name(q, it.title());
        if (it.kind() == SearchItem.Kind.WINDOW) s = Math.max(s, name(q, it.sub()));
        if (s != NONE) return s;
        for (String w : it.words().split("\\s+")) if (q.length() > 1 && plain(w).startsWith(q)) return WORDS;
        return NONE;
    }

    private static int name(String q, String name) {
        String t = plain(name);
        if (t.equals(q)) return SAME;
        if (t.startsWith(q) || initials(t).startsWith(q)) return PREFIX;
        for (String w : name.split("[\\s\\-_.()]+")) if (plain(w).startsWith(q)) return WORD;
        return t.contains(q) || initials(t).contains(q) ? INSIDE : NONE;
    }

    /** 한글은 첫소리만, 나머지는 그대로 ("크롬" → "ㅋㄹ") */
    @NotShown("견주는 범위") private static String initials(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) b.append(c >= '가' && c <= '힣' ? CHO.charAt((c - '가') / 588) : c);
        return b.toString();
    }
}
