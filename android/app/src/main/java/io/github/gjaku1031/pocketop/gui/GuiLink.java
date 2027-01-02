package io.github.gjaku1031.pocketop.gui;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayDeque;

/**
 * 컴포지터(:wayland, {@link GuiService}) 와의 연결이 기억하는 것 (F-14).
 * 원하는 상태(소리 출력·모니터 Surface·박자)는 마지막 값을 쥐고 있다가 연결될 때마다 다시 보낸다.
 * 일회성 명령(게스트 명령, 박자 원시 기록)은 연결 전에 오면 줄을 세웠다 연결되면 보낸다.
 * 키·마우스·한글 글자는 그때뿐인 입력이라 연결이 없으면 버린다 (늦게 들어가면 엉뚱한 곳을 누른다).
 * 그래서 부르는 쪽은 연결됐는지 묻지 않는다.
 * <p>
 * 안드로이드 클래스를 쓰지 않는다 (단위 테스트가 가짜 {@link Wire} 로 돌린다). {@code S} 는 진짜로는 Surface.
 * 메인 스레드에서만 부른다 (ServiceConnection 콜백도 메인 스레드).
 */
@NotShown("디버그 인텐트의 답과 로그")
final class GuiLink<S> {
    /** 컴포지터로 가는 길 하나. 진짜는 Binder transact ({@link GuiClient}), 시험은 가짜. 모두 transact 가 됐으면 true (죽은 프로세스면 false) */
    interface Wire<S> {
        /** 동기: 컴포지터가 Surface 를 받아 (처음이면 컴포지터를 띄운) 뒤 돌아온다. 주사율 둘의 뜻은 {@link OutputRefresh} */
        boolean surface(S s, int w, int h, float wantedHz, float activeHz, int dpi);
        /** 동기 (Surface 와 순서가 지켜지게): 모니터가 도는 주사율이 바뀜 (게스트에 알린 주사율만 따라간다, F-26) */
        boolean refresh(float activeHz);
        boolean ints(int code, int a, int b, boolean oneway);
        /** oneway */
        boolean text(int code, String text);
        /** oneway. secret = 복사한 앱이 비밀로 표시했다 */
        boolean clipboard(String text, boolean secret);
    }

    /** 연결을 맺으라는 요청 (진짜는 bindService). 이미 맺는 중이어도 불러도 된다 */
    private final Runnable bind;
    private Wire<S> wire;
    /** 연결이 끊긴 적 있다: 다음 연결은 컴포지터 프로세스가 새로 뜬 것 */
    private boolean lost;

    // 원하는 상태
    private S surface;
    /** 모니터의 1인치에 든 픽셀. 모르면 0 */
    private int dpi;
    private int w, h;
    /** 바라는 주사율과 모니터가 지금 도는 주사율 ({@link OutputRefresh}, F-26) */
    private float wantedHz, activeHz;
    /** 지금 연결에 지금 Surface 를 넘겼다 = 컴포지터가 떠 있다 (GuiService.attach 가 동기로 띄운다) */
    private boolean surfaceSent;
    private String audio = AudioOut.AUTO;
    /** 커서의 모션 블러. 원하는 상태라 연결될 때마다 다시 보낸다. 연결을 청하지는 않는다 */
    void cursorBlur(boolean on) {
        if (Boolean.valueOf(on).equals(cursorBlur)) return;
        cursorBlur = on;
        if (wire != null) wire.ints(DesktopCodes.T_CURSOR_BLUR, on ? 1 : 0, 0, true);
    }

    /** 데스크탑이 키를 풀 XKB 배열. 이 프로세스에서 정한 적 없으면 null */
    private String keyboardLayout;
    /** 커서의 모션 블러. 끈 것도 보낸다: 켜 둔 우분투는 앱이 새로 떠도 그대로 돈다. 모르면 null */
    private Boolean cursorBlur;
    /** 마지막으로 원한 박자 (PaceSetting 글자). 이 프로세스에서 정한 적 없으면 null: :wayland 가 저장한 값을 그대로 둔다 */
    private String pace;
    /** 기준 화면이 모니터로 걸렸나. 이 프로세스에서 알린 적 없으면 null */
    private Boolean pacesetterMonitor;
    /** 데스크탑 클립보드에 있어야 할 글. 폰에서 넣었거나 데스크탑에서 복사한 마지막 것. 모르면 null. 비밀은 보낼 때까지만 쥔다 ({@link #sendClipboard}) */
    private String clipboard;
    private boolean clipboardSecret;

