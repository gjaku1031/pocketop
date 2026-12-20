package io.github.gjaku1031.pocketop.input;

import android.view.KeyEvent;

/** 키 하나의 값({@link KeyStroke}, 안드로이드 {@link KeyEvent}) → {@link HangulInput.Key} 값. 판단은 하지 않고 옮기기만 한다. */
public final class HangulKeys {
    private HangulKeys() { }

    /**
     * 안드로이드 키를 한글 입력의 키로 옮긴다.
     *
     * @param e           안드로이드 키
     * @param ctrlLatched 폰 화면 Ctrl 타일로 눌러 둔 Ctrl
     * @param altLatched  폰 화면 Alt 타일로 눌러 둔 Alt
     * @return 한글 입력의 키
     */
    public static HangulInput.Key of(KeyEvent e, boolean ctrlLatched, boolean altLatched) { return of(KeyStroke.of(e), ctrlLatched, altLatched); }

    /**
     * 키 값을 한글 입력의 키로 옮긴다: 글자·빈칸·지우기·한/영·수식키·그 밖으로 가르고 누름·반복·수식키를 붙인다.
     *
     * @param s           키 값
     * @param ctrlLatched 폰 화면 Ctrl 타일로 눌러 둔 Ctrl
     * @param altLatched  폰 화면 Alt 타일로 눌러 둔 Alt
     * @return 한글 입력의 키 (ACTION_MULTIPLE 도 뗌으로)
     */
    public static HangulInput.Key of(KeyStroke s, boolean ctrlLatched, boolean altLatched) {
        int k = s.code();
        HangulInput.Key key;
        if (k >= KeyEvent.KEYCODE_A && k <= KeyEvent.KEYCODE_Z) key = HangulInput.Key.letter((char) ('a' + (k - KeyEvent.KEYCODE_A)));
        else if (k == KeyEvent.KEYCODE_SPACE) key = HangulInput.Key.SPACE;
        else if (k == KeyEvent.KEYCODE_DEL) key = HangulInput.Key.DEL;
        else if (k == KeyEvent.KEYCODE_LANGUAGE_SWITCH || k == KeyEvent.KEYCODE_KANA) key = HangulInput.Key.LANG;
        else if (s.modifier()) key = HangulInput.Key.MODIFIER;
        else key = HangulInput.Key.OTHER;
        // ACTION_MULTIPLE 도 뗌처럼 다룬다: 조합·확정을 하지 않는다 (예전 네 경로가 ACTION_DOWN 에서만 조합했다)
        if (!s.down()) key = key.up();
        if (s.repeat() > 0) key = key.repeat(s.repeat());
        if (s.shift()) key = key.shift();
        if (s.ctrl()) key = key.ctrl();
        if (s.alt()) key = key.alt();
        if (s.meta()) key = key.meta();
        if (ctrlLatched) key = key.ctrlLatched();
        if (altLatched) key = key.altLatched();
        return key;
    }
}
