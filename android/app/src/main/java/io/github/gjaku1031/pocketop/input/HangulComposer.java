package io.github.gjaku1031.pocketop.input;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.List;

/** 두벌식 한글 조합기. input()/backspace()/commit() 은 확정된 문자열을 돌려준다. */
@NotShown("한글을 조합하는 표")
public class HangulComposer {
    static final String CHO = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ";
    static final String JUNG = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ";
    static final String JONG = "\0ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ";
    static final String[][] VOWEL_PAIRS = {{"ㅗㅏ", "ㅘ"}, {"ㅗㅐ", "ㅙ"}, {"ㅗㅣ", "ㅚ"}, {"ㅜㅓ", "ㅝ"}, {"ㅜㅔ", "ㅞ"}, {"ㅜㅣ", "ㅟ"}, {"ㅡㅣ", "ㅢ"}};
    static final String[][] JONG_PAIRS = {{"ㄱㅅ", "ㄳ"}, {"ㄴㅈ", "ㄵ"}, {"ㄴㅎ", "ㄶ"}, {"ㄹㄱ", "ㄺ"}, {"ㄹㅁ", "ㄻ"}, {"ㄹㅂ", "ㄼ"},
            {"ㄹㅅ", "ㄽ"}, {"ㄹㅌ", "ㄾ"}, {"ㄹㅍ", "ㄿ"}, {"ㄹㅎ", "ㅀ"}, {"ㅂㅅ", "ㅄ"}};
    // qwerty -> 자모 (소문자, 대문자)
    static final String KEYS = "qwertyuiopasdfghjklzxcvbnm";
    static final String LOWER = "ㅂㅈㄷㄱㅅㅛㅕㅑㅐㅔㅁㄴㅇㄹㅎㅗㅓㅏㅣㅋㅌㅊㅍㅠㅜㅡ";
    static final String UPPER = "ㅃㅉㄸㄲㅆㅛㅕㅑㅒㅖㅁㄴㅇㄹㅎㅗㅓㅏㅣㅋㅌㅊㅍㅠㅜㅡ";

    private char cho, jung, jong;
    private final List<Character> keys = new ArrayList<>();

    /**
     * 두벌식 자리의 자모를 찾는다.
     *
     * @param latinLower 영문 자판의 글자 (소문자)
     * @param shift      Shift 를 눌렀으면 true (된소리·ㅒ·ㅖ)
     * @return 자모, 글자 키가 아니면 0
     */
    public static char jamoFor(char latinLower, boolean shift) {
        int i = KEYS.indexOf(latinLower);
        return i < 0 ? 0 : (shift ? UPPER : LOWER).charAt(i);
    }

    static boolean isVowel(char j) { return JUNG.indexOf(j) >= 0; }
    static String pair(String[][] t, char a, char b) {
        String k = "" + a + b;
        for (String[] p : t) if (p[0].equals(k)) return p[1];
        return null;
    }
    static char[] split(char jong) {
        for (String[] p : JONG_PAIRS) if (p[1].charAt(0) == jong) return new char[]{p[0].charAt(0), p[0].charAt(1)};
        return null;
    }

    /** @return 조합 중인 글자가 있는가 */
    public boolean isComposing() { return cho != 0 || jung != 0; }

    /** @return 조합 중인 글자 (음절이나 낱자), 없으면 "" */
    public String composing() {
        if (cho != 0 && jung != 0) return String.valueOf(syllable(cho, jung, jong));
        if (cho != 0) return String.valueOf(cho);
        if (jung != 0) return String.valueOf(jung);
        return "";
    }

    static char syllable(char c, char v, char f) {
        int ci = CHO.indexOf(c), vi = JUNG.indexOf(v), fi = f == 0 ? 0 : JONG.indexOf(f);
        return (char) (0xAC00 + (ci * 21 + vi) * 28 + fi);
    }

    /**
     * 조합 중인 것을 확정하고 비운다.
     *
     * @return 확정한 글자, 없었으면 ""
     */
    public String commit() {
        String s = composing();
        cho = jung = jong = 0;
        keys.clear();
        return s;
    }

    /**
     * 자모 하나를 넣는다. 앞 음절에 붙지 않으면 앞 음절을 확정한다 (받침이 다음 모음으로 넘어가는 것 포함).
     *
     * @param j 자모 ({@link #jamoFor} 의 값)
     * @return 이 입력으로 확정된 글자, 없으면 ""
     */
    public String input(char j) {
        StringBuilder out = new StringBuilder();
        if (isVowel(j)) {
            if (cho == 0 && jung == 0) {
                jung = j; keys.add(j);
            } else if (jong != 0) {
                char[] sp = split(jong);
                char moved;
                if (sp != null) { jong = sp[0]; moved = sp[1]; } else { moved = jong; jong = 0; }
                out.append(commit());
                cho = moved; jung = j; keys.add(moved); keys.add(j);
            } else if (jung != 0) {
                String v = pair(VOWEL_PAIRS, jung, j);
                if (v != null) { jung = v.charAt(0); keys.add(j); }
                else { out.append(commit()); jung = j; keys.add(j); }
            } else {
                jung = j; keys.add(j);
            }
        } else {
            if (jung == 0) {
                if (cho != 0) out.append(commit());
                cho = j; keys.add(j);
            } else if (cho == 0) {
                out.append(commit()); cho = j; keys.add(j);
            } else if (jong == 0) {
                if (JONG.indexOf(j) > 0) { jong = j; keys.add(j); }
                else { out.append(commit()); cho = j; keys.add(j); }
            } else {
                String f = pair(JONG_PAIRS, jong, j);
                if (f != null) { jong = f.charAt(0); keys.add(j); }
                else { out.append(commit()); cho = j; keys.add(j); }
            }
        }
        return out.toString();
    }

    /**
     * 조합 중이면 마지막 자모를 지운다.
     *
     * @return 지웠으면 true, 조합 중이 아니면 false (부른 쪽이 글자를 지운다)
     */
    public boolean backspace() {
        if (keys.isEmpty()) return false;
        List<Character> k = new ArrayList<>(keys.subList(0, keys.size() - 1));
        cho = jung = jong = 0;
        keys.clear();
        for (char c : k) input(c);
        return true;
    }
}