    /** 데스크탑이 떠 있기를 바라나. 아니면 Surface 를 넘겨도 컴포지터만 뜬다 */
    private boolean desktopWanted = true;

    /**
     * 컴포지터가 마지막으로 받은 포인터 자리와 그 출력 ({@code T_MOVE} 모니터 · {@code T_PHONE_MOVE} 폰, 모르면 0). 원하는 상태가 아니라
     * 보낸 사실이다: 새 연결은 새로 뜬 컴포지터라 잊고, 컴포지터가 뜨기 전에 보낸 것은 버려지므로 적지 않는다
     */
    private int pointerOn, pointerX, pointerY;

    /** 아직 못 보낸 일회성 명령, 온 순서대로 */
    private final ArrayDeque<Once> once = new ArrayDeque<>();

    private static final class Once {
        final int code;
        final String text;
        /** 컴포지터가 떠 있어야 받는다 (박자 원시 기록: 떠 있지 않으면 GuiService 가 버린다) */
        final boolean needsSurface;
        Once(int code, String text, boolean needsSurface) { this.code = code; this.text = text; this.needsSurface = needsSurface; }
    }

    /** 컴포지터 프로세스가 죽었다 다시 연결될 때 (모니터 화면이 SurfaceView 를 새로 만들어야 함) */
    Runnable onRestarted;

    GuiLink(Runnable bind) { this.bind = bind; }

    boolean connected() { return wire != null; }

    /** 끊긴 뒤 아직 다시 연결되지 않았다 (다음 연결은 새로 뜬 컴포지터 프로세스) */
    boolean lost() { return lost; }

    /** 연결됨: 원하는 상태를 모두 보내고, 줄 선 일회성 명령을 보낸다 */
    void connected(Wire<S> to) {
        wire = to;
        surfaceSent = false;
        pointerOn = 0;
        if (lost) {
            lost = false;
            // 죽은 컴포지터가 SurfaceView 에 붙여 둔 zero-copy 레이어(SurfaceControl 자식)는 SurfaceView 가 살아 있는 한
            // 마지막 장면을 띄운 채 남는다 (11-27: 새 레이어를 가려 영상이 멈춘 듯 보임). 새 Surface 를 기다린다.
            surface = null;
            if (onRestarted != null) onRestarted.run();
        }
        to.text(DesktopCodes.T_AUDIO, audio);
        // Surface 보다 먼저: 데스크탑이 뜰 때 이 배열을 들고 뜬다
        if (keyboardLayout != null) to.text(DesktopCodes.T_KEYBOARD_LAYOUT, keyboardLayout);
        if (cursorBlur != null) to.ints(DesktopCodes.T_CURSOR_BLUR, cursorBlur ? 1 : 0, 0, true);
        if (!desktopWanted) to.ints(DesktopCodes.T_DESKTOP, 0, 0, false);
        // Surface 가 먼저: 동기라 이것이 돌아오면 컴포지터가 떠 있다 (박자 원시 기록은 떠 있어야 받는다)
        if (surface != null) surfaceSent = to.surface(surface, w, h, wantedHz, activeHz, dpi);
        if (pace != null) to.text(DesktopCodes.T_PACE, pace);
        if (pacesetterMonitor != null) to.ints(DesktopCodes.T_PACESETTER, pacesetterMonitor ? 1 : 0, 0, true);
        // 새로 뜬 컴포지터의 클립보드는 비어 있다: 마지막 글을 다시 넣는다 (컴포지터가 아직 안 떴으면 GuiService 가 뜰 때 넣는다)
        if (clipboard != null) sendClipboard();
        flush();
    }

    /** 연결이 끊김 (컴포지터 프로세스가 죽음). 원하는 상태와 못 보낸 명령은 그대로, 다음 연결에서 보낸다 */
    void disconnected() { wire = null; lost = true; surfaceSent = false; }

    void setSurface(S s, int w, int h, float wantedHz, float activeHz, int dpi) {
        surface = s; this.w = w; this.h = h; this.wantedHz = wantedHz; this.activeHz = activeHz; this.dpi = dpi;
        if (wire == null) { bind.run(); return; }
        surfaceSent = wire.surface(s, w, h, wantedHz, activeHz, dpi);
        flush();   // Surface 를 기다리던 박자 원시 기록
    }

    /**
     * 모니터가 도는 주사율이 바뀌었으면 게스트에 알린 주사율을 따라가게 한다 (F-26). Surface 가 있을 때만 뜻이 있다.
     * 연결이 없으면 쥐기만 한다: 연결되면 Surface 와 같이 간다
     */
    void monitorRefresh(float activeHz) {
        if (surface == null || activeHz == this.activeHz) return;
        this.activeHz = activeHz;
        if (wire != null) wire.refresh(activeHz);
    }

