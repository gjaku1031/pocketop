package io.github.gjaku1031.pocketop.gui;

/**
 * 메인 프로세스와 데스크탑 서비스({@link GuiService}, {@code :wayland})가 Binder 로 주고받는 것의 번호. 데스크탑 서비스는 판마다 다르고
 * (docs/avf/DESIGN.md "앱 안의 이음새") 메인 쪽은 하나다: 어느 판의 서비스나 이 번호에 답한다. 싣는 값은 {@link GuiClient} 가 부르는 자리에 있다
 */
public final class DesktopCodes {
    static final String TAG = "PocketopGui";
    public static final int T_SURFACE = 1, T_CLEAR = 2, T_MOVE = 3, T_BUTTON = 4, T_AXIS = 5, T_KEY = 6, T_QUIT = 7, T_COMMIT = 8, T_PREEDIT = 9, T_AUDIO = 10, T_CMD = 11, T_PACE = 13, T_REFRESH = 14, T_OPEN = 15, T_WATCH = 16, T_PACESETTER = 17, T_CLIPBOARD = 18, T_INSTALLED = 20, T_KEYBOARD_LAYOUT = 21, T_DESKTOP = 23, T_AWAIT_FIELD = 24, T_GUEST_VOLUME = 25,
            /** 폰 출력 (폰 화면을 데스크탑의 둘째 출력으로): 크기·배치 글, Surface, 터치와 폰 위의 마우스 이동(0 누름·1 뗌·2 움직임) */
            T_PHONE_OUTPUT = 26, T_PHONE_SURFACE = 27, T_PHONE_DOWN = 28, T_PHONE_UP = 29, T_PHONE_MOVE = 30,
            /** 폰 출력을 켠다(1)·끈다(0) */
            T_PHONE_ON = 31,
            /** 커서의 모션 블러: 켬 1, 끔 0. 31 은 둘째 화면의 켜고 끄기가 쓴다 */
            T_CURSOR_BLUR = 32;   // 12 는 없앤 T_APP(브라우저/데스크탑 고르기), 22 는 없앤 T_FRONT(확장의 모니터 앱)
    /**
     * 메인 프로세스의 받는 쪽 Binder({@link GuiClient}) 에 보내는 것: 데스크탑에서 복사한 글 (UTF-8 바이트. 넘기지 않는 것을 복사했으면 null), 브라우저 앞으로 끝남, 데스크탑 상태 ({@link #DESKTOP_UP} 등),
     * 폰 출력의 상태 ({@link #PHONE_ABSENT} 등), 두 출력의 배치 ({@code PhoneOutputLayout.line}. 모르면 null)
     */
    public static final int T_GUEST_CLIPBOARD = 2, T_BROWSER_SHOWN = 3, T_DESKTOP_STATE = 4, T_PHONE_STATE = 6, T_PHONE_LAYOUT = 7;   // 1 은 없앤 T_GUEST_CURSOR(커서 그림), 5 는 없앤 T_FRONT_SHOWN
    /**
     * 폰 출력의 상태 (T_PHONE_STATE). 아직 듣지 못함(데스크탑 서비스가 없음) / 그림을 기다림 / 폰 화면에 보임 / 올릴 수 없음 (까닭은 logcat)
     */
    public static final int PHONE_ABSENT = -1, PHONE_WAITING = 0, PHONE_SHOWN = 1, PHONE_FAILED = 2;
    /**
     * {@link #T_DESKTOP_STATE} 의 값: 데스크탑이 떴다(중첩 KWin 이 wayland-1 에서 받는다), 띄우는 중(처음이든 끝나서 다시든),
     * 잇달아 끝나 그만 띄움 ({@link DesktopRestarts}). 모니터 안내(MonitorNotice)가 읽는다
     */
    public static final int DESKTOP_UP = 1, DESKTOP_STARTING = 0, DESKTOP_GAVE_UP = 2;
    /** 지금 판의 Pocketop 이 이 폰에서 켜져 있어 띄우지 않았다 (avf 판만 보낸다) */
    public static final int DESKTOP_OTHER_APP = 3;
    /** 우분투가 꺼져 있다: 누가 껐고 죽은 것이 아니다 / 우분투를 켜지 못했거나 화면을 잇지 못했다: 되풀이해 죽은 것은 아니다 (둘 다 avf 판만 보낸다) */
    public static final int DESKTOP_UBUNTU_OFF = 4, DESKTOP_FAILED = 5;
    /** 폰의 메모리가 모자라 우분투를 켜지 못했다 / 돌다가 모자라 껐다 (둘 다 avf 판만 보낸다). 앞의 것은 모자란 양(MB)을 {@link #DESKTOP_MB_SHIFT} 만큼 밀어 함께 싣는다 */
    public static final int DESKTOP_NO_ROOM = 6, DESKTOP_RAN_OUT = 7, DESKTOP_MB_SHIFT = 8;

    private DesktopCodes() { }
}
