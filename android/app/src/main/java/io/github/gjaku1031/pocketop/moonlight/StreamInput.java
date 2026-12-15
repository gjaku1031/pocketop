package io.github.gjaku1031.pocketop.moonlight;

import android.view.KeyEvent;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 스트림 PC 로 가는 키·마우스 (#85). {@link MoonlightStream} 이 하나 갖고, 영상이 오는 동안에만 보낸다.
 * 메인 스레드 전용. 안드로이드와 상류 코드는 {@link MoonlightStream.Engine} 뒤에 있다
 * (안드로이드에서 쓰는 것은 KeyEvent 의 키 번호 상수뿐이다).
 * <p>
 * 마우스는 상대 모드 하나다 (#400, 맥 moonlight-qt 의 기본과 같다): 마우스가 움직인 양만 감도 없이(×1.0) 보낸다. 보이는 커서는
 * 어디서나 영상 속 PC 커서 하나이고 Pocketop 은 문라이트 위에 커서를 그리지 않는다 — 바탕화면과 게임의 커서 지연이 같다.
 * 절대 모드·Pocketop 커서와 PC 커서 사이의 선택(#281 의 (가)·(나))·PC 도우미(#354)는 #400 에서 걷어냈다.
 * <p>
 * 그래서 Apollo 의 PC 커서(영상에 커서를 합칠지, {@code display_cursor})는 늘 켜져 있어야 한다. Apollo 는 뜰 때 켜고 Pocketop 은 더는 끄지
 * 않는다. 다만 켜고 끄는 길이 단축키 Ctrl+Alt+Shift+N 의 뒤집기뿐이고 지금 값을 어디에도 알려 주지 않아 (Apollo {@code src/input.cpp} 의
 * apply_shortcut, #142) 꺼진 채일 수 있다: #400 전의 Pocketop 이 절대 모드에서 끈 채 남긴 것, 키보드로 N 을 친 것, 다른 기기.
 * 꺼져 있으면 커서가 하나도 안 보인다 — 게임이 그린 커서만 창 가장자리에 남아 갇힌 것처럼 보였다 (12-06 메이플, F-35).
 * 그래서 영상을 보고 확인한다 ({@link #checkPcCursor}): PC 커서를 몇 px 옮겼다 되돌리며 그 둘레를 읽어, 커서가 따라 움직이면 켜진 것이다.
 * 붙은 뒤 사용자가 마우스를 움직이기 전에 저절로 한 번 (이 Pocketop 프로세스에서 그 PC 의 PC 커서를 본 적이 없을 때만).
 */
@NotShown("디버그 인텐트의 답과 로그")
public final class StreamInput {
    /** 예전(#400 전) 저장 키: PC 커서를 꺼 둔 PC 의 UUID, Pocketop 이 PC 세션을 끝낸 PC 의 UUID. 더는 쓰지 않고 붙을 때 지운다 */
    static final String KEY_PC_CURSOR_HIDDEN = "pcCursorHidden", KEY_PC_SESSION_QUIT = "pcSessionQuit";
    /** 예전(#400 전) 저장 키 앞부분 (뒤에 PC 의 UUID): 마지막 마우스 모드(#279), 절대 모드의 커서(#281). 붙을 때·PC 를 지울 때 지운다 */
    static final String KEY_OLD_MOUSE_MODE = "mouseMode.", KEY_OLD_PC_VIEW = "pcCursorView.";

    /** 수식키 비트. 프로토콜 값 그대로다 (상류 KeyboardPacket.MODIFIER_*) */
    public static final int MOD_SHIFT = 1, MOD_CTRL = 2, MOD_ALT = 4, MOD_META = 8;
    /** 마우스 버튼. 프로토콜 값 그대로다 (상류 MouseButtonPacket.BUTTON_*) */
    public static final int BUTTON_LEFT = 1, BUTTON_MIDDLE = 2, BUTTON_RIGHT = 3, BUTTON_X1 = 4, BUTTON_X2 = 5;
    /** 휠 한 칸 (Windows 의 WHEEL_DELTA) */
    private static final int WHEEL_DELTA = 120;
    /** Windows 가상 키 */
    static final int VK_HANGUL = 0x15, VK_N = 0x4E, VK_LSHIFT = 0xA0, VK_LCONTROL = 0xA2, VK_LMENU = 0xA4;

    private final MoonlightStream.Engine engine;
    private final MoonlightStream.Store store;

    /** 영상이 오는 중인 PC. 아니면 null (아무것도 보내지 않는다) */
    private StreamPc pc;
    /** PC 에 눌러 둔 키: 안드로이드 keyCode → 누를 때의 {scanCode, deviceId} (뗄 때 같은 PC 키가 되도록 이 값으로 보낸다). 누른 순서대로 */
    private final Map<Integer, int[]> keys = new LinkedHashMap<>();
    /**
     * 이 프로세스에서 PC 로 보낸 키 누름 수와, PC 키로 바꾸지 못해 버린 수.
     * 보낸 키가 무엇인지는 어디에도 남기지 않는다 (친 글이 로그에 남으면 안 된다). 못 바꾼 키의 번호만 엔진이 로그에 남긴다
     */
    private int keysSent, keysDropped;
    /** 반복이 아닌 누름이 이미 눌린 키로 온 수 = 뗌을 놓친 수 (#391). 어떤 키인지는 남기지 않는다 */
    private int missedUps;
    /** PC 에 눌러 둔 마우스 버튼 */
    private final Set<Integer> buttons = new LinkedHashSet<>();
    /**
     * Pocketop 마우스의 마지막 자리 {x, y, 기준 폭, 기준 높이} (영상 사각형 기준, {@link #pocketopSpot}). 모르면 null.
     * 확인이 PC 커서를 여기로 옮겨 본다: 터미널·데스크탑에서 문라이트로 오면 커서가 있던 자리에 PC 커서가 나타난다
     */
    private int[] at;
    /** 상대 이동에서 아직 보내지 않은 소수 부분 */
    private float restX, restY;
    /** 진행 중인 PC 커서 확인. 없으면 null. 끊기·사용자의 마우스 입력이 그만두게 한다 */
    private Check check;
    /** 마우스가 멈추면 PC 커서를 저절로 한 번 확인한다 (붙은 뒤). {@link #autoTick} 이 기다리는 중이면 autoTimer */
    private boolean autoWanted, autoTimer;
    /** 사용자의 마지막 마우스 입력 시각 ({@link MoonlightStream.Engine#nowNs}) */
    private long lastMouseNs;
    /**
     * 붙은 뒤 사용자가 마우스를 아직 움직이지 않았다. 그동안은 확인이 PC 커서를 {@link #at} 으로 옮겨도 손에 쥔 커서가 튀지 않는다
     * (PC 커서가 한 번 옮겨 갈 뿐). 한 번 움직이면 PC 커서 자리를 몰라 저절로는 절대 좌표를 보내지 않는다 (게임은 화면이 튈 수 있다)
     */
    private boolean still;
    /** 이 Pocketop 프로세스에서 PC 커서가 켜진 것을 영상으로 본 PC 의 UUID. 다시 붙을 때(모니터 앱을 바꿀 때마다)는 보지 않는다 */
    private final Set<String> seen = new HashSet<>();

    StreamInput(MoonlightStream.Engine engine, MoonlightStream.Store store) {
        this.engine = engine;
        this.store = store;
    }

    // ================= 스트림이 알린다 =================
    /** 영상이 오기 시작했다. 그 PC 의 PC 커서를 이 프로세스에서 본 적이 없으면 마우스가 멈춘 틈에 한 번 본다 */
    void started(StreamPc pc) {
        this.pc = pc;
        restX = restY = 0;
        still = true;
        forgetOld(store, pc.uuid);
        if (!seen.contains(pc.uuid)) wantAutoCheck();
    }

    /** 곧 연결을 끊는다 (사용자가 끊음·다른 모니터 앱·PC 세션 끝내기): 눌린 것을 뗀다. 상류는 끊을 때 보내던 입력을 다 보낸 뒤에 닫는다 */
    void stopping() {
        if (pc == null) return;
        dropCheck("끊음");
        autoWanted = false;
        releaseAll();
        pc = null;
    }

    /** 연결이 스스로 끝났다 (망 끊김·PC 가 끝냄): 보낼 길이 없다. 눌려 있던 것은 잊는다 */
    void ended() {
        dropCheck("연결이 끝남");
        autoWanted = false;
        keys.clear();
        buttons.clear();
        pc = null;
    }

    /**
     * #400 전의 저장 값을 지운다 (붙을 때, PC 를 지울 때). 꺼 둔 PC 커서의 기억은 믿지 않는다:
     * 꺼진 채인지는 붙은 뒤 영상으로 본다 ({@link #started})
     */
    static void forgetOld(MoonlightStream.Store store, String uuid) {
        store.setSetting(KEY_OLD_MOUSE_MODE + uuid, null);
        store.setSetting(KEY_OLD_PC_VIEW + uuid, null);
        if (uuid.equals(store.setting(KEY_PC_CURSOR_HIDDEN))) store.setSetting(KEY_PC_CURSOR_HIDDEN, null);
        if (uuid.equals(store.setting(KEY_PC_SESSION_QUIT))) store.setSetting(KEY_PC_SESSION_QUIT, null);
    }

    // ================= 키 =================
    /**
     * 안드로이드 키 하나 (KeyEvent 의 keyCode·scanCode·deviceId·repeatCount). modifiers 는 그 순간 눌린 수식키({@code MOD_*} 의 합).
     * 누르고 있는 동안의 반복은 보내지 않는다 (반복은 PC 가 스스로 한다). 뗌은 PC 에 눌러 둔 키만 보낸다:
     * Pocketop 이 먼저 떼어 준 키({@link #releaseAll})나 Pocketop 단축키로 삼킨 키의 뗌이 PC 로 가지 않게.
     * <p>
     * 반복이 아닌 누름(repeat 0)이 이미 눌린 키로 오면 그 사이 뗌을 놓친 것이다 (#391, F-40: BT 키보드를 바꾸거나 다시 붙는 사이).
     * 예전에는 이 누름을 버렸다 — 이어 오는 뗌은 보내니 끼지는 않지만 다시 친 글자 하나가 빠진다. 글자 키는 PC 에서 떼고 다시 누른다.
     * 수식키는 PC 로 보내지 않고 기록(뗄 때 쓸 장치)만 바꾼다: 떼고 다시 누르면 Win 은 시작 메뉴, Alt 는 메뉴 막대가 열린다.
     * 만든 뗌의 수식키 비트는 보통 뗌처럼 지금 값이다
     */
    public void key(int keyCode, int scanCode, int deviceId, boolean down, int repeat, int modifiers) {
        if (pc == null) return;
        if (down) {
            if (repeat > 0) return;
            int[] stale = keys.get(keyCode);
            if (stale != null) {
                missedUps++;
                boolean modifier = modifierBit(keyCode) != 0;
                engine.log("입력: 뗌을 놓친 " + (modifier ? "수식키 — 기록만 바꿈" : "키 — PC 에서 떼고 다시 누름") + " (지금까지 " + missedUps + "번)");
                if (modifier) { keys.put(keyCode, new int[]{scanCode, deviceId}); return; }
                keys.remove(keyCode);
                engine.sendKey(keyCode, stale[0], stale[1], false, modifiers);
            }
            if (!engine.sendKey(keyCode, scanCode, deviceId, true, modifiers)) { keysDropped++; return; }
            keys.put(keyCode, new int[]{scanCode, deviceId});
            keysSent++;
        } else {
            int[] k = keys.remove(keyCode);
            if (k != null) engine.sendKey(keyCode, k[0], k[1], false, modifiers);
        }
    }

    /**
     * 한/영 (Pocketop 의 Ctrl+Space): PC 에 한/영 키(VK_HANGUL)를 한 번 친다. 조합은 Windows IME 가 한다 (#85 정한 것 3).
     * 눌린 Ctrl 은 PC 에서 잠깐 뗐다가 다시 누른다: 눌린 채면 PC 는 Ctrl+한/영 으로 본다. Space 누름은 보내지 않는다 (KeyRoute 가 삼킨다).
     */
    public void hangulKey() {
        if (pc == null) return;
        List<int[]> held = liftKeys();
        engine.sendVk(VK_HANGUL, true, 0);
        engine.sendVk(VK_HANGUL, false, 0);
        pressAgain(held);
    }

    /** 앱이 만든 누름의 장치: 진짜 키보드가 아니다 */
    private static final int NO_DEVICE = -1;

    /**
     * 즐겨찾기 타일의 단축키 (#157): 리눅스 키 번호를 차례로 누르고 거꾸로 뗀다. 쥐고 있던 키는 한/영과 같이 잠깐 뗀다.
     * PC 에 붙어 있지 않거나 PC 로 보낼 수 없는 키면 false
     */
    public boolean strike(List<Integer> scans) {
        if (pc == null) return false;
        List<int[]> held = liftKeys();
        int bits = 0;
        boolean sent = true;
        for (int scan : scans) {
            int keyCode = io.github.gjaku1031.pocketop.shellinput.EvdevKeys.keyCode(scan);
            bits |= modifierBit(keyCode);
            sent &= engine.sendKey(keyCode, scan, NO_DEVICE, true, bits);
        }
        for (int i = scans.size() - 1; i >= 0; i--) {
            int keyCode = io.github.gjaku1031.pocketop.shellinput.EvdevKeys.keyCode(scans.get(i));
            bits &= ~modifierBit(keyCode);
            engine.sendKey(keyCode, scans.get(i), NO_DEVICE, false, bits);
        }
        pressAgain(held);
        return sent;
    }

    /**
     * 검색창을 열기 앞 (#160): PC 에 눌린 Win·Alt 를 곧 뗀다({@link #releaseAll}). Ctrl 을 한 번 쳐 두면 Windows 가 그 키만 눌렀다 뗀
     * 것으로 보지 않아 시작 메뉴와 메뉴 막대가 열리지 않는다. Ctrl 이 눌려 있으면 이미 혼자가 아니다
     */
    public void coverModifiers() {
        if (pc == null) return;
        int bits = 0;
        for (int keyCode : keys.keySet()) bits |= modifierBit(keyCode);
        if ((bits & (MOD_META | MOD_ALT)) == 0 || (bits & MOD_CTRL) != 0) return;
        engine.sendKey(KeyEvent.KEYCODE_CTRL_LEFT, 29, NO_DEVICE, true, bits | MOD_CTRL);
        engine.sendKey(KeyEvent.KEYCODE_CTRL_LEFT, 29, NO_DEVICE, false, bits);
    }

    // ================= 마우스 =================
    /**
     * Pocketop 마우스가 모니터의 (x, y) 에 있다 (left·top·width·height 는 영상이 그려진 사각형, 모니터 좌표). PC 로는 보내지 않고
     * 자리만 둔다: 확인이 PC 커서를 여기로 옮겨 본다 ({@link #at})
     */
    public void pocketopSpot(float x, float y, int left, int top, int width, int height) {
        int[] p = absolute(x, y, left, top, width, height);
        if (p != null) at = new int[]{p[0], p[1], width, height};
    }

    /** 마우스가 움직인 양. 가속·감도 없이 그대로 보내고, 소수 부분은 다음 이동에 더한다 */
    public void moveBy(float dx, float dy) {
        if (pc == null) return;
        still = false;   // 이제 PC 커서 자리를 모른다: 저절로 하는 확인은 이 연결에서 더 하지 않는다
        mouseInput();
        restX += dx;
        restY += dy;
        int ix = (int) restX, iy = (int) restY;
        if (ix == 0 && iy == 0) return;
        restX -= ix;
        restY -= iy;
        engine.sendMouseMove(ix, iy);
    }

    /** 마우스 버튼 ({@code BUTTON_*}) */
    public void button(int button, boolean down) {
        if (pc == null) return;
        mouseInput();   // 확인하느라 옮겨 둔 PC 커서를 먼저 되돌린다: 누름은 보이는 자리로 가야 한다
        if (down ? !buttons.add(button) : !buttons.remove(button)) return;
        engine.sendMouseButton(button, down);
    }

    /** 휠. 안드로이드 AXIS_VSCROLL·AXIS_HSCROLL 값 (한 칸이 1, 위·오른쪽이 양수) */
    public void wheel(float vertical, float horizontal) {
        if (pc == null) return;
        int v = Math.round(vertical * WHEEL_DELTA), h = Math.round(horizontal * WHEEL_DELTA);
        if (v == 0 && h == 0) return;
        mouseInput();   // 화면이 굴러가면 확인은 어차피 알 수 없다
        engine.sendScroll(v, h);
    }

    // ================= 떼기 =================
    /**
     * PC 에 눌러 둔 키와 버튼을 모두 뗀다. 잡기를 놓거나, 끊거나, 폰 화면이 꺼질 때 —
     * 그 뒤의 진짜 뗌은 Pocketop 에 오지 않거나 PC 로 보내지 않아, 안 떼면 PC 에서 그 키가 눌린 채 남는다.
     */
    public void releaseAll() {
        if (pc == null) return;
        releaseKeys();
        for (int b : new ArrayList<>(buttons)) engine.sendMouseButton(b, false);
        buttons.clear();
    }

    private void releaseKeys() { liftKeys(); }

    /**
     * 입력 장치가 떨어졌다 (#391, F-40, PocketopActivity 의 InputDeviceListener): 그 장치로 PC 에 눌러 둔 키만 뗀다.
     * 떨어지는 사이 눌려 있던 키는 뗌이 오지 않을 수 있다. 다른 장치의 키는 그대로 둔다 — BT 마우스가 다시 붙는 사이
     * 키보드로 누르고 있던 Ctrl·W 가 PC 에서 떨어지지 않게. 붙음에는 아무것도 하지 않는다. 돌려주는 값은 뗀 키 수
     */
    public int inputDeviceRemoved(int deviceId) {
        if (pc == null) return 0;
        List<Map.Entry<Integer, int[]>> gone = new ArrayList<>();
        for (Map.Entry<Integer, int[]> k : keys.entrySet()) if (k.getValue()[1] == deviceId) gone.add(k);
        // 나중에 누른 것부터 (liftKeys 와 같다)
        for (int i = gone.size() - 1; i >= 0; i--) {
            keys.remove(gone.get(i).getKey());
            engine.sendKey(gone.get(i).getKey(), gone.get(i).getValue()[0], deviceId, false, 0);
        }
        return gone.size();
    }

    /**
     * 눌린 키를 PC 에서 모두 뗀다. 돌려주는 것은 그 가운데 수식키 {keyCode, scanCode, deviceId} (누른 순서).
     * Pocketop 이 PC 에 키를 대신 칠 때(한/영, PC 커서 토글) 쓴다: 사용자는 그 수식키를 아직 누르고 있으니 볼일이 끝나면
     * {@link #pressAgain} 으로 PC 에도 다시 눌러 둔다. 글자 키는 다시 누르지 않는다 (PC 에서 글자가 한 번 더 쳐진다).
     */
    private List<int[]> liftKeys() {
        List<Map.Entry<Integer, int[]>> held = new ArrayList<>(keys.entrySet());
        keys.clear();
        // 나중에 누른 것부터 (수식키가 마지막에 떨어지게)
        for (int i = held.size() - 1; i >= 0; i--)
            engine.sendKey(held.get(i).getKey(), held.get(i).getValue()[0], held.get(i).getValue()[1], false, 0);
        List<int[]> modifiers = new ArrayList<>();
        for (Map.Entry<Integer, int[]> k : held)
            if (modifierBit(k.getKey()) != 0) modifiers.add(new int[]{k.getKey(), k.getValue()[0], k.getValue()[1]});
        return modifiers;
    }

    /**
     * {@link #liftKeys} 가 돌려준 수식키를 PC 에 다시 누른다. 안 그러면 사용자가 수식키를 누른 채 이어서 치는 조합이
     * PC 에서는 수식키 없이 온 것이 된다 — 예: Ctrl+Alt+Shift 를 누른 채 친 다음 키가
     * PC 에서 그 조합으로 가야 한다.
     */
    private void pressAgain(List<int[]> modifiers) {
        int bits = 0;
        for (int[] k : modifiers) {
            bits |= modifierBit(k[0]);
            if (engine.sendKey(k[0], k[1], k[2], true, bits)) keys.put(k[0], new int[]{k[1], k[2]});
        }
    }

    /** 그 안드로이드 키가 수식키면 그 비트, 아니면 0 */
    private static int modifierBit(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_SHIFT_LEFT: case KeyEvent.KEYCODE_SHIFT_RIGHT: return MOD_SHIFT;
            case KeyEvent.KEYCODE_CTRL_LEFT: case KeyEvent.KEYCODE_CTRL_RIGHT: return MOD_CTRL;
            case KeyEvent.KEYCODE_ALT_LEFT: case KeyEvent.KEYCODE_ALT_RIGHT: return MOD_ALT;
            case KeyEvent.KEYCODE_META_LEFT: case KeyEvent.KEYCODE_META_RIGHT: return MOD_META;
            default: return 0;
        }
    }

    // ================= 보기 =================
    /** Pocketop 이 모니터에 커서를 그릴지: 영상이 오는 동안은 아니다 (커서는 영상 속 PC 커서 하나, #400). 영상이 없는 상태 글 화면에서는 그린다 */
    public boolean pocketopCursor() { return pc == null; }

    /** 로그·디버그 답에 쓰는 한 줄 */
    public String status() {
        return (pc == null ? "영상 없음" : "마우스 상대 모드 | PC 커서 " + (seen.contains(pc.uuid) ? "켜진 것을 봤음" : "아직 못 봄"))
                + " | 눌린 키 " + keys.size() + " 버튼 " + buttons.size()
                + " | 보낸 키 " + keysSent + " (못 바꾼 키 " + keysDropped + ", 놓친 뗌 " + missedUps + ")";
    }

    // ================= PC 커서 =================
    /**
     * PC 커서를 영상을 보지 않고 한 번 뒤집는다 (디버그 명령 pccursor, 시험용: PC 커서를 일부러 끄고 확인이 다시 켜는지 본다).
     * 이 PC 의 PC 커서를 본 기억도 지워 다음에 붙을 때 다시 본다. 키보드의 Ctrl+Alt+Shift+N 도 PC 로 그대로 가서 뒤집는다
     * (그때는 Pocketop 이 모른다: {@code moon pccheck} 로 맞춘다)
     */
    String flipPcCursor() {
        if (pc == null) return "영상이 오는 동안에만 할 수 있어요";
        dropCheck("손으로 뒤집음");
        flip();
        seen.remove(pc.uuid);
        return "PC 커서를 한 번 뒤집었어요 (다음에 붙을 때나 pccheck 로 다시 맞춰요)";
    }

    /** Ctrl+Alt+Shift+N 을 한 번 친다. Apollo 는 세 수식키가 실제로 눌린 상태에서 N 이 눌릴 때만 단축키로 본다 */
    private void togglePcCursor() {
        engine.sendVk(VK_LCONTROL, true, MOD_CTRL);
        engine.sendVk(VK_LMENU, true, MOD_CTRL | MOD_ALT);
        engine.sendVk(VK_LSHIFT, true, MOD_CTRL | MOD_ALT | MOD_SHIFT);
        engine.sendVk(VK_N, true, MOD_CTRL | MOD_ALT | MOD_SHIFT);
        engine.sendVk(VK_N, false, MOD_CTRL | MOD_ALT | MOD_SHIFT);
        engine.sendVk(VK_LSHIFT, false, MOD_CTRL | MOD_ALT);
        engine.sendVk(VK_LMENU, false, MOD_CTRL);
        engine.sendVk(VK_LCONTROL, false, 0);
    }

    /** PC 커서를 한 번 뒤집는다. 사용자가 누르고 있는 수식키는 뒤집은 뒤 다시 눌러 둔다 */
    private void flip() {
        List<int[]> held = liftKeys();
        togglePcCursor();
        pressAgain(held);
    }

    // ================= PC 커서 확인 (#281·#400, F-35) =================
    /**
     * 확인할 때 PC 커서를 옮기는 거리 (기준 크기 px). 영상 속 PC 커서가 이만큼 따라 움직이면 보이는 것이다.
     * 확인하는 동안 커서가 잠깐 이만큼 움찔한다: 작을수록 덜 보이지만 바뀌는 화소가 줄어든다 (화살표 12×19 에 8px 면 백 개 넘음)
     */
    static final int NUDGE = 8;
    /** 읽는 사각형의 한 변과, 그 안에서 PC 커서 끝(핫스폿)이 오는 자리 (기준 크기 px). Windows 화살표는 끝에서 오른쪽 아래로 뻗는다 */
    static final int SIDE = 96, TIP = 20;
    /** PC 커서를 옮긴 뒤 영상에 나오기를 기다리는 시간 (스트림 지연 ≈50ms 의 몇 배) */
    static final long SETTLE_MS = 250;
    /** 읽은 프레임이 옮긴 뒤의 것이려면 옮김을 보낸 뒤 이만큼 지나 디코더에 들어갔어야 한다 (PC 에 닿아 다시 찍혀 오는 시간) */
    static final long FRESH_NS = 60_000_000L;
    /** 아직 옮기기 전 프레임이면(망이 잠깐 멈춤, #274) 이만큼씩 더 기다려 다시 읽는다. 몇 번까지 */
    static final long RETRY_MS = 100;
    static final int RETRIES = 8;
    /** 처음 옮겼다 되돌리는 사이 (PC 가 커서 움직임을 한 번은 찍게) */
    static final long REFRESH_MS = 40;
    /** 저절로 확인하기 전에 마우스가 가만히 있어야 하는 시간 */
    static final long QUIET_MS = 1500;

    /** PC 커서 확인 하나 */
    private final class Check {
        /** 끝나면 (켜진 것을 봤는지, 결과 한 줄) 을 받는다. 저절로 한 확인이면 null */
        final java.util.function.BiConsumer<Boolean, String> done;
        /** 커서 끝 {x, y, 기준 폭, 기준 높이} 과 옮겨 볼 자리 {x, y} */
        final int[] tip, nudge;
        /** 읽는 사각형 (기준 크기) */
        final int rx, ry, rw, rh;
        /** PC 커서가 옮겨 볼 자리에 가 있다 (그만둘 때 되돌린다) */
        boolean away;
        /** 이 확인이 한 번 뒤집었다 */
        boolean flipped;
        MoonlightStream.Peek a, b;

        Check(java.util.function.BiConsumer<Boolean, String> done, int[] tip) {
            this.done = done;
            this.tip = tip;
            int w = tip[2], h = tip[3];
            // 화면 끝에서는 안쪽으로 옮긴다
            nudge = new int[]{tip[0] + NUDGE < w ? tip[0] + NUDGE : tip[0] - NUDGE, tip[1] + NUDGE < h ? tip[1] + NUDGE : tip[1] - NUDGE};
            rw = Math.min(SIDE, w);
            rh = Math.min(SIDE, h);
            rx = clamp(tip[0] - TIP, 0, w - rw);
            ry = clamp(tip[1] - TIP, 0, h - rh);
        }
    }

    /**
     * PC 커서 확인: PC 커서를 Pocketop 마우스의 마지막 자리({@link #at})로 옮겨 영상에 보이는지 보고, 안 보이면 뒤집어 켠다.
     * 뒤집은 뒤 커서가 보여야 켠 것으로 한다 — 그래도 안 보이면 그 자리의 프로그램(게임 등)이 커서를 숨기는 것이라 되돌린다.
     * 화면이 움직여 알 수 없거나 도중에 그만둬도 되돌린다: 확인은 PC 커서를 확인 전보다 나쁘게 두지 않는다.
     * 저절로(붙은 뒤)와 디버그 명령 pccheck. 1초쯤 걸리고 결과를 done 으로 (null 이면 로그만).
     * 마우스를 움직이거나 누르면 그만둔다 (누름이 보이는 자리로 가도록 옮겨 둔 PC 커서를 먼저 되돌린다).
     * <p>
     * 못 가르는 것: 게임이 시스템 커서를 숨기고 제 커서(메이플의 장갑)를 그리는 자리에서는 그 커서가 따라 움직여 켜진 것으로 본다.
     * PC 도우미(#354)가 있던 때는 PC 가 커서를 숨겼다는 소식으로 가렸지만 #400 에서 걷어냈다. 그런 자리면 다음 연결이나
     * 바탕화면 위에서 pccheck 로 다시 본다
     */
    void checkPcCursor(java.util.function.BiConsumer<Boolean, String> done) {
        if (pc == null) { report(done, "영상이 오는 동안에만 할 수 있어요"); return; }
        dropCheck("새로 확인");
        autoWanted = false;
        if (at == null) { report(done, "PC 커서를 둘 자리를 몰라요: 마우스 잡기를 켠 뒤 다시 하세요"); return; }
        Check c = new Check(done, at);
        check = c;
        look(c);
    }

    /**
     * PC 커서를 옮겼다 되돌리며 그 둘레를 세 번 읽어 본다 ({@link PcCursorLook}). 첫 옮김은 PC 가 지금 상태로 한 번 다시 찍게 하는 것이다:
     * 뒤집기만으로는 PC 가 새 프레임을 찍지 않아, 화면에 나가 있는 것은 뒤집기 전의 것일 수 있다
     */
    private void look(Check c) {
        send(c, true);
        engine.later(REFRESH_MS, () -> {
            if (check != c) return;
            send(c, false);
            peekFresh(c, engine.nowNs(), RETRIES, a -> {
                c.a = a;
                send(c, true);
                peekFresh(c, engine.nowNs(), RETRIES, b -> {
                    c.b = b;
                    send(c, false);
                    peekFresh(c, engine.nowNs(), RETRIES, last -> decide(c, PcCursorLook.of(c.a.argb, c.b.argb, last.argb, last.w, last.h)));
                });
            });
        });
    }

    /** PC 커서를 옮겨 볼 자리(away)나 제자리로 */
    private void send(Check c, boolean away) {
        c.away = away;
        if (away) engine.sendMousePosition(c.nudge[0], c.nudge[1], c.tip[2], c.tip[3]);
        else engine.sendMousePosition(c.tip[0], c.tip[1], c.tip[2], c.tip[3]);
    }

    /** sentNs 에 보낸 옮김이 영상에 나온 뒤의 프레임을 읽는다. 기다려도 새 프레임이 없으면 알 수 없다고 끝낸다 */
    private void peekFresh(Check c, long sentNs, int tries, java.util.function.Consumer<MoonlightStream.Peek> then) {
        engine.peek(c.rx, c.ry, c.rw, c.rh, c.tip[2], c.tip[3], tries == RETRIES ? SETTLE_MS : RETRY_MS, p -> {
            if (check != c) return;
            if (p == null) { finish(c, false, "영상을 읽지 못해 알 수 없어요 (영상이 화면에 없거나 읽기 실패)"); return; }
            if (p.shownNs < sentNs + FRESH_NS) {
                if (tries > 0) peekFresh(c, sentNs, tries - 1, then);
                else finish(c, false, "영상이 오지 않아 알 수 없어요 (PC 커서를 옮긴 뒤의 프레임이 없음)");
                return;
            }
            then.accept(p);
        });
    }

    private void decide(Check c, PcCursorLook.Look look) {
        if (check != c) return;
        if (look == PcCursorLook.Look.VISIBLE) {
            seen.add(pc.uuid);
            finish(c, true, c.flipped ? "PC 커서가 꺼져 있어 켰어요" : "이미 맞아요 (PC 커서 켬)");
            return;
        }
        if (look == PcCursorLook.Look.UNSURE) {
            // 뒤집은 뒤라면 되돌린다: 커서가 보인 것을 보지 못했으면 확인 전보다 나빠질 수 있다 (켜진 채 프로그램이 숨긴 자리였을 수 있다)
            if (c.flipped) flip();
            finish(c, false, "화면이 움직이는 중이라 알 수 없어요: 영상이 멈춘 곳(바탕화면 등)에 마우스를 두고 다시 하세요");
            return;
        }
        if (c.flipped) {
            // 뒤집어도 영상에 커서가 없다: 그 자리의 프로그램이 커서를 숨긴다. Apollo 의 켜고 끄기로는 알 수 없어 되돌린다
            flip();
            finish(c, false, "PC 커서를 켜도 영상에 커서가 없어요: 그 자리의 프로그램(게임 등)이 커서를 숨기고 있어요. 바탕화면 위에서 다시 하세요");
            return;
        }
        c.flipped = true;
        flip();
        look(c);   // 뒤집은 뒤를 다시 본다: 보여야 켠 것이다
    }

    private void finish(Check c, boolean sure, String result) {
        check = null;
        engine.log("PC 커서 확인: " + result);
        if (c.done != null) c.done.accept(sure, result);
    }

    private void report(java.util.function.BiConsumer<Boolean, String> done, String result) {
        engine.log("PC 커서 확인: " + result);
        if (done != null) done.accept(false, result);
    }

    /**
     * 확인을 그만둔다. PC 커서를 옮겨 둔 채였으면 제자리로, 뒤집은 뒤였으면 되돌린다 (뒤집은 것은 커서가 보인 것을 봤을 때만 남긴다:
     * 확인 전보다 나빠지지 않게). 본 기억은 남기지 않아 다음에 붙을 때 다시 본다
     */
    private void dropCheck(String why) {
        Check c = check;
        if (c == null) return;
        check = null;
        if (c.away && pc != null) engine.sendMousePosition(c.tip[0], c.tip[1], c.tip[2], c.tip[3]);
        if (c.flipped && pc != null) flip();
        engine.log("PC 커서 확인 그만둠: " + why);
        if (c.done != null) c.done.accept(false, "확인을 그만뒀어요 (" + why + ")");
    }

    /** 사용자의 마우스 입력: 확인 중이면 그만두고, 저절로 하던 확인이면 마우스가 다시 멈추기를 기다린다 (움직이지 않았을 때만 다시 한다) */
    private void mouseInput() {
        lastMouseNs = engine.nowNs();
        Check c = check;
        if (c == null) return;
        dropCheck("마우스를 움직임");
        if (c.done == null) wantAutoCheck();
    }

    /** 마우스가 {@link #QUIET_MS} 동안 멈추면 저절로 한 번 확인한다 (사용자가 아직 움직이지 않았을 때만, {@link #still}) */
    private void wantAutoCheck() {
        autoWanted = true;
        if (autoTimer) return;
        autoTimer = true;
        engine.later(QUIET_MS, this::autoTick);
    }

    private void autoTick() {
        autoTimer = false;
        if (!autoWanted || pc == null || check != null) return;
        // 움직였으면 PC 커서 자리를 모른다: 절대 좌표를 보내면 손에 쥔 커서가 튀고 게임은 화면이 튈 수 있다
        if (!still || at == null) { autoWanted = false; return; }
        long quiet = (engine.nowNs() - lastMouseNs) / 1_000_000L;
        if (quiet < QUIET_MS) {
            autoTimer = true;
            engine.later(QUIET_MS - quiet, this::autoTick);
            return;
        }
        checkPcCursor(null);
    }

    // ================= 절대 좌표 =================
    /**
     * 절대 좌표: 모니터 위 Pocketop 마우스 자리(x, y)를 영상이 그려진 사각형(레터박스 제외) 안의 좌표로 바꾼다.
     * 확인이 PC 커서를 옮길 때 PC 에 이 좌표와 사각형의 크기(기준 폭·높이)를 함께 보내고, PC 가 제 화면 크기로 늘린다.
     * 사각형 밖(검은 띠)은 가장 가까운 가장자리. 사각형이 비었으면 null.
     */
    static int[] absolute(float x, float y, int left, int top, int width, int height) {
        if (width <= 0 || height <= 0) return null;
        return new int[]{clamp(Math.round(x - left), 0, width - 1), clamp(Math.round(y - top), 0, height - 1)};
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
}