    /** Surface 가 없어지기 전에 (동기: 컴포지터가 손을 뗄 때까지 기다린다) */
    void clearSurface() {
        surface = null;
        surfaceSent = false;
        if (wire != null) wire.ints(DesktopCodes.T_CLEAR, 0, 0, false);
    }

    /** 설치 일이 끝났다. 연결이 없으면 버린다: 새 연결은 Surface 를 받을 때 깔렸는지 스스로 본다 */
    void desktopInstalled() { if (wire != null) wire.ints(DesktopCodes.T_INSTALLED, 0, 0, true); }

    /** 기준 화면이 모니터로 걸렸는지. 연결될 때마다 다시 보낸다: 컴포지터 프로세스가 새로 뜨면 0 에서 시작한다 */
    void pacesetter(boolean monitor) {
        pacesetterMonitor = monitor;
        if (wire != null) wire.ints(DesktopCodes.T_PACESETTER, monitor ? 1 : 0, 0, true);
    }

    /**
     * 데스크탑 클립보드에 넣는다. 원하는 상태라 연결될 때마다 다시 보낸다. 연결을 청하지는 않는다
     * (클립보드 때문에 컴포지터 프로세스를 띄우지 않는다: 데스크탑을 열 때 같이 간다).
     * 지금 연결로 보냈으면 true. 연결이 없거나 보내다 실패하면(너무 큰 글이 Binder oneway 한도에 걸림 등) false
     *
     * @param secret 복사한 앱이 비밀로 표시했다
     */
    boolean clipboard(String text, boolean secret) {
        clipboard = text;
        clipboardSecret = secret;
        return wire != null && sendClipboard();
    }

    /** 쥔 글을 보낸다. 보낸 비밀은 잊는다: 컴포지터 프로세스가 새로 떴을 때, 사용자가 그사이 지웠을 비밀번호를 되살리지 않는다 */
    private boolean sendClipboard() {
        boolean sent = wire.clipboard(clipboard, clipboardSecret);
        if (sent && clipboardSecret) clipboard = null;
        return sent;
    }

    /** 데스크탑에서 복사한 글 (비밀이거나 넘기지 않는 것이면 null): 데스크탑이 이미 가졌으니 보내지 않고, 다시 연결될 때 넣을 글만 바꾼다 */
    void guestCopied(String text) {
        clipboard = text;
        clipboardSecret = false;
    }

    /** 데스크탑이 키를 풀 XKB 배열. 원하는 상태라 연결될 때마다 다시 보낸다. 연결을 청하지는 않는다 (데스크탑을 열 때 같이 간다) */
    void keyboardLayout(String xkb) {
        if (xkb.equals(keyboardLayout)) return;
        keyboardLayout = xkb;
        if (wire != null) wire.text(DesktopCodes.T_KEYBOARD_LAYOUT, xkb);
    }

    /** 데스크탑을 바라나. 동기: 뒤따르는 Surface 가 앞질러 데스크탑을 띄우지 않게 */
    void desktopWanted(boolean on) {
        if (on == desktopWanted) return;
        desktopWanted = on;
        if (wire != null) wire.ints(DesktopCodes.T_DESKTOP, on ? 1 : 0, 0, false);
    }

    void audio(String target) {
        audio = target;
        if (wire != null) wire.text(DesktopCodes.T_AUDIO, target);
    }

    /**
     * 게스트 출력의 지금 음량을 소리를 내는 쪽에 알린다 ({@link GuestGain}). 원하는 상태가 아니라 읽은 사실이라 연결이 없으면 버리고,
     * 다시 연결될 때 보내지 않는다: 새로 뜬 컴포지터의 pulseaudio 는 100% 로 뜨는데 옛 값을 보내면 그만큼 크게 되돌린다.
     * 다시 붙으면 메인이 새로 읽어 보낸다 ({@code media.GuestVolume}).
     *
     * @param raw pulseaudio 날값 (100% = {@code VolumeSync.NORM})
     */
    void guestVolume(int raw) {
        if (wire != null) wire.ints(DesktopCodes.T_GUEST_VOLUME, raw, 0, true);
    }

