package io.github.gjaku1031.pocketop;

import android.content.Context;
import android.view.KeyEvent;
import android.view.View;

import io.github.gjaku1031.pocketop.terminal.TerminalBackend;

/** 가짜 터미널 백엔드: 세션이 시킨 일(시작·새 셸·끝내기)을 세고, 지금 누가 듣는지 적어 둔다 */
public class FakeTerminal implements TerminalBackend {
    public int starts, restarts, finishes;
    public Listener listener;
    /** Pocketop 이 화면에 찍은 말 */
    public final java.util.List<String> notices = new java.util.ArrayList<>();

    /** 셸이 끝났다고 지금 듣는 쪽에 알린다 (exit) */
    public void shellExits() { listener.onSessionEnded(); }

    @Override public void setListener(Listener l) { listener = l; }
    @Override public void start() { starts++; }
    @Override public void restart() { restarts++; }
    @Override public void finish() { finishes++; }
    @Override public void notice(String text) { notices.add(text); }

    @Override public View createView(Context displayContext) { return null; }
    @Override public void releaseView(View v) { }
    @Override public void setTextSize(int px) { }
    @Override public void setTypeface(android.graphics.Typeface tf) { }
    @Override public void write(String text) { }
    @Override public boolean keyDown(int keyCode, KeyEvent e) { return false; }
    @Override public boolean keyUp(int keyCode, KeyEvent e) { return false; }
    @Override public float cellWidth() { return 10; }
    @Override public int lineHeight() { return 20; }
    @Override public int columns() { return 80; }
    @Override public int rows() { return 24; }
    @Override public int cursorCol() { return 0; }
    @Override public int cursorRow() { return 0; }
    @Override public int topRow() { return 0; }
    @Override public void scrollBy(int lines) { }
    @Override public void wheel(float notches, float x, float y, int meta) { }
    @Override public boolean isMouseTracking() { return false; }
    @Override public boolean isAlternateBuffer() { return false; }
    @Override public int[] selectLine(int col, int screenRow) { return null; }
    @Override public String getText(int col1, int row1, int col2, int row2) { return ""; }
}
