package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 컴포지터 연결이 원하는 상태와 못 보낸 일회성 명령을 쥐었다 다시 보낸다 (#158, F-14) */
class GuiLinkTest {
    /** 가짜 binder: 보낸 것을 글자로 적는다 */
    static final class FakeWire implements GuiLink.Wire<String> {
        final List<String> sent = new ArrayList<>();
        /** 컴포지터 프로세스가 죽음: transact 가 DeadObjectException (보내지 못함) */
        boolean dead;
        /** 넘긴 주사율 둘 (바라는 것, 모니터가 도는 것) — 글자에는 안 적는다: 다른 시험이 Surface 순서만 본다 */
        float wantedHz, activeHz;
        @Override public boolean surface(String s, int w, int h, float wantedHz, float activeHz, int dpi) {
            this.wantedHz = wantedHz; this.activeHz = activeHz;
            return add("surface " + s + " " + w + "x" + h);
        }
        @Override public boolean refresh(float activeHz) { return add("refresh " + activeHz); }
        @Override public boolean ints(int code, int a, int b, boolean oneway) { return add(name(code) + " " + a + " " + b); }
        @Override public boolean text(int code, String text) { return add(name(code) + " " + text); }
        @Override public boolean clipboard(String text, boolean secret) { return add("clipboard " + text + (secret ? " (비밀)" : "")); }
        private boolean add(String what) { if (dead) return false; sent.add(what); return true; }

        static String name(int code) {
            switch (code) {
                case DesktopCodes.T_CLEAR: return "clear";
                case DesktopCodes.T_MOVE: return "move";
                case DesktopCodes.T_KEY: return "key";
                case DesktopCodes.T_QUIT: return "quit";
                case DesktopCodes.T_COMMIT: return "commit";
                case DesktopCodes.T_AUDIO: return "audio";
                case DesktopCodes.T_OPEN: return "open";
                case DesktopCodes.T_KEYBOARD_LAYOUT: return "keyboard";
                case DesktopCodes.T_DESKTOP: return "desktop";
                case DesktopCodes.T_CURSOR_BLUR: return "blur";
                default: return "code" + code;
            }
        }
    }

    private int binds;
    private final GuiLink<String> link = new GuiLink<>(() -> binds++);

    @Test
    void 데스크탑을_바라나는_Surface_보다_먼저_가고_다시_연결될_때도_보낸다() {
        link.desktopWanted(false);
        link.setSurface("S", 1920, 1080, 60, 60, 160);
        FakeWire w = new FakeWire();
        link.connected(w);
        assertEquals(List.of("audio auto", "desktop 0 0", "surface S 1920x1080"), w.sent);
        link.desktopWanted(false);
        assertEquals(3, w.sent.size(), "같은 값은 보내지 않는다");
        link.desktopWanted(true);
        assertEquals(List.of("desktop 1 0"), w.sent.subList(3, 4));
        link.disconnected();
        FakeWire w2 = new FakeWire();
        link.connected(w2);
        assertEquals(List.of("audio auto"), w2.sent, "처음 값이면 보낼 것이 없다: 새로 붙은 서비스도 그 값에서 시작한다");
    }

    @Test
    void 키보드_배열은_Surface_보다_먼저_가고_바뀔_때와_다시_연결될_때_보낸다() {
        link.keyboardLayout("de");
        assertEquals(0, binds, "배열 때문에 컴포지터 프로세스를 띄우지 않는다");
        link.setSurface("s1", 1920, 1080, 60f, 60f, 160);
        FakeWire w = new FakeWire();
        link.connected(w);
        assertEquals(List.of("audio auto", "keyboard de", "surface s1 1920x1080"), w.sent, "데스크탑이 뜰 때 배열을 들고 떠야 한다");
        link.keyboardLayout("de");
        link.keyboardLayout("ch:fr");
        assertEquals(List.of("audio auto", "keyboard de", "surface s1 1920x1080", "keyboard ch:fr"), w.sent, "같은 값은 다시 보내지 않는다");
        link.disconnected();
        FakeWire w2 = new FakeWire();
        link.connected(w2);
        assertEquals(List.of("audio auto", "keyboard ch:fr"), w2.sent);
    }

    @Test
    void 커서_블러는_끈_것도_다시_연결될_때_보낸다() {
        link.cursorBlur(false);
        assertEquals(0, binds);
        FakeWire w = new FakeWire();
        link.connected(w);
        link.cursorBlur(false);
        link.cursorBlur(true);
        assertEquals(List.of("audio auto", "blur 0 0", "blur 1 0"), w.sent, "우분투는 앱이 죽어 있던 동안에도 켠 채로 돌 수 있다");
    }

    @Test
    void 컴포지터째_다시_띄우면_새_연결에서_새_Surface_를_기다린다() {
        assertFalse(link.restart(), "연결이 없으면 부르는 쪽이 새로 청한다");
        FakeWire w = new FakeWire();
        link.connected(w);
        link.setSurface("S1", 10, 20, 60, 60, 160);
        int[] restarted = {0};
        link.onRestarted = () -> restarted[0]++;
        assertTrue(link.restart());
        assertEquals("quit 0 0", w.sent.get(w.sent.size() - 1));
        link.disconnected();
        FakeWire w2 = new FakeWire();
        link.connected(w2);
        assertEquals(1, restarted[0]);
        assertEquals(List.of("audio auto"), w2.sent, "죽은 컴포지터에 묶인 Surface 는 다시 쓰지 않는다");
        w2.dead = true;
        assertFalse(link.restart());
    }

    @Test
    void 클립보드는_연결을_청하지_않고_다시_연결될_때_마지막_글을_넣는다() {
        assertFalse(link.clipboard("폰 글", false), "연결이 없으면 보내지 못했다 (#371)");
        assertEquals(0, binds, "클립보드 때문에 컴포지터 프로세스를 띄우지 않는다");
        FakeWire w = new FakeWire();
        link.connected(w);
        assertEquals(List.of("audio auto", "clipboard 폰 글"), w.sent);
        link.guestCopied("데스크탑 글");   // 데스크탑이 이미 가졌으니 보내지 않는다
        assertEquals(2, w.sent.size());
        link.disconnected();
        FakeWire w2 = new FakeWire();
        link.connected(w2);
        assertEquals(List.of("audio auto", "clipboard 데스크탑 글"), w2.sent);
        link.guestCopied(null);   // 비밀이나 그림을 복사했다: 쥔 글을 다시 넣으면 그것을 덮는다
        link.disconnected();
        FakeWire w3 = new FakeWire();
        link.connected(w3);
        assertEquals(List.of("audio auto"), w3.sent);
        link.clipboard("새 글", false);
        assertEquals("clipboard 새 글", w3.sent.get(1));
    }

    @Test
    void 비밀은_한_번_닿으면_다시_연결돼도_넣지_않는다() {
        link.clipboard("앞 글", false);
        assertFalse(link.clipboard("비밀번호", true));
        FakeWire dead = new FakeWire();
        dead.dead = true;
        link.connected(dead);   // 아직 닿지 않았다
        link.disconnected();
        FakeWire w = new FakeWire();
        link.connected(w);
        assertEquals(List.of("audio auto", "clipboard 비밀번호 (비밀)"), w.sent);
        link.disconnected();
        FakeWire w2 = new FakeWire();
        link.connected(w2);
        assertEquals(List.of("audio auto"), w2.sent, "지웠을 비밀번호를 되살리지 않고, 그 앞의 글도 다시 넣지 않는다");
        assertTrue(link.clipboard("비밀번호", true));
        link.clipboard("뒤 글", false);
        link.disconnected();
        FakeWire w3 = new FakeWire();
        link.connected(w3);
        assertEquals(List.of("audio auto", "clipboard 뒤 글"), w3.sent);
    }

    @Test
    void 연결되면_소리_Surface_일회성_명령_순서로_보낸다() {
        link.audio("usb");
        link.setSurface("S1", 2560, 1440, 60f, 60f, 160);
        assertFalse(link.once(DesktopCodes.T_OPEN, "http://example.com/"));
        FakeWire w = new FakeWire();
        link.connected(w);
        assertEquals(List.of("audio usb", "surface S1 2560x1440", "open http://example.com/"), w.sent);
    }

    @Test
    void 일회성_명령은_한_번만_보낸다() {
        link.once(DesktopCodes.T_OPEN, "true");
        FakeWire w1 = new FakeWire();
        link.connected(w1);
        assertTrue(w1.sent.contains("open true"));
        link.disconnected();
        FakeWire w2 = new FakeWire();
        link.connected(w2);
        assertFalse(w2.sent.contains("open true"), "다시 연결돼도 지난 명령을 또 돌리지 않는다");
    }

    @Test
    void 다시_연결되면_원하는_상태를_다시_보내되_죽은_Surface_는_버린다() {
        link.audio("usb");
        link.setSurface("S1", 100, 50, 60f, 60f, 160);
        link.connected(new FakeWire());
        int[] restarted = {0};
        link.onRestarted = () -> restarted[0]++;
        link.disconnected();
        assertTrue(link.lost());
        FakeWire w = new FakeWire();
        link.connected(w);
        assertEquals(1, restarted[0], "모니터 화면이 SurfaceView 를 새로 만들게 알린다");
        // 옛 Surface 에는 죽은 컴포지터의 레이어가 남아 있다: 새 SurfaceView 의 것을 기다린다
        assertEquals(List.of("audio usb"), w.sent);
        assertFalse(link.lost());
    }

    @Test
    void 연결_중이면_바로_보낸다() {
        FakeWire w = new FakeWire();
        link.connected(w);
        w.sent.clear();
        assertTrue(link.once(DesktopCodes.T_OPEN, "ls"));
        assertTrue(link.input(DesktopCodes.T_MOVE, 3, 4));
        link.setSurface("S2", 10, 20, 120f, 120f, 160);
        link.clearSurface();
        assertEquals(List.of("open ls", "move 3 4", "surface S2 10x20", "clear 0 0"), w.sent);
        assertEquals(0, binds);
    }

    @Test
    void 입력과_한글_글자는_연결이_없으면_버린다() {
        assertFalse(link.input(DesktopCodes.T_KEY, 30, 1));
        link.text(DesktopCodes.T_COMMIT, "가");
        assertEquals(0, binds, "입력으로는 컴포지터를 띄우지 않는다");
        FakeWire w = new FakeWire();
        link.connected(w);
        assertEquals(List.of("audio auto"), w.sent, "늦게 들어가면 엉뚱한 곳을 누른다");
    }

    @Test
    void 포인터가_어디_있는지는_지금_컴포지터가_받은_것만_안다() {
        assertFalse(link.pointerAt(false, 0, 0), "아직 보낸 것이 없다");
        FakeWire w = new FakeWire();
        link.connected(w);
        link.input(DesktopCodes.T_MOVE, 10, 20);
        assertFalse(link.pointerAt(false, 10, 20), "Surface 전에는 컴포지터가 떠 있지 않아 버린다");
        link.setSurface("S1", 1, 1, 60f, 60f, 160);
        link.input(DesktopCodes.T_MOVE, 10, 20);
        link.input(DesktopCodes.T_KEY, 30, 1);
        assertTrue(link.pointerAt(false, 10, 20));
        assertFalse(link.pointerAt(false, 10, 21));
        assertFalse(link.pointerAt(true, 10, 20), "폰 출력의 같은 자리가 아니다");
        link.input(DesktopCodes.T_PHONE_DOWN, 3, 4);
        assertTrue(link.pointerAt(true, 3, 4), "폰을 만지면 포인터도 그리 간다");
        assertFalse(link.pointerAt(false, 10, 20));

        link.disconnected();
        link.connected(new FakeWire());
        assertFalse(link.pointerAt(true, 3, 4), "새로 뜬 컴포지터는 자리를 모른다");
    }

    @Test
    void Surface_는_연결을_청하고_지운_Surface_는_다시_보내지_않는다() {
        link.setSurface("S1", 1, 1, 60f, 60f, 160);
        assertEquals(1, binds);
        link.clearSurface();
        FakeWire w = new FakeWire();
        link.connected(w);
        assertEquals(List.of("audio auto"), w.sent);
    }

    @Test
    void 끝내면_줄_선_명령은_버리고_다시_띄우지_않는다() {
        FakeWire w = new FakeWire();
        link.connected(w);
        link.quit();
        assertFalse(link.connected());
        assertEquals("quit 0 0", w.sent.get(w.sent.size() - 1));
        link.once(DesktopCodes.T_OPEN, "x");
        link.quit();
        FakeWire w2 = new FakeWire();
        link.connected(w2);
        assertFalse(w2.sent.contains("open x"));
    }

    @Test
    void Surface_와_같이_바라는_주사율과_도는_주사율을_넘긴다() {
        FakeWire w = new FakeWire();
        link.connected(w);
        link.setSurface("S1", 2560, 1440, 120f, 60f, 160);
        assertEquals(120f, w.wantedHz);
        assertEquals(60f, w.activeHz, "게스트에는 모니터가 도는 주사율 (F-26)");
    }

    @Test
    void 모니터_주사율이_바뀌면_그것만_다시_알린다() {
        FakeWire w = new FakeWire();
        link.connected(w);
        link.setSurface("S1", 2560, 1440, 120f, 60f, 160);
        w.sent.clear();
        link.monitorRefresh(60f);
        assertEquals(List.of(), w.sent, "같은 값은 다시 보내지 않는다 (onDisplayChanged 는 자주 온다)");
        link.monitorRefresh(120f);
        assertEquals(List.of("refresh 120.0"), w.sent, "Surface 는 다시 넘기지 않는다");
    }

    @Test
    void Surface_가_없으면_모니터_주사율은_보내지_않는다() {
        FakeWire w = new FakeWire();
        link.connected(w);
        link.monitorRefresh(120f);
        link.setSurface("S1", 1, 1, 120f, 60f, 160);
        link.clearSurface();
        link.monitorRefresh(120f);
        assertEquals(List.of("audio auto", "surface S1 1x1", "clear 0 0"), w.sent);
        assertEquals(0, binds);
    }

    @Test
    void 연결_전에_바뀐_모니터_주사율은_연결될_때_Surface_와_같이_간다() {
        link.setSurface("S1", 1, 1, 120f, 60f, 160);
        link.monitorRefresh(120f);
        FakeWire w = new FakeWire();
        link.connected(w);
        assertEquals(List.of("audio auto", "surface S1 1x1"), w.sent);
        assertEquals(120f, w.activeHz);
    }

    @Test
    void 끊긴_뒤의_입력은_버린다() {
        link.connected(new FakeWire());
        link.disconnected();
        assertFalse(link.input(DesktopCodes.T_MOVE, 1, 1));
        assertFalse(link.connected());
    }

    @Test
    void 죽은_프로세스에_보내다_실패한_일회성_명령은_다음_연결에서() {
        FakeWire w = new FakeWire();
        link.connected(w);
        w.dead = true;   // 프로세스는 죽었는데 onServiceDisconnected 가 아직
        assertFalse(link.once(DesktopCodes.T_OPEN, "x"));
        assertFalse(link.input(DesktopCodes.T_KEY, 1, 1), "보내지 못한 입력은 보냈다고 하지 않는다");
        link.disconnected();
        FakeWire w2 = new FakeWire();
        link.connected(w2);
        assertEquals(List.of("audio auto", "open x"), w2.sent);
    }

    @Test
    void 클립보드는_지금_연결로_보냈을_때만_true() {
        FakeWire w = new FakeWire();
        link.connected(w);
        assertTrue(link.clipboard("글", false));
        w.dead = true;                             // 보내다 실패 (Binder 한도·죽은 프로세스, #371)
        assertFalse(link.clipboard("큰 글", false));
    }
}