    /** 키·마우스: 연결이 없으면 버린다. 보냈으면 true */
    boolean input(int code, int a, int b) {
        boolean sent = wire != null && wire.ints(code, a, b, true);
        boolean phone = code == DesktopCodes.T_PHONE_DOWN || code == DesktopCodes.T_PHONE_UP || code == DesktopCodes.T_PHONE_MOVE;
        if (phone || code == DesktopCodes.T_MOVE) {
            pointerOn = !sent || !surfaceSent ? 0 : phone ? DesktopCodes.T_PHONE_MOVE : DesktopCodes.T_MOVE;
            pointerX = a;
            pointerY = b;
        }
        return sent;
    }

    /** 컴포지터의 포인터가 그 출력(phone = 폰 출력)의 그 자리에 있다고 안다. 버튼과 휠은 자리 없이 가서 컴포지터가 아는 자리에 들어간다 */
    boolean pointerAt(boolean phone, int x, int y) {
        return pointerOn == (phone ? DesktopCodes.T_PHONE_MOVE : DesktopCodes.T_MOVE) && pointerX == x && pointerY == y;
    }

    /** 한글 글자: 입력과 같이 연결이 없으면 버린다 */
    void text(int code, String text) {
        if (wire != null) wire.text(code, text);
    }

    /** 일회성 명령: 보낼 수 있으면 바로, 아니면 연결을 청하고 줄을 세운다. 바로 보냈으면 true */
    boolean once(int code, String text) { return once(new Once(code, text, false)); }

    private boolean once(Once c) {
        once.add(c);
        if (wire == null) { bind.run(); return false; }
        flush();
        return !once.contains(c);
    }

    /** 줄 선 일회성 명령을 보낸다. Surface 가 있어야 하는 것은 Surface 를 넘긴 뒤까지 남긴다. 보내다 실패하면 거기서 멈춘다 (다음 연결에서) */
    private void flush() {
        ArrayDeque<Once> keep = new ArrayDeque<>();
        while (!once.isEmpty()) {
            Once c = once.peek();
            if (c.needsSurface && !surfaceSent) { keep.add(once.poll()); continue; }
            if (!wire.text(c.code, c.text)) break;
            once.poll();
        }
        keep.addAll(once);
        once.clear();
        once.addAll(keep);
    }

    /**
     * 디버그 명령 debug pace ... (ADR-0019). 값을 여기서 먼저 읽어 틀리면 보내지 않는다.
     * 박자 설정은 원하는 상태로 쥐고(다시 연결돼도 같은 박자), raw 는 컴포지터가 뜬 뒤(Surface 를 넘긴 뒤) 한 번 보낸다. 답 한 줄을 준다.
     */
    String pace(String text) {
        String t = text == null ? "" : text.trim();
        if (PaceSetting.Raw.is(t)) {
            PaceSetting.Raw r = PaceSetting.Raw.parse(t);
            if (r == null) return "모르는 값: " + t + " (raw [초 1~" + PaceSetting.Raw.MAX_SECONDS + "] [기다림초 0~" + PaceSetting.Raw.MAX_WAIT + "])";
            boolean sent = once(new Once(DesktopCodes.T_PACE, r.toString(), true));
            return (sent ? "보냄: " : wire == null ? "연결되면 보냄: " : "모니터 Surface 가 생기면 보냄 (데스크탑을 띄우면): ") + r;
        }
        PaceSetting p = PaceSetting.parse(t);
        if (p == null) return "모르는 값: " + t + " (off | on [오프셋us] | commit [오프셋us] | raw [초] [기다림초])";
        pace = p.toString();
        if (wire != null && wire.text(DesktopCodes.T_PACE, pace)) return "보냄: " + pace;
        // 설정은 :wayland 프로세스가 저장한다: 연결해서 넘긴다 (데스크탑이 떠 있지 않아도 저장돼 뜰 때 적용된다)
        if (wire == null) bind.run();
        return "연결되면 보냄: " + pace;
    }

    /**
     * 컴포지터 프로세스를 새로 띄우려고 끝낸다. 길은 그대로 둔다: 프로세스가 내려가면 {@link #disconnected}, 안드로이드가 다시 띄우면
     * {@link #connected} 가 원하는 상태를 다시 보낸다. 보냈으면 true (연결이 없거나 이미 죽었으면 false)
     */
    boolean restart() { return wire != null && wire.ints(DesktopCodes.T_QUIT, 0, 0, true); }

    /** 데스크탑과 컴포지터 프로세스를 끝낸다. 줄 선 일회성 명령은 버린다 (끝낸 프로세스를 다시 띄우지 않게) */
    void quit() {
        if (wire != null) wire.ints(DesktopCodes.T_QUIT, 0, 0, true);
        once.clear();
        wire = null;
    }
}
