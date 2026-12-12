package io.github.gjaku1031.pocketop;

import android.util.Log;
import android.view.KeyEvent;

import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 입력 잡기 module (#352): 키보드·마우스 잡기, 문라이트를 끊고 나온 키, 키 갈래({@link KeyRoute}), 키 잡기({@link KeyGrab}),
 * Deck 커서 보임 규칙을 쥔다. 바깥은 사건만 알린다: 잡아라·놓아라({@link #grab}·{@link #toggleMouse}·{@link #toggleKeyboard}),
 * 쉰다·돌아왔다({@link #paused}·{@link #resumed}), 포커스({@link #focus}), 폰 터미널 열림·닫힘({@link #phoneTerminal}),
 * 키 하나({@link #route}). 안드로이드 쪽(포인터 캡처·unbuffered 받기·키 잡기)은 port({@link Host}, {@link KeyGrab}) 뒤다 (JVM 시험).
 * <p>
 * 진짜 뗌이 오지 않는 때(잡기를 놓음, 쉬어 감, 포커스를 잃음, 폰 터미널이 열리고 닫힘)에는 모니터 앱에 눌러 둔 것을 뗀다
 * ({@link Apps#releaseInput}, 문라이트 adapter 가 PC 키를 뗀다). F-19·#85·#101 버그가 이 사건들 사이에서 났다.
 * Activity 하나에 하나 (새 Activity 는 둘 다 잡은 채 시작한다). 메인 스레드 전용.
 */
final class InputCapture {
    private static final String TAG = DeckActivity.TAG;

    /** 잡기를 바꾼 것 (#391, F-40: 잡기가 왜 꺼졌는지 몰라 원인 찾기가 늦었다 → 바꿀 때마다 무엇이 바꿨는지 로그 한 줄) */
    @NotShown("로그")
    enum Cause {
        TILE("타일"), SHORTCUT("단축키"), DEBUG("디버그 인텐트"), AUTO("자동");
        final String label;
        Cause(String label) { this.label = label; }
    }

    /** 안드로이드 쪽 (Activity): 포인터 캡처와 그 밖의 화면 일 */
    interface Host {
        /** 폰 화면의 root 에 포커스를 주고 포인터를 잡는다 (unbuffered 받기도 다시 청한다) */
        void capturePointer();
        /** 폰 화면을 만진 뒤: root 로 포커스를 되돌리고, pointer 면 풀린 포인터 캡처만 다시 잡는다 */
        void refocus(boolean pointer);
        /** 포인터 캡처를 푼다 (폰 화면의 마우스로) */
        void releasePointer();
        /** 디버그 원 그리기(#187)를 멈춘다 */
        void stopCircle(@NotShown("로그") String why);
        /** 데스크탑으로 조합 중이던 한글을 확정한다 (키보드를 놓으면 그 뒤 키가 안드로이드로 간다) */
        void flushText();
        /** Deck 커서 보임을 규칙({@link #deckCursor})대로 다시 정한다 (마우스 잡기를 바꿈) */
        void updateCursor();
        /** 마우스가 갈 곳이 곧 바뀐다 (모니터 모달, #19): 누르고 있던 버튼을 지금 갈 곳에서 뗀다 ({@code MouseController.retarget}) */
        void liftMouse();
    }

    /** 모니터 앱 쪽 ({@link MonitorApps}) */
    interface Apps {
        /** 진짜 뗌이 오지 않을 때 앱에 눌러 둔 것을 뗀다 ({@link MonitorApps#releaseInput}) */
        void releaseInput();
        /** 모니터 모달이 떴다 (#19): 데스크탑과 스트림 PC 에 눌러 둔 키를 뗀다 ({@link MonitorApps#liftInput}) */
        void liftInput();
        /** 키 갈래 판단에 지금 모니터 앱을 적는다 ({@link MonitorApps#fillRoute}) */
        void fillRoute(KeyRoute.Input in);
        /** 문라이트 Ctrl+Alt+Shift+Q: 연결만 끊고 데스크탑으로 ({@link MonitorApps#streamDisconnect}) */
        void streamDisconnect();
        /** 문라이트이고 보이는 커서가 영상 속 PC 커서다 ({@code StreamInput.deckCursor()} 가 false, #400) */
        boolean pcCursor();
        /** 로그에 붙일 지금 모니터 앱 */
        String appId();
    }

    private final Host host;
    private final Apps apps;
    /** 키 잡기 (adapter 고르기 뒤라 던지지 않는다) */
    private final KeyGrab.Logged keys;
    /** 키 갈래 세기 (#391) 의 시각 (uptime ms) */
    private final java.util.function.LongSupplier clock;
    private boolean mouse = true, keyboard = true;
    /** 폰 터미널이 열려 있음 (#101): 키는 모두 그쪽, 마우스 잡기는 닫을 때 되돌린다 */
    private boolean phoneTerminal;
    /** 문라이트를 끊고 나온 단축키의 글자 키(Q)가 아직 눌려 있으면 그 키 번호, 아니면 KEYCODE_UNKNOWN (#85) */
    private int streamExitKey = KeyEvent.KEYCODE_UNKNOWN;
    /** 모니터 모달이 떠 있다 (#19): 모니터 앱으로 가던 키와 마우스가 모달로 간다 */
    private boolean monitorModal;
    /** 모니터 모달이 삼킨 키 가운데 아직 눌려 있는 것: 모달이 닫힌 뒤의 반복과 뗌도 먹는다 */
    private final java.util.Set<Integer> modalKeys = new java.util.HashSet<>();
    /** 키 갈래를 종류만 센다 (#391): 10초마다·잡기를 바꾸기 직전에 한 줄 */
    private final RouteTally routeTally = new RouteTally();

    InputCapture(Host host, Apps apps, KeyGrab.Logged keys, java.util.function.LongSupplier clock) {
        this.host = host;
        this.apps = apps;
        this.keys = keys;
        this.clock = clock;
    }

    /** 잡기가 바뀜을 듣는 쪽: Activity 의 Deck 커서, 폰 덱 상태 모으기 (#485, 폰 덱이 보이는 동안만). 메인 스레드 */
    private final java.util.List<Runnable> observers = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** 마우스·키보드 잡기가 바뀌면 r 을 부른다 */
    void addObserver(Runnable r) { observers.add(r); }

    void removeObserver(Runnable r) { observers.remove(r); }

    private void changed() { for (Runnable r : observers) r.run(); }

    // ================= 읽기 =================
    boolean mouse() { return mouse; }
    boolean keyboard() { return keyboard; }

    /**
     * Deck 커서를 보일 수 있다: 마우스 잡기 && 문라이트 PC 커서가 아님 (#281·#400). 보임은 이 규칙으로만 정한다.
     * 모니터 모달이 떠 있으면 문라이트에서도 보인다 (#19): 마우스가 PC 로 가지 않아 PC 커서는 서 있고, 모달의 버튼을 가리킬 것이 있어야 한다
     */
    boolean deckCursor() { return mouse && (monitorModal || !apps.pcCursor()); }

    boolean monitorModal() { return monitorModal; }

    /** 디버그 답·로그용 */
    @NotShown("디버그 인텐트의 답")
    String describe() { return "키보드 잡기 " + (keyboard ? "on" : "off") + " · 마우스 잡기 " + (mouse ? "on" : "off"); }

    // ================= 잡아라 · 놓아라 =================
    /** 키보드·마우스를 잡은 상태로 (꺼져 있던 것만 켠다) */
    void grab(Cause why) {
        if (!keyboard) toggleKeyboard(why);
        if (!mouse) toggleMouse(why);
    }

    void toggleMouse(Cause why) {
        logRoutes(routeTally.flush(clock.getAsLong()));   // 바꾸기 전 키가 어디로 갔는지가 바꾼 줄 바로 앞에
        mouse = !mouse;
        Log.i(TAG, "마우스 잡기 " + (mouse ? "켬" : "끔") + " (" + why.label + ")");
        if (mouse) host.capturePointer();
        else {
            host.stopCircle("마우스 잡기 끔");
            host.releasePointer();
            apps.releaseInput();
        }
        host.updateCursor();
        changed();
    }

    void toggleKeyboard(Cause why) {
        logRoutes(routeTally.flush(clock.getAsLong()));
        keyboard = !keyboard;
        Log.i(TAG, "키보드 잡기 " + (keyboard ? "켬" : "끔") + " (" + why.label + ")");
        if (!keyboard) { host.flushText(); apps.releaseInput(); }
        keys.set(keyboard);
        changed();
    }

    /** 문라이트의 Ctrl+Alt+Shift+K: 키보드와 마우스를 함께 놓거나 잡는다 (#85 정한 것 1). 하나라도 놓여 있으면 둘 다 잡는다 */
    void toggleBoth(Cause why) {
        boolean grab = !(keyboard && mouse);
        if (keyboard != grab) toggleKeyboard(why);
        if (mouse != grab) toggleMouse(why);
        Log.i(TAG, "문라이트 단축키 K → 키보드·마우스 " + (grab ? "잡음" : "놓음"));
    }

    // ================= 화면의 사건 =================
    /**
     * 쉬어 간다 (onPause): 키 잡기를 끈다 (켠 채면 다른 앱에서도 ⌘ 조합을 Deck 이 가져간다). 폰 화면을 끄면(전원 버튼) 문라이트 연결은
     * 이어지지만 키의 뗌은 오지 않는다 (#85): 앱에 눌러 둔 것을 뗀다
     */
    void paused() {
        keys.set(false);
        apps.releaseInput();
    }

    /**
     * 다시 앞에 왔다 (onResume). 창 포커스가 그대로면 onWindowFocusChanged 가 오지 않으므로 여기서도 다시 잡는다:
     * 키 잡기 (`am start`·알림으로 쉬었다 오면 ⌘ 조합이 시스템으로 갔다, F-19)와 풀린 포인터 캡처 (폰 화면을 껐다 켠 뒤, #85).
     * 폰 터미널이 열려 있으면 포인터는 두지 않는다: 포커스는 폰 터미널 것이고, 마우스 잡기는 닫을 때 되돌린다 (#101)
     */
    void resumed() {
        if (keyboard) keys.set(true);
        if (!phoneTerminal) host.refocus(mouse);
    }

    /** 창 포커스가 바뀌었다 */
    void focus(boolean has) {
        if (has) {
            if (mouse) host.capturePointer();
            if (keyboard) keys.set(true);
        } else {
            apps.releaseInput();
            host.stopCircle("포커스 잃음");
        }
    }

    /** 폰 화면을 만진 뒤: 포커스가 다른 뷰로 가면 잡은 마우스 이벤트가 그 뷰로 가서 사라진다 → root 로 되돌린다 */
    void touched() { host.refocus(mouse); }

    /** 모니터 화면을 새로 띄웠다: 마우스를 잡고 있으면 포인터를 다시 잡는다 */
    void monitorShown() { if (mouse) host.capturePointer(); }

    /**
     * 폰 터미널이 열리거나 닫혔다 (#101 × #85): 열려 있는 동안 키·마우스는 폰 터미널 것이라 앱에 눌러 둔 것을 뗀다.
     * 닫으면 마우스 잡기만 되돌린다 (폰 터미널 동안 풀린 포인터 캡처). 키보드 잡기·키 잡기는 그대로다
     */
    void phoneTerminal(boolean open) {
        phoneTerminal = open;
        if (!open && mouse) host.capturePointer();
        apps.releaseInput();
    }

    /**
     * 모니터 모달이 뜨거나 닫혔다 (#19, 결정 41): 떠 있는 동안 모니터 앱으로 가던 키와 마우스는 모달의 것이다.
     * 뜰 때 앱에 눌러 둔 키와 버튼을 뗀다: 그 뗌은 모달이 받아 앱에 가지 않고, 게스트는 뗌이 올 때까지 그 키를 되풀이한다.
     * 마우스 버튼은 뜰 때도 닫힐 때도, 갈 곳이 바뀌기 전에 뗀다
     */
    void monitorModal(boolean up) {
        if (up == monitorModal) return;
        host.liftMouse();
        if (up) apps.liftInput();
        monitorModal = up;
        Log.i(TAG, "모니터 모달 " + (up ? "뜸: 키와 마우스는 모달로" : "닫힘: 키와 마우스는 모니터 앱으로"));
        host.updateCursor();
        changed();
    }

    // ================= 키 =================
    /**
     * 키 하나: KeyEvent 에서 옮겨 담은 요약값(in, 잡기·앱 칸은 여기서 채운다) → 어디로 보낼지.
     * 잡기 토글·문라이트 K·Q 는 여기서 하고 돌려준다 (부르는 쪽은 먹기만). 나머지 갈래는 부르는 쪽이 보낸다
     */
    KeyRoute.Route route(KeyRoute.Input in) {
        int k = in.key;
        boolean first = in.down() && in.repeat == 0;
        // 문라이트를 끊고 나온 Q: 새로 누르면(뗌을 놓쳤다) 잊고, 아니면 뗄 때까지 KeyRoute 가 먹는다
        if (k == streamExitKey && first) streamExitKey = KeyEvent.KEYCODE_UNKNOWN;
        in.heldSinceStreamExit = streamExitKey != KeyEvent.KEYCODE_UNKNOWN && k == streamExitKey;
        if (in.heldSinceStreamExit && in.action == KeyEvent.ACTION_UP) streamExitKey = KeyEvent.KEYCODE_UNKNOWN;
        // 모니터 모달이 삼킨 키 (#19): 모달이 닫힌 뒤에도 눌려 있으면 뗄 때까지 KeyRoute 가 먹는다. 새로 누르면(뗌을 놓쳤다) 잊는다
        if (first) modalKeys.remove(k);
        in.monitorModal = monitorModal;
        in.heldSinceModal = !monitorModal && modalKeys.contains(k);
        if (in.action == KeyEvent.ACTION_UP) modalKeys.remove(k);
        in.mouseCapture = mouse;
        in.keyboardCapture = keyboard;
        in.phoneTerminal = phoneTerminal;
        apps.fillRoute(in);
        KeyRoute.Route r = KeyRoute.route(in);
        if (r.kind == KeyRoute.Kind.MONITOR_MODAL && first) modalKeys.add(k);
        if (first) logRoutes(routeTally.count(r.kind, clock.getAsLong()));
        switch (r.kind) {
            case TOGGLE_KEYBOARD: toggleKeyboard(Cause.SHORTCUT); break;
            case TOGGLE_MOUSE: toggleMouse(Cause.SHORTCUT); break;
            case STREAM_GRAB: toggleBoth(Cause.SHORTCUT); break;
            case STREAM_DISCONNECT:
                streamExitKey = k;   // 누르고 있는 Q 의 반복이 돌아간 데스크탑에 글자로 들어가지 않게
                apps.streamDisconnect();
                // K 로 놓은 채 나왔어도 데스크탑에서는 키보드·마우스를 잡은 상태로 시작한다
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
