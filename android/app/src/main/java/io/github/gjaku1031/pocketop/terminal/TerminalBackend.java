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

    /** xterm 마우스 버튼 코드 */
    int MOUSE_LEFT = 0, MOUSE_MIDDLE = 1, MOUSE_RIGHT = 2, MOUSE_LEFT_MOVED = 32, MOUSE_WHEEL_UP = 64, MOUSE_WHEEL_DOWN = 65;

    interface Listener {
        void onSessionEnded();
        /** 끝 코드를 아는 쪽이 부른다 (죽인 신호면 음수이거나 128 넘는 값). 따로 쓰지 않으면 위와 같다 */
        default void onSessionEnded(int code) { onSessionEnded(); }
        void onCopyRequested(String text);
        /**
         * 프로그램이 데스크탑 알림을 냈다 (OSC 9·777, libghostty-vt 가 읽음). title 은 없으면 "" (OSC 9 는 본문만 있다).
         * 폰 터미널은 herdr 의 에이전트 알림만 herdr 알림으로 넘긴다 (ADR-0029 결정 5, #412). pocketop-herdr 로 띄운 herdr 의 알림은
         * 게스트 거르개가 먼저 빼내 여기 오지 않는다 (herdr/GuestAlerts)
         */
        default void onNotification(String title, String body) { }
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
    boolean hasView();
    void setTextSize(int px);
    void setTypeface(android.graphics.Typeface tf);

    // ---- 입력 ----
    void write(String text);
    boolean keyDown(int keyCode, KeyEvent e);
    boolean keyUp(int keyCode, KeyEvent e);
    /** 방향키 등 특수키 (KeyEvent.KEYCODE_*) */
    void sendKey(int keyCode);
    /** 폰 화면의 Ctrl/Alt 고정 버튼 상태 */
    void setLatchedModifiers(boolean ctrl, boolean alt);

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

    // ---- 모드 ----
    boolean isMouseTracking();
    boolean isAlternateBuffer();
    /** col/row 는 1부터(xterm 규칙), 화면 행 기준 */
    void sendMouse(int button, int col1, int row1, boolean pressed);

    /** 줄 선택(더블클릭). 화면 행 기준 입력, 반환 {c1, 절대r1, c2, 절대r2} 또는 null */
    int[] selectLine(int col, int screenRow);

    /** 절대 행 기준, 끝 포함 */
    String getText(int col1, int row1, int col2, int row2);
}
