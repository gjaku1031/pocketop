package io.github.gjaku1031.pocketop.terminal;

import android.content.Context;
import android.view.KeyEvent;
import android.view.View;

/**
 * 터미널 엔진 추상화. 폰 터미널과 세션은 이 인터페이스만 사용한다.
 * 구현: GhosttyBackend (libghostty-vt + PTY: 폰 터미널의 셸. 모니터 터미널은 #412 ② 에서 없앴다).
 *
 * 좌표 규칙: col/row 는 0부터. row 는 "화면 행"(0..rows-1) 또는 "절대 행"(스크롤백은 음수).
 * 픽셀 좌표는 createView()가 돌려준 View 기준.
 */
public interface TerminalBackend {

    interface Listener {
        void onSessionEnded();
        /** 끝 코드를 아는 쪽이 부른다 (죽인 신호면 음수이거나 128 넘는 값). 따로 쓰지 않으면 위와 같다 */
        default void onSessionEnded(int code) { onSessionEnded(); }
        void onCopyRequested(String text);
    }

    // ---- 세션 ----
    /** 세션은 유지한 채 콜백 대상을 바꿈 (Activity 재생성 시) */
    void setListener(Listener l);
    void start();
    void restart();
    void finish();
    /** 셸이 우분투 안에서 돌고 있다 (우분투가 없으면 안드로이드 셸이 대신 뜬다) */
    default boolean inGuest() { return false; }

    // ---- 화면 ----
    /** 표시할 디스플레이의 Context로 View 생성(세션은 유지되고 다시 붙는다) */
    View createView(Context displayContext);
    /** 그 View 가 지금 붙어 있는 View 일 때만 뗀다 (Activity 교체 순서 대비) */
    void releaseView(View v);
    void setTextSize(int px);
    void setTypeface(android.graphics.Typeface tf);

    // ---- 입력 ----
    void write(String text);
    boolean keyDown(int keyCode, KeyEvent e);
    boolean keyUp(int keyCode, KeyEvent e);
    /** 방향키 등 특수키 (KeyEvent.KEYCODE_*) */
    void sendKey(int keyCode);

    // ---- 기하 ----
    float cellWidth();
    int lineHeight();
    int columns();
    int rows();
    int cursorCol();
    /** 화면 행 기준 */
    int cursorRow();
    /** 스크롤 위치: 0 = 맨 아래, 음수 = 스크롤백으로 올라간 줄 수 */
    int topRow();
    void scrollBy(int lines);
    /**
     * 터미널 뷰 위에서 굴린 마우스 휠 한 번. 스크롤백을 볼지, 프로그램에 보낼지는 {@link TermWheel} 이 터미널 모드로 정한다.
     *
     * @param notches 안드로이드 AXIS_VSCROLL 값: 위로 굴리면 양수, 한 칸이 1 (고해상도 휠·터치패드는 소수)
     * @param x 뷰 안의 가로 픽셀 (마우스 보고에 실을 칸)
     * @param y 뷰 안의 세로 픽셀
     * @param meta 안드로이드 메타 상태 (KeyEvent.META_*): 마우스 보고에 Shift·Ctrl·Alt 를 싣는다
     */
    void wheel(float notches, float x, float y, int meta);

    // ---- 모드 ----
    boolean isMouseTracking();
    boolean isAlternateBuffer();

    /** 줄 선택(더블클릭). 화면 행 기준 입력, 반환 {c1, 절대r1, c2, 절대r2} 또는 null */
    int[] selectLine(int col, int screenRow);

    /** 절대 행 기준, 끝 포함 */
    String getText(int col1, int row1, int col2, int row2);
}
