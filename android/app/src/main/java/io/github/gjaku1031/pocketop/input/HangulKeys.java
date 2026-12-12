package io.github.gjaku1031.pocketop.input;

import android.view.KeyEvent;

/** 안드로이드 {@link KeyEvent} → {@link HangulInput.Key} 값. 판단은 하지 않고 옮기기만 한다. */
public final class HangulKeys {
    private HangulKeys() { }

    /** @param ctrlLatched·altLatched 폰 덱 Ctrl·Alt 타일로 눌러 둔 수식키 */
    public static HangulInput.Key of(KeyEvent e, boolean ctrlLatched, boolean altLatched) {
        int k = e.getKeyCode();
        HangulInput.Key key;
        if (k >= KeyEvent.KEYCODE_A && k <= KeyEvent.KEYCODE_Z) key = HangulInput.Key.letter((char) ('a' + (k - KeyEvent.KEYCODE_A)));
        else if (k == KeyEvent.KEYCODE_SPACE) key = HangulInput.Key.SPACE;
        else if (k == KeyEvent.KEYCODE_DEL) key = HangulInput.Key.DEL;
        else if (k == KeyEvent.KEYCODE_LANGUAGE_SWITCH || k == KeyEvent.KEYCODE_KANA) key = HangulInput.Key.LANG;
        else if (KeyEvent.isModifierKey(k)) key = HangulInput.Key.MODIFIER;
        else key = HangulInput.Key.OTHER;
        // ACTION_MULTIPLE 도 뗌처럼 다룬다: 조합·확정을 하지 않는다 (예전 네 경로가 ACTION_DOWN 에서만 조합했다)
        if (e.getAction() != KeyEvent.ACTION_DOWN) key = key.up();
        if (e.getRepeatCount() > 0) key = key.repeat(e.getRepeatCount());
        if (e.isShiftPressed()) key = key.shift();
        if (e.isCtrlPressed()) key = key.ctrl();
        if (e.isAltPressed()) key = key.alt();
        if (e.isMetaPressed()) key = key.meta();
        if (ctrlLatched) key = key.ctrlLatched();
        if (altLatched) key = key.altLatched();
        return key;
    }
}
