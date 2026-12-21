package io.github.gjaku1031.pocketop.terminal;

import android.content.Context;
import android.view.KeyEvent;
import android.view.View;

/**
 * 터미널 엔진 추상화. 폰 터미널과 세션은 이 인터페이스만 사용한다.
 * 구현: GhosttyBackend (libghostty-vt + PTY: 폰 터미널의 셸. 모니터 터미널은 앞 판에서 없앴다).
 *
 * 좌표 규칙: col/row 는 0부터. row 는 "화면 행"(0..rows-1) 또는 "절대 행"(스크롤백은 음수).
 * 픽셀 좌표는 createView()가 돌려준 View 기준.
 */
public interface TerminalBackend {

    /** 세션 쪽 사건을 받는 쪽 (폰 터미널 화면). 모두 메인 스레드에서 부른다. */
    interface Listener {
        /** 셸이 끝났다. 화면은 다시 띄울지 닫을지 정한다. */
        void onSessionEnded();
        /**
         * 셸이 끝났다. 끝 코드를 아는 쪽이 부른다. 따로 쓰지 않으면 {@link #onSessionEnded()} 와 같다.
         *
         * @param code 셸의 종료 값 (죽인 신호면 음수이거나 128 넘는 값)
         */
        default void onSessionEnded(int code) { onSessionEnded(); }
        /**
         * 프로그램이 OSC 52 로 클립보드에 쓰라고 했다.
         *
         * @param text 쓸 글 (빈 글은 오지 않는다)
         */
        void onCopyRequested(String text);
    }

    // ---- 세션 ----
    /**
     * 세션은 유지한 채 콜백 대상을 바꿈 (Activity 재생성 시)
     *
     * @param l 새 콜백 대상
     */
    void setListener(Listener l);
    /** 셸을 띄우고 출력을 읽기 시작한다. 우분투가 있으면 그 안의 bash, 없으면 안드로이드 셸이다. */
    void start();
    /** 셸을 끝내고 화면을 비운 새 셸을 띄운다. 붙은 View 는 그대로 새 화면을 그린다. */
    void restart();
    /** 셸에 SIGHUP 을 보내고 PTY 를 닫는다. 그 뒤에 오는 출력·종료 알림은 버린다. */
    void finish();
    /**
     * 셸이 우분투 안에서 돌고 있다 (우분투가 없으면 안드로이드 셸이 대신 뜬다)
     *
     * @return 우분투 안의 셸이면 참
     */
    default boolean inGuest() { return false; }

    // ---- 화면 ----
    /**
     * 표시할 디스플레이의 Context로 View 생성(세션은 유지되고 다시 붙는다)
     *
     * @param displayContext 표시할 디스플레이의 Context (폰 화면)
     * @return 새 터미널 View (앞의 View 는 더 그리지 않는다)
     */
    View createView(Context displayContext);
    /**
     * 그 View 가 지금 붙어 있는 View 일 때만 뗀다 (Activity 교체 순서 대비)
     *
     * @param v 떼려는 View ({@link #createView} 가 준 것)
     */
    void releaseView(View v);
    /**
     * 글자 크기를 바꾼다. 칸 크기가 바뀌어 격자와 PTY 크기도 다시 정해진다.
     *
     * @param px 글자 크기 (픽셀)
     */
    void setTextSize(int px);
    /**
     * 글꼴을 바꾼다 (보통 글꼴, 굵게·기울임은 흉내 내거나 따로 준다).
     *
     * @param tf 고정폭 글꼴
     */
    void setTypeface(android.graphics.Typeface tf);

    // ---- 입력 ----
    /**
     * 글을 셸에 친 것처럼 보낸다 (붙여넣기 꼴로 감싸지 않는다).
     *
     * @param text 보낼 글 (UTF-8 로 보낸다)
     */
    void write(String text);
    /**
     * 키 누름을 프로그램이 켠 키보드 꼴로 바꿔 보낸다.
     *
     * @param keyCode 안드로이드 키코드
     * @param e       키 사건 (메타 상태·글자를 읽는다)
     * @return 터미널이 받았으면 참 (화면이 더 넘기지 않는다)
     */
    boolean keyDown(int keyCode, KeyEvent e);
    /**
     * 키 뗌을 보낸다 (Kitty 키보드 프로토콜이 켜졌을 때만 바이트가 나간다).
     *
     * @param keyCode 안드로이드 키코드
     * @param e       키 사건
     * @return 터미널이 받았으면 참
     */
    boolean keyUp(int keyCode, KeyEvent e);
    /**
     * 방향키 등 특수키 (KeyEvent.KEYCODE_*)
     *
     * @param keyCode 보낼 키 (메타 없이 누른 것으로 친다)
     */
    void sendKey(int keyCode);

    // ---- 기하 ----
    /**
     * 칸 너비.
     *
     * @return 픽셀 (소수일 수 있다)
     */
    float cellWidth();
    /**
     * 줄 높이.
     *
     * @return 픽셀
     */
    int lineHeight();
    /**
     * 지금 격자의 칸 수.
     *
     * @return 칸 수 (2 이상)
     */
    int columns();
    /**
     * 지금 격자의 줄 수.
     *
     * @return 줄 수 (2 이상)
     */
    int rows();
    /**
     * 커서의 칸.
     *
     * @return 0 부터의 칸 번호
     */
    int cursorCol();
    /**
     * 화면 행 기준
     *
     * @return 0 부터의 화면 행
     */
    int cursorRow();
    /**
     * 스크롤 위치: 0 = 맨 아래, 음수 = 스크롤백으로 올라간 줄 수
     *
     * @return 0 이면 맨 아래, 음수면 올라간 줄 수
     */
    int topRow();
    /**
     * 스크롤백을 줄 단위로 옮긴다.
     *
     * @param lines 옮길 줄 수 (음수면 위로, 과거 쪽)
     */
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
    /**
     * 프로그램이 마우스 보고를 켰는지 (켰으면 끌기·휠을 프로그램에 보낸다).
     *
     * @return 켰으면 참
     */
    boolean isMouseTracking();
    /**
     * 프로그램이 대체 화면(vim·less 같은 전체 화면 프로그램)을 쓰는지.
     *
     * @return 대체 화면이면 참
     */
    boolean isAlternateBuffer();

    /**
     * 줄 선택(더블클릭). 화면 행 기준 입력, 반환 {c1, 절대r1, c2, 절대r2} 또는 null
     *
     * @param col       칸
     * @param screenRow 화면 행
     * @return {c1, 절대 r1, c2, 절대 r2}, 고를 줄이 없으면 null
     */
    int[] selectLine(int col, int screenRow);

    /**
     * 두 칸 사이의 글을 꺼낸다 (절대 행 기준, 끝 포함).
     *
     * @param col1 시작 칸
     * @param row1 시작 절대 행 (스크롤백은 음수)
     * @param col2 끝 칸
     * @param row2 끝 절대 행
     * @return 글, 없으면 빈 글
     */
    String getText(int col1, int row1, int col2, int row2);
}
