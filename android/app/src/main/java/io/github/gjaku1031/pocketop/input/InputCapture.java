package io.github.gjaku1031.pocketop.input;

import android.util.Log;
import android.view.KeyEvent;

import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 입력 잡기 module: 키보드·마우스 잡기, 모니터 앱을 바꾼 단축키, 키 갈래({@link KeyRoute}), 키 잡기({@link KeyGrab}),
 * Pocketop 커서 보임 규칙을 쥔다. 바깥은 사건만 알린다: 잡아라·놓아라({@link #grab}·{@link #toggleMouse}·{@link #toggleKeyboard}),
 * 쉰다·돌아왔다({@link #paused}·{@link #resumed}), 포커스({@link #focus}), 폰 터미널 열림·닫힘({@link #phoneTerminal}),
 * 키 하나({@link #route}). 안드로이드 쪽(포인터 캡처·unbuffered 받기·키 잡기)은 port({@link Host}, {@link KeyGrab}) 뒤다 (JVM 시험).
 * <p>
 * 진짜 뗌이 오지 않는 때(잡기를 놓음, 쉬어 감, 포커스를 잃음, 폰 터미널이 열리고 닫힘, 모니터 모달이 뜸)에는 모니터 앱에 눌러 둔 것을 뗀다
 * ({@link Apps#releaseInput}: 데스크탑에 눌린 키와 문라이트 PC 의 키, {@link Host#liftMouse}: 마우스 버튼). 키가 눌린 채 남는 버그(F-19 등)가 이 사건들 사이에서 났다.
 * <p>
 * <b>입력을 셸에서 읽는 길</b> (ADR-0037, port {@link Shell}): 무엇을 쥘지를 여기서 정해 말한다. 모니터 화면이 떠 있고 폰 터미널이 닫혀 있을
 * 때, 잡고 있는 종류만이다. 잡기와 상주의 상태는 한 곳에서만 바뀐다: Ctrl+Alt+Shift+K 는 상주가 키보드를 보고 있으면 상주가 받아 알리고
 * ({@link #shellState}), 아니면 지금처럼 여기서 뒤집는다. 그 길이 없거나 꺼져 있으면 port 는 빈 것이고 아래 규칙은 지금과 같다.
 * Activity 하나에 하나 (새 Activity 는 둘 다 잡은 채 시작한다). 메인 스레드 전용.
 */
public final class InputCapture {
    private static final String TAG = "Pocketop";   // 폰 화면(PocketopActivity)과 같은 태그

    /** 잡기를 바꾼 것 (F-40: 잡기가 왜 꺼졌는지 몰라 원인 찾기가 늦었다 → 바꿀 때마다 무엇이 바꿨는지 로그 한 줄) */
    @NotShown("로그")
    public enum Cause {
        TILE("타일"), SHORTCUT("단축키"), AUTO("자동"), COMMAND("명령");
        final String label;
        Cause(String label) { this.label = label; }
    }

    /** 안드로이드 쪽 (Activity): 포인터 캡처와 그 밖의 화면 일 */
    public interface Host {
        /** 폰 화면의 root 에 포커스를 주고 포인터를 잡는다 (unbuffered 받기도 다시 청한다) */
        void capturePointer();
        /**
         * 폰 화면을 만진 뒤: root 로 포커스를 되돌린다.
         *
         * @param pointer true 면 풀린 포인터 캡처도 다시 잡는다 (마우스 잡기가 켜져 있을 때)
         */
        void refocus(boolean pointer);
        /** 포인터 캡처를 푼다 (폰 화면의 마우스로) */
        void releasePointer();
        /**
         * 디버그 원 그리기({@code debug mouse circle})를 멈춘다.
         *
         * @param why 멈춘 까닭 (로그에만)
         */
        void stopCircle(@NotShown("로그") String why);
        /** 데스크탑으로 조합 중이던 한글을 확정한다 (키보드를 놓으면 그 뒤 키가 안드로이드로 간다) */
        void flushText();
        /** Pocketop 커서 보임을 규칙({@link #pocketopCursor})대로 다시 정한다 (마우스 잡기를 바꿈) */
        void updateCursor();
        /** 마우스가 갈 곳이 곧 바뀌거나 뗌이 오지 않게 된다 (모니터 모달, 마우스를 놓음, 포커스를 잃음, 폰 터미널): 누르고 있던 버튼을 지금 갈 곳에서 뗀다 ({@code MouseController.retarget}) */
        void liftMouse();
    }

    /** 모니터 앱 쪽 ({@link MonitorApps}) */
    public interface Apps {
        /** 진짜 뗌이 오지 않을 때 데스크탑과 스트림 PC 에 눌러 둔 것을 뗀다 ({@link MonitorApps#releaseInput}) */
        void releaseInput();
        /**
         * 키 갈래 판단에 지금 모니터 앱을 적는다 ({@link MonitorApps#fillRoute}).
         *
         * @param in 채울 키 갈래의 입력
         */
        void fillRoute(KeyRoute.Input in);
        /** Ctrl+Alt+Shift+Q: 다음 모니터 앱으로 ({@link MonitorApps#switchNext}) */
        void switchNext();
        /** 데스크탑의 Ctrl+Alt+Shift+D: 폰 출력을 켜고 끈다 */
        default void togglePhoneOutput() { }
        /** @return 문라이트이고 보이는 커서가 영상 속 PC 커서인가 ({@code StreamInput.pocketopCursor()} 가 false) */
        boolean pcCursor();
        /** @return 로그에 붙일 지금 모니터 앱의 이름 */
        String appId();
    }

    /** 사용자가 놓고 잡는 단축키(Ctrl+Alt+Shift+K)로 키보드를 어떻게 했나. 앱의 말이나 끊김으로 바뀐 상태는 {@link #NONE} 이다 (입력 상주가 알린다) */
    public enum Chord { NONE, RELEASED, GRABBED }

    /**
     * 입력을 셸에서 읽는 길 ({@code shellinput.ShellInput}, ADR-0037). 종류는 {@link #KEYBOARD}·{@link #MOUSE} 비트다 (선에도 이 값 그대로, {@code shellinput.InputWire}).
     * 그 길이 꺼져 있거나 상주에 붙지 못했으면 말해도 아무 일도 없다
     */
    public interface Shell {
        /** 장치의 종류 (비트). {@link #WATCH_KEYBOARD} 는 키보드를 쥐지 않고 놓고 잡는 단축키만 지켜보라는 것 */
        int KEYBOARD = 1, MOUSE = 2, WATCH_KEYBOARD = 4;

        /**
         * 그 종류의 장치를 쥐어 달라. 키보드를 놓은 동안은 {@link #WATCH_KEYBOARD} 다: 상주가 그 단축키를
         * 지켜보게. 같은 말은 받는 쪽이 거른다
         *
         * @param kinds {@link #KEYBOARD}·{@link #MOUSE}·{@link #WATCH_KEYBOARD} 비트, 0 이면 모두 놓아라
         */
        void want(int kinds);
        /**
         * 그 길로 눌러 둔 그 종류의 키·버튼을 지금 뗀다. 그 뗌은 다른 키와 같은 입구({@link #route})로 온다.
         *
         * @param kinds {@link #KEYBOARD}·{@link #MOUSE} 비트
         */
        void lift(int kinds);
    }

    private static final Shell NO_SHELL = new Shell() {
        @Override public void want(int kinds) { }
        @Override public void lift(int kinds) { }
    };

    private final Host host;
    private final Apps apps;
    private Shell shell = NO_SHELL;
    /** 모니터 화면이 떠 있다: 셸 길은 그때만 쥔다 (폰만 쓸 때 키보드는 앞에 있는 앱의 것이다) */
    private boolean monitorUp;
    /** 상주가 키보드를 보고 있다 (Ctrl+Alt+Shift+K 를 상주가 받는다) · 키보드를 독점했다 (그 키가 셸 길로 온다) · 마우스를 독점했다 (그 버튼도) */
    private boolean relaySees, relayHolds, relayHoldsMouse;
    /** 상주가 알린 단축키에 잡기를 맞추는 중: 그 사이의 잡기 바뀜은 상주에 다시 말하지 않고 끝난 뒤 한 번 말한다 */
    private boolean syncing;
    /** 키 잡기 (adapter 고르기 뒤라 던지지 않는다) */
    private final KeyGrab.Logged keys;
    /** 키 갈래 세기의 시각 (uptime ms) */
    private final java.util.function.LongSupplier clock;
    private boolean mouse = true, keyboard = true;
    /** 폰 터미널이 열려 있음: 키는 모두 그쪽, 마우스는 폰의 것이라 포인터를 잡지 않고 닫을 때 되돌린다 */
    private boolean phoneTerminal;
    /** 모니터에서 다른 앱의 창이 우리 창을 가렸다: 안드로이드의 마우스라야 누를 수 있어 그동안 포인터를 잡지 않는다 */
    private boolean covered;
    /** 사용자가 마우스를 마지막으로 잡은 때 ({@link #clock}) */
    private long grabbedAt = Long.MIN_VALUE;
    /** 폰 화면이 앞에 있다 ({@link #resumed} 부터 {@link #paused} 까지) */
    private boolean front;
    /** 모니터 앱을 바꾼 단축키의 글자 키(Q)가 아직 눌려 있으면 그 키 번호, 아니면 KEYCODE_UNKNOWN */
    private int switchKey = KeyEvent.KEYCODE_UNKNOWN;
    /** 모니터 모달이 떠 있다: 모니터 앱으로 가던 키와 마우스가 모달로 간다 */
    private boolean monitorModal;
    /** 모니터 모달이 삼킨 키 가운데 아직 눌려 있는 것: 모달이 닫힌 뒤의 반복과 뗌도 먹는다 */
    private final java.util.Set<Integer> modalKeys = new java.util.HashSet<>();
    /** 키 갈래를 종류만 센다: 10초마다·잡기를 바꾸기 직전에 한 줄 */
    private final RouteTally routeTally = new RouteTally();

    /**
     * 키보드·마우스를 잡은 상태로 만든다. 메인 스레드에서만 쓴다.
     *
     * @param host  안드로이드 쪽 (Activity)
     * @param apps  모니터 앱 쪽
     * @param keys  키 잡기 (로그를 남기는 감싸개)
     * @param clock 키 갈래 세기의 시계 (uptime ms)
     */
    public InputCapture(Host host, Apps apps, KeyGrab.Logged keys, java.util.function.LongSupplier clock) {
        this.host = host;
        this.apps = apps;
        this.keys = keys;
        this.clock = clock;
    }

    /** 잡기가 바뀜을 듣는 쪽: Activity 의 Pocketop 커서, 폰 화면 상태 모으기 (폰 화면이 보이는 동안만). 메인 스레드 */
    private final java.util.List<Runnable> observers = new java.util.concurrent.CopyOnWriteArrayList<>();

    /**
     * 마우스·키보드 잡기가 바뀌면 부를 것을 단다. 메인 스레드에서 불린다.
     *
     * @param r 부를 것
     */
    public void addObserver(Runnable r) { observers.add(r); }

    /**
     * 단 것을 뗀다.
     *
     * @param r {@link #addObserver} 에 준 것
     */
    public void removeObserver(Runnable r) { observers.remove(r); }

    private void changed() { for (Runnable r : observers) r.run(); }

    // ================= 읽기 =================
    /** @return 마우스를 잡고 있는가. 잡기를 켜 두었어도 모니터가 다른 창에 가려 돌려준 동안에는 false ({@link #monitorCovered}) */
    public boolean mouse() { return mouse && !covered; }
    /** @return 키보드 잡기가 켜져 있는가 */
    public boolean keyboard() { return keyboard; }

    /**
     * Pocketop 커서를 보일 수 있다: 마우스 잡기 && 문라이트 PC 커서가 아님. 보임은 이 규칙으로만 정한다.
     * 모니터 모달이 떠 있으면 문라이트에서도 보인다: 마우스가 PC 로 가지 않아 PC 커서는 서 있고, 모달의 버튼을 가리킬 것이 있어야 한다.
     * 모니터가 다른 창에 가려 있으면 안드로이드의 커서가 움직이므로 우리 것은 숨긴다
     */
    boolean pocketopCursor() { return mouse() && (monitorModal || !apps.pcCursor()); }

    /** @return 모니터 모달이 떠 있는가 */
    public boolean monitorModal() { return monitorModal; }

    // ================= 잡아라 · 놓아라 =================
    /** 키보드·마우스를 잡은 상태로 (꺼져 있던 것만 켠다) */
    void grab(Cause why) {
        if (!keyboard) toggleKeyboard(why);
        if (!mouse) setMouse(true, why);
    }

    /**
     * 마우스를 잡고 있으면 놓고, 아니면 잡는다.
     *
     * @param why 무엇이 바꿨나 (로그)
     */
    public void toggleMouse(Cause why) { setMouse(!mouse(), why); }

    /**
     * 마우스 잡기를 켜거나 끈다. 바꾸기 전 키 갈래 셈과 바꾼 까닭을 로그에 남긴다. 모니터가 가려 돌려준 동안에 켜면 가려져 있어도 잡고
     * (가려졌다는 짐작보다 사용자의 말이 먼저다), 끄면 가린 창이 없어져도 잡지 않는다.
     *
     * @param on  잡으려면 true
     * @param why 무엇이 바꿨나 (로그)
     */
    public void setMouse(boolean on, Cause why) {
        if (on ? mouse() : !mouse) return;
        logRoutes(routeTally.flush(clock.getAsLong()));   // 바꾸기 전 키가 어디로 갔는지가 바꾼 줄 바로 앞에
        // 끄기 전에: 셸 길로 누르고 있던 버튼의 뗌이 아직 켜진 잡기를 지나 모니터 앱에 닿는다 (끈 뒤에는 받지 않는다)
        if (!on) {
            shell.lift(Shell.MOUSE);
            host.liftMouse();   // 안드로이드가 주던 버튼: 포인터 캡처를 풀면 그 뗌은 폰의 것이다
        }
        mouse = on;
        if (on && why != Cause.AUTO) {
            covered = false;
            grabbedAt = clock.getAsLong();
        }
        Log.i(TAG, "마우스 잡기 " + (mouse ? "켬" : "끔") + " (" + why.label + ")");
        if (on) capturePointer();
        else {
            host.stopCircle("마우스 잡기 끔");
            host.releasePointer();
            apps.releaseInput();
        }
        host.updateCursor();
        tellShell();
        changed();
    }

    /**
     * 키보드 잡기를 뒤집는다. 놓으면 데스크탑으로 조합 중이던 한글을 확정하고 눌러 둔 키를 뗀다.
     *
     * @param why 무엇이 바꿨나 (로그)
     */
    public void toggleKeyboard(Cause why) {
        logRoutes(routeTally.flush(clock.getAsLong()));
        // 끄기 전에: 셸 길로 눌러 둔 키의 뗌이 아직 켜진 잡기를 지나 모니터 앱에 닿는다 (끈 뒤의 뗌은 안드로이드 몫이라 닿지 않는다).
        // 한글 조합기가 그 뗌을 보고, 그 길의 눌린 표와 반복도 같이 비워진다
        if (keyboard) shell.lift(Shell.KEYBOARD);
        keyboard = !keyboard;
        Log.i(TAG, "키보드 잡기 " + (keyboard ? "켬" : "끔") + " (" + why.label + ")");
        if (!keyboard) { host.flushText(); apps.releaseInput(); }
        keys.set(keyboard);
        tellShell();
        changed();
    }

    /** 문라이트의 Ctrl+Alt+Shift+K: 키보드와 마우스를 함께 놓거나 잡는다. 하나라도 놓여 있으면 둘 다 잡는다 */
    void toggleBoth(Cause why) {
        boolean grab = !(keyboard && mouse());
        if (keyboard != grab) toggleKeyboard(why);
        setMouse(grab, why);
        Log.i(TAG, "문라이트 단축키 K → 키보드·마우스 " + (grab ? "잡음" : "놓음"));
    }

    // ================= 화면의 사건 =================
    /**
     * 쉬어 간다 (onPause): 키 잡기를 끈다 (켠 채면 다른 앱에서도 ⌘ 조합을 Pocketop 이 가져간다). 폰 화면을 끄면(전원 버튼) 문라이트 연결은
     * 이어지지만 키의 뗌은 오지 않는다: 앱에 눌러 둔 것을 뗀다.
     * <p>
     * 상주가 키보드를 독점하고 있으면 떼지 않는다 (ADR-0037): 다른 앱을 열어도 모니터에 치던 키가 이어지고, 뗌은 그 길로 온다.
     * 상주가 독점을 미룬 키보드(쥐라고 할 때 눌린 키가 있었다)의 키는 안드로이드가 준 것이라 이 틈에 눌린 채 남을 수 있다:
     * 드물고, 그 키를 다시 누르면 풀린다. 마우스 버튼도 상주가 마우스를 쥐었으면 그대로 둔다: 창을 끌던 손이 이어진다
     */
    public void paused() {
        keys.set(false);
        liftAndroid();
        front = false;
        if (covered) tellShell();
    }

    /** 안드로이드가 주던 키와 버튼의 뗌이 오지 않게 됐다: 눌러 둔 것을 뗀다. 상주가 쥔 종류는 그 길로 뗌이 오니 둔다 */
    private void liftAndroid() {
        if (!relayHoldsMouse) host.liftMouse();
        if (!relayHolds) apps.releaseInput();
    }

    /**
     * 다시 앞에 왔다 (onResume). 창 포커스가 그대로면 onWindowFocusChanged 가 오지 않으므로 여기서도 다시 잡는다:
     * 키 잡기 (`am start`·알림으로 쉬었다 오면 ⌘ 조합이 시스템으로 갔다, F-19)와 풀린 포인터 캡처 (폰 화면을 껐다 켠 뒤).
     * 폰 터미널이 열려 있으면 포인터는 두지 않는다: 포커스는 폰 터미널 것이고, 마우스 잡기는 닫을 때 되돌린다
     */
    public void resumed() {
        if (keyboard) keys.set(true);
        if (!phoneTerminal) host.refocus(mouse());
        front = true;
        if (covered) tellShell();
    }

    /**
     * 창 포커스가 바뀌었다: 얻으면 다시 잡고, 잃으면 눌러 둔 것을 뗀다.
     *
     * @param has 포커스를 얻었으면 true
     */
    public void focus(boolean has) {
        if (has) {
            if (mouse) capturePointer();
            if (keyboard) keys.set(true);
        } else {
            liftAndroid();
            host.stopCircle("포커스 잃음");
        }
    }

    /** 폰 화면을 만진 뒤: 포커스가 다른 뷰로 가면 잡은 마우스 이벤트가 그 뷰로 가서 사라진다 → root 로 되돌린다 */
    public void touched() { if (!phoneTerminal) host.refocus(mouse()); }

    /** 모니터 화면을 새로 띄웠다: 마우스를 잡고 있으면 포인터를 다시 잡는다 */
    public void monitorShown() { if (mouse) capturePointer(); }

    /** 포인터를 잡는다. 폰 터미널이 열려 있거나 모니터가 가려져 있으면 두었다가 끝날 때 잡는다 */
    private void capturePointer() { if (!phoneTerminal && !covered) host.capturePointer(); }

    /**
     * 모니터에서 다른 앱의 창이 우리 창을 가렸다 (DeX 를 처음 쓰는 폰의 안내, F-205). {@link #monitorUncovered} 까지 마우스를 안드로이드에
     * 돌려준다: 잡은 채로는 그 창을 누를 수 없어 빠져나올 길이 없다. 키보드 잡기는 그대로다.
     *
     * @param since 가려지기 시작한 때 (uptime ms). 그 뒤에 사용자가 마우스를 잡았으면 그대로 둔다
     * @return 잡고 있던 마우스를 돌려줬으면 true
     */
    public boolean monitorCovered(long since) {
        if (covered || grabbedAt >= since) return false;
        if (front) shell.lift(Shell.KEYBOARD);
        if (mouse) {
            shell.lift(Shell.MOUSE);
            host.liftMouse();
        }
        setCovered(true);
        return mouse;
    }

    /** 모니터를 가린 창이 없어졌거나 모니터 화면이 닫혔다: 잡기가 켜져 있으면 마우스를 다시 잡는다 */
    public void monitorUncovered() { if (covered) setCovered(false); }

    private void setCovered(boolean up) {
        covered = up;
        Log.i(TAG, "모니터가 다른 창에 " + (up ? "가려짐" : "가려지지 않음") + (mouse ? up ? ": 마우스를 안드로이드에" : ": 마우스를 모니터 앱으로" : ""));
        if (mouse && !phoneTerminal) {
            if (up) host.releasePointer();
            else host.capturePointer();
        }
        host.updateCursor();
        tellShell();
        changed();
    }

    /**
     * 모니터 화면이 떠 있는지가 바뀌었다 (띄우려 한 뒤와 닫은 뒤): 셸 길은 모니터 화면이 있을 때만 쥔다.
     *
     * @param shown 모니터 화면이 떠 있으면 true
     */
    public void monitor(boolean shown) {
        if (shown == monitorUp) return;
        monitorUp = shown;
        tellShell();
    }

    /**
     * 폰 터미널이 열리거나 닫혔다: 열려 있는 동안 키·마우스는 폰 터미널 것이라 앱에 눌러 둔 것을 뗀다.
     * 포인터 캡처는 창의 것이라 화면을 바꿔도 남으므로 열 때 푼다. 닫으면 마우스를 잡고 있었을 때만 다시 잡는다.
     * 마우스 잡기(사용자가 고른 것)·키보드 잡기·키 잡기는 그대로다
     *
     * @param open 열렸으면 true
     */
    public void phoneTerminal(boolean open) {
        // 열기 전에: 셸 길로 눌러 둔 것의 뗌이 폰 터미널이 아니라 모니터 앱에 닿게
        if (open) {
            shell.lift(Shell.KEYBOARD | Shell.MOUSE);
            host.liftMouse();
        }
        phoneTerminal = open;
        if (mouse) {
            if (open) host.releasePointer();
            else capturePointer();
        }
        apps.releaseInput();
        tellShell();
    }

    /**
     * 모니터 모달이 뜨거나 닫혔다 (결정 41): 떠 있는 동안 모니터 앱으로 가던 키와 마우스는 모달의 것이다.
     * 뜰 때 앱에 눌러 둔 키와 버튼을 뗀다: 그 뗌은 모달이 받아 앱에 가지 않고, 게스트는 뗌이 올 때까지 그 키를 되풀이한다.
     * 마우스 버튼은 뜰 때도 닫힐 때도, 갈 곳이 바뀌기 전에 뗀다
     *
     * @param up 떴으면 true
     */
    public void monitorModal(boolean up) {
        if (up == monitorModal) return;
        host.liftMouse();
        if (up) apps.releaseInput();
        monitorModal = up;
        Log.i(TAG, "모니터 모달 " + (up ? "뜸: 키와 마우스는 모달로" : "닫힘: 키와 마우스는 모니터 앱으로"));
        host.updateCursor();
        changed();
    }

    // ================= 입력을 셸에서 읽는 길 =================
    /**
     * 셸 길을 잇는다 (Activity 가 만들어질 때 한 번).
     *
     * @param s 입력을 셸에서 읽는 길
     */
    public void shell(Shell s) { shell = s; }

    /**
     * 상주가 알린 것이 바뀌었다 ({@code shellinput.InputClient} 의 seesKeyboard·holdsKeyboard·holdsMouse, 단축키는 {@link Chord}). 사용자가 Ctrl+Alt+Shift+K 로 놓거나
     * 쥔 것(chord)은 지금 길의 K 와 같은 결과로 잡기에 옮긴다: 데스크탑은 키보드만, 문라이트는 키보드와 마우스를 함께. 뒤집는 것이
     * 아니라 그 값으로 놓는 것이라 두 번 와도 같다. 그 밖의 바뀜(연결이 끊김, 화면이 잠겨 놓음)에는 잡기가 그대로다
     *
     * @param seesKeyboard  상주가 키보드를 보고 있다 (단축키를 상주가 받는다)
     * @param holdsKeyboard 상주가 키보드를 독점했다 (그 키가 셸 길로 온다)
     * @param holdsMouse    상주가 마우스를 독점했다 (그 이동과 버튼이 셸 길로 온다)
     * @param chord         사용자가 단축키로 한 것, 아니면 {@link Chord#NONE}
     */
    public void shellState(boolean seesKeyboard, boolean holdsKeyboard, boolean holdsMouse, Chord chord) {
        relaySees = seesKeyboard;
        relayHolds = holdsKeyboard;
        relayHoldsMouse = holdsMouse;
        if (chord == Chord.NONE) return;
        boolean regrabbed = chord == Chord.GRABBED;
        KeyRoute.Input app = new KeyRoute.Input();
        apps.fillRoute(app);
        // 가려져 키보드를 상주에서 거둔 동안: 상주는 놓인 줄 알고 쥐지만, 잡고 있던 사용자가 누른 K 는 놓으라는 것이다
        if (regrabbed && !app.moonlightApp && keyboard && letsKeyboard()) regrabbed = false;
        syncing = true;
        try {
            if (keyboard != regrabbed) toggleKeyboard(Cause.SHORTCUT);
            if (app.moonlightApp) setMouse(regrabbed, Cause.SHORTCUT);
        } finally {
            syncing = false;
        }
        Log.i(TAG, "단축키 K (입력 상주가 알림) → " + (app.moonlightApp ? "키보드·마우스 " : "키보드 ") + (regrabbed ? "잡음" : "놓음"));
        tellShell();
    }

    /**
     * 셸 길에 무엇을 쥘지 말한다: 모니터 화면이 떠 있고 폰 터미널이 닫혀 있을 때, 잡고 있는 종류만. 잡기·폰 터미널·모니터 화면이 바뀔
     * 때마다 부른다. 키보드를 놓은 동안에는 지켜보기만 하라고 한다: 그러지 않으면 다른 앱이 앞일 때 단축키로 다시 쥘 길이 없다
     */
    private void tellShell() {
        if (syncing) return;
        int kinds = 0;
        if (monitorUp && !phoneTerminal) {
            kinds = keyboard && !letsKeyboard() ? Shell.KEYBOARD : Shell.WATCH_KEYBOARD;
            if (mouse()) kinds |= Shell.MOUSE;
        }
        shell.want(kinds);
    }

    /**
     * 가려진 동안 셸 길의 키보드도 쥐지 않는가: 글자판과 마우스가 한 장치면 키보드로 쥔 채라 안드로이드의 커서가 움직이지 않는다.
     * 폰 화면이 앞이면 키는 안드로이드를 거쳐 그대로 모니터 앱에 온다. 다른 앱이 앞이면 치던 글이 그 앱에 들어가므로 쥔 채로 둔다.
     * 마우스 잡기를 꺼 두었어도 같다
     */
    private boolean letsKeyboard() { return covered && front; }

    // ================= 키 =================
    /**
     * 키 하나: KeyEvent 에서 옮겨 담은 요약값(in, 잡기·앱 칸은 여기서 채운다) → 어디로 보낼지.
     * 잡기 토글·문라이트 K·Q 는 여기서 하고 돌려준다 (부르는 쪽은 먹기만). 나머지 갈래는 부르는 쪽이 보낸다
     *
     * @param in 키의 요약값
     * @return 갈 곳
     */
    public KeyRoute.Route route(KeyRoute.Input in) {
        int k = in.key;
        boolean first = in.down() && in.repeat == 0;
        // 모니터 앱을 바꾼 Q: 새로 누르면(뗌을 놓쳤다) 잊고, 아니면 뗄 때까지 KeyRoute 가 먹는다
        if (k == switchKey && first) switchKey = KeyEvent.KEYCODE_UNKNOWN;
        in.heldSinceSwitch = switchKey != KeyEvent.KEYCODE_UNKNOWN && k == switchKey;
        if (in.heldSinceSwitch && in.action == KeyEvent.ACTION_UP) switchKey = KeyEvent.KEYCODE_UNKNOWN;
        // 모니터 모달이 삼킨 키: 모달이 닫힌 뒤에도 눌려 있으면 뗄 때까지 KeyRoute 가 먹는다. 새로 누르면(뗌을 놓쳤다) 잊는다
        if (first) modalKeys.remove(k);
        in.monitorModal = monitorModal;
        in.heldSinceModal = !monitorModal && modalKeys.contains(k);
        if (in.action == KeyEvent.ACTION_UP) modalKeys.remove(k);
        in.mouseCapture = mouse();
        in.keyboardCapture = keyboard;
        in.phoneTerminal = phoneTerminal;
        apps.fillRoute(in);
        KeyRoute.Route r = KeyRoute.route(in);
        if (r.kind == KeyRoute.Kind.MONITOR_MODAL && first) modalKeys.add(k);
        if (first) logRoutes(routeTally.count(r.kind, clock.getAsLong()));
        switch (r.kind) {
            // K 는 상주가 키보드를 보고 있으면 먹기만 한다: 상주가 같은 K 를 보고 상태로 알린다 ({@link #shellState}). 둘 다 뒤집으면 제자리다.
            // 화면 키보드의 K 는 상주가 보지 못한다
            case TOGGLE_KEYBOARD: if (!relaySees || in.virtualKeyboard) toggleKeyboard(Cause.SHORTCUT); break;
            case TOGGLE_MOUSE: toggleMouse(Cause.SHORTCUT); break;
            case TOGGLE_PHONE_OUTPUT: apps.togglePhoneOutput(); break;
            case STREAM_GRAB: if (!relaySees || in.virtualKeyboard) toggleBoth(Cause.SHORTCUT); break;
            case SWITCH_APP:
                switchKey = k;   // 누르고 있는 Q 의 반복이 바꾼 앱에 글자로 들어가지 않게
                apps.switchNext();
                // K 로 놓은 채 나왔어도 바꾼 앱에서는 키보드·마우스를 잡은 상태로 시작한다
                grab(Cause.AUTO);
                break;
            default: break;
        }
        return r;
    }

    /** 키 갈래 줄에 그때의 잡기·모니터 앱을 붙여 남긴다 (null 이면 아무것도) */
    private void logRoutes(String line) {
        if (line == null) return;
        Log.i(TAG, line + " (키보드 잡기 " + (keyboard ? "on" : "off") + ", 마우스 잡기 " + (mouse ? "on" : "off")
                + ", 모니터 앱 " + apps.appId() + ")");
    }
}
