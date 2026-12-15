package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * 스트림 PC 로 가는 입력 (#85): 눌린 키·버튼 떼기, 상대 이동, 한/영, PC 커서 확인 (#281·#400).
 * 마우스는 상대 모드 하나다 (#400): 절대 모드·마우스 모드 전환·커서 단추·PC 도우미는 걷어냈다.
 * 기기·스트림 PC 자리는 {@link FakeStreamEngine} — PC 로 보낸 것을 순서대로 적어 둔다.
 */
class StreamInputTest {
    private final FakeStreamEngine engine = new FakeStreamEngine();
    private final MoonlightStream stream = new MoonlightStream(engine, engine, engine.refresh.rate);
    private final StreamInput input = stream.input();

    /**
     * PC 커서를 켜고 끄는 Apollo 단축키 Ctrl+Alt+Shift+N 한 번 (왼쪽 Ctrl·Alt·Shift, N 의 Windows VK).
     * mod 는 그 순간 눌린 수식키 비트 (Shift 1, Ctrl 2, Alt 4): 누르는 대로 쌓이고 떼는 대로 빠진다
     */
    private static final List<String> PC_CURSOR_TOGGLE = List.of(
            "vk A2 ↓ mod=2", "vk A4 ↓ mod=6", "vk A0 ↓ mod=7", "vk 4E ↓ mod=7", "vk 4E ↑ mod=7", "vk A0 ↑ mod=6", "vk A4 ↑ mod=2", "vk A2 ↑");

    /** 페어링된 PC 에 붙어 영상이 오는 상태. 그때까지 보낸 것은 지운다 */
    private void streaming() {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        stream.surfaceReady("모니터", null, 2560, 1440);
        stream.enter();
        engine.events.started();
        engine.log.clear();
    }

    /** 붙은 뒤 화면 쪽이 Pocketop 마우스 자리(모니터 가운데)를 알렸고, PC 가 첫 장을 보낸 상태 */
    private void streamingOnScreen() {
        streaming();
        input.pocketopSpot(1280f, 720f, 0, 0, 2560, 1440);
        engine.capture();
        engine.log.clear();
    }

    private long flips() { return engine.log.stream().filter(l -> l.equals("vk 4E ↓ mod=7")).count(); }

    /** PC 커서 확인(디버그 명령 pccheck 의 길)을 하고 끝날 때까지 기다린 답 */
    private String check() {
        String[] answer = {null};
        input.checkPcCursor((sure, a) -> answer[0] = a);
        engine.run(5000);
        return answer[0];
    }

    // ================= 시작 =================
    @Test
    void 붙을_때는_PC_커서를_건드리지_않고_예전_마우스_모드_기억을_지운다() {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        engine.values.put(StreamInput.KEY_OLD_MOUSE_MODE + engine.pc.uuid, "absolute");
        engine.values.put(StreamInput.KEY_OLD_PC_VIEW + engine.pc.uuid, "true");
        engine.values.put(StreamInput.KEY_PC_CURSOR_HIDDEN, engine.pc.uuid);
        engine.values.put(StreamInput.KEY_PC_SESSION_QUIT, engine.pc.uuid);
        stream.surfaceReady("모니터", null, 2560, 1440);
        stream.enter();

        engine.events.started();

        assertEquals(0, flips(), "PC 커서는 기억으로 뒤집지 않는다: 꺼져 있는지는 영상으로 본다");
        assertNull(engine.values.get(StreamInput.KEY_OLD_MOUSE_MODE + engine.pc.uuid));
        assertNull(engine.values.get(StreamInput.KEY_OLD_PC_VIEW + engine.pc.uuid));
        assertNull(engine.values.get(StreamInput.KEY_PC_CURSOR_HIDDEN));
        assertNull(engine.values.get(StreamInput.KEY_PC_SESSION_QUIT));
        assertFalse(input.pocketopCursor(), "영상이 오는 동안 커서는 영상 속 PC 커서 하나");
    }

    @Test
    void 다른_PC_의_예전_기억은_그대로_둔다() {
        engine.values.put(StreamInput.KEY_PC_CURSOR_HIDDEN, "uuid-다른PC");
        streaming();
        assertEquals("uuid-다른PC", engine.values.get(StreamInput.KEY_PC_CURSOR_HIDDEN), "그 PC 에 붙을 때 지운다");
    }

    @Test
    void PC_를_지우면_그_PC_의_예전_기억도_지운다() {
        streaming();
        String uuid = engine.pc.uuid;
        engine.values.put(StreamInput.KEY_OLD_MOUSE_MODE + uuid, "absolute");
        engine.values.put(StreamInput.KEY_PC_CURSOR_HIDDEN, uuid);

        stream.forget(engine.pc);

        assertNull(engine.values.get(StreamInput.KEY_OLD_MOUSE_MODE + uuid));
        assertNull(engine.values.get(StreamInput.KEY_PC_CURSOR_HIDDEN));
    }

    // ================= 키 =================
    /** 안드로이드 키 번호 (android.view.KeyEvent 의 값) */
    private static final int A = 29, D = 32, N = 42, SPACE = 62, CTRL_LEFT = 113, ALT_LEFT = 57, SHIFT_LEFT = 59, META_LEFT = 117, BACK = 4;

    private void down(int keyCode, int modifiers) { input.key(keyCode, 0, 3, true, 0, modifiers); }
    private void up(int keyCode, int modifiers) { input.key(keyCode, 0, 3, false, 0, modifiers); }

    @Test
    void 키는_누름과_뗌이_수식키_상태와_함께_PC_로_간다() {
        streaming();

        down(META_LEFT, StreamInput.MOD_META);
        down(D, StreamInput.MOD_META);
        up(D, StreamInput.MOD_META);
        up(META_LEFT, 0);

        assertEquals(List.of("key 117 ↓ mod=8", "key 32 ↓ mod=8", "key 32 ↑ mod=8", "key 117 ↑"), engine.log);
    }

    @Test
    void 누르고_있는_동안의_반복과_누른_적_없는_키의_뗌은_보내지_않는다() {
        streaming();

        down(A, 0);
        input.key(A, 0, 3, true, 1, 0);   // 안드로이드의 자동 반복 (반복은 PC 가 스스로 한다)
        input.key(A, 0, 3, true, 2, 0);
        up(A, 0);
        up(A, 0);
        up(D, 0);

        assertEquals(List.of("key 29 ↓", "key 29 ↑"), engine.log);
    }

    // ----- 놓친 뗌·입력 장치 떨어짐 (#391, F-40) -----
    // 예전에는 반복이 아닌 누름이 이미 눌린 키로 오면 버렸다: 이어 오는 뗌은 보냈으니 끼지는 않지만, 다시 친 글자 하나가 빠졌다
    @Test
    void 글자_키의_뗌을_놓쳤으면_떼고_다시_눌러_다시_친_글자가_빠지지_않는다() {
        streaming();

        down(A, StreamInput.MOD_SHIFT);
        down(A, 0);   // 그 사이 뗌을 놓쳤다
        up(A, 0);

        assertEquals(List.of("key 29 ↓ mod=1", "key 29 ↑", "key 29 ↓", "key 29 ↑"), engine.log, "만든 뗌의 수식키 비트는 보통 뗌처럼 지금 값");
        assertTrue(input.status().contains("놓친 뗌 1"), input.status());
        assertTrue(input.status().contains("눌린 키 0"), input.status());
    }

    @Test
    void 수식키의_뗌을_놓쳤으면_PC_로_보내지_않고_기록만_바꾸고_센다() {
        // 떼고 다시 누르면 PC 에서 Win 은 시작 메뉴, Alt 는 메뉴 막대가 열린다
        streaming();

        input.key(CTRL_LEFT, 29, 3, true, 0, StreamInput.MOD_CTRL);
        input.key(CTRL_LEFT, 97, 8, true, 0, StreamInput.MOD_CTRL);   // 다른 키보드에서 다시 누름 (뗌은 놓쳤다)
        up(CTRL_LEFT, 0);

        assertEquals(List.of("113 ↓ scan=29 device=3", "113 ↑ scan=97 device=8"), engine.keyDevices, "기록은 새 누름의 장치로");
        assertTrue(input.status().contains("놓친 뗌 1"), input.status());
        assertTrue(engine.notes.stream().anyMatch(n -> n.startsWith("입력: 뗌을 놓친 수식키")), engine.notes.toString());
    }

    @Test
    void 놓친_뗌의_로그에는_어떤_키인지_남기지_않는다() {
        streaming();

        down(A, 0);
        down(A, 0);

        for (String n : engine.notes) assertFalse(n.contains("29") || n.contains("KEYCODE"), n);
        assertTrue(engine.notes.stream().anyMatch(n -> n.startsWith("입력: 뗌을 놓친 키")), engine.notes.toString());
    }

    @Test
    void 입력_장치가_떨어지면_그_장치로_누른_키만_뗀다() {
        streaming();
        input.key(CTRL_LEFT, 29, 3, true, 0, StreamInput.MOD_CTRL);   // 키보드(3)의 Ctrl
        input.key(A, 30, 7, true, 0, StreamInput.MOD_CTRL);           // 떨어질 장치(7)의 A

        assertEquals(1, input.inputDeviceRemoved(7));

        assertEquals(List.of("113 ↓ scan=29 device=3", "29 ↓ scan=30 device=7", "29 ↑ scan=30 device=7"), engine.keyDevices,
                "다른 장치의 Ctrl 은 그대로 (BT 마우스가 다시 붙어도 누르고 있던 Ctrl 이 떨어지지 않게)");
        assertTrue(input.status().contains("눌린 키 1"), input.status());
        up(A, 0);
        assertEquals(3, engine.keyDevices.size(), "이미 뗀 키의 진짜 뗌은 보내지 않는다");
        assertEquals(0, input.inputDeviceRemoved(7), "그 장치로 눌린 것이 없으면 보낼 것도 없다");
    }

    @Test
    void 영상이_없으면_입력_장치가_바뀌어도_보내지_않는다() {
        assertEquals(0, input.inputDeviceRemoved(3));
        assertEquals(List.of(), engine.log);
    }

    @Test
    void PC_로_바꿀_수_없는_키는_보내지_않고_눌린_것으로_세지도_않는다() {
        streaming();
        engine.untranslatable.add(BACK);

        down(BACK, 0);
        up(BACK, 0);

        assertEquals(List.of(), engine.log);
        assertTrue(input.status().contains("못 바꾼 키 1"), input.status());
        assertTrue(input.status().contains("눌린 키 0"), input.status());
    }

    @Test
    void 뗄_때는_누를_때의_스캔코드와_장치로_보낸다() {
        streaming();

        input.key(A, 30, 7, true, 0, 0);
        input.key(A, 0, -1, false, 0, 0);   // 뗌이 다른 장치·스캔코드로 와도 (눌린 키를 Pocketop 이 대신 뗄 때도 같은 길)

        assertEquals(List.of("29 ↓ scan=30 device=7", "29 ↑ scan=30 device=7"), engine.keyDevices);
    }

    @Test
    void Space_를_먼저_누르고_Ctrl_을_누른_뒤_Space_를_떼면_PC_의_Space_도_떨어진다() {
        // 뗌은 한/영으로 보지 않고 PC 쪽으로 온다 (KeyRoute). 안 떼면 PC 에서 Space 가 눌린 채 남는다
        streaming();

        down(SPACE, 0);
        down(CTRL_LEFT, StreamInput.MOD_CTRL);
        up(SPACE, StreamInput.MOD_CTRL);

        assertEquals(List.of("key 62 ↓", "key 113 ↓ mod=2", "key 62 ↑ mod=2"), engine.log);
        assertTrue(input.status().contains("눌린 키 1"), input.status());
    }

    @Test
    void 영상이_오지_않으면_아무것도_보내지_않는다() {
        down(A, 0);
        up(A, 0);

        assertEquals(List.of(), engine.log);
    }

    @Test
    void 한영은_눌린_Ctrl_을_PC_에서_잠깐_떼고_한영_키를_한_번_친_뒤_Ctrl_을_다시_누른다() {
        streaming();
        down(CTRL_LEFT, StreamInput.MOD_CTRL);
        engine.log.clear();

        input.hangulKey();

        // 0x15 = VK_HANGUL. Ctrl 이 눌린 채면 PC 는 Ctrl+한/영 으로 본다. 사용자는 아직 Ctrl 을 누르고 있으니 PC 에도 다시 누른다
        assertEquals(List.of("key 113 ↑", "vk 15 ↓", "vk 15 ↑", "key 113 ↓ mod=2"), engine.log);

        engine.log.clear();
        up(CTRL_LEFT, 0);
        assertEquals(List.of("key 113 ↑"), engine.log, "진짜 뗌이 PC 로 간다");
    }

    // ================= 마우스 =================
    @Test
    void 이동량을_감도_없이_그대로_보내고_Pocketop_마우스_자리는_PC_로_보내지_않는다() {
        streaming();

        input.pocketopSpot(500f, 500f, 0, 0, 2560, 1440);
        input.moveBy(3.4f, -2f);
        input.moveBy(0.6f, 0f);    // 남은 0.4 와 합쳐 1

        assertEquals(List.of("move 3,-2", "move 1,0"), engine.log);
    }

    @Test
    void 상대_이동의_음수_소수도_모아서_보낸다() {
        streaming();

        input.moveBy(-0.4f, -0.5f);
        input.moveBy(-0.4f, -0.5f);    // y: -1.0
        input.moveBy(-0.4f, 0.25f);    // x: -1.2 → -1 보내고 -0.2 남김, y: 0.25
        input.moveBy(-2.9f, 0.8f);     // x: -3.1 → -3, y: 1.05 → 1

        assertEquals(List.of("move 0,-1", "move -1,0", "move -3,1"), engine.log);
    }

    @Test
    void 버튼_다섯_개와_세로_가로_휠이_PC_로_간다() {
        streaming();

        input.button(StreamInput.BUTTON_LEFT, true);
        input.button(StreamInput.BUTTON_LEFT, true);    // 이미 눌린 버튼
        input.button(StreamInput.BUTTON_LEFT, false);
        input.button(StreamInput.BUTTON_RIGHT, false);  // 누른 적 없는 버튼
        input.button(StreamInput.BUTTON_X2, true);
        input.wheel(1f, 0f);
        input.wheel(-0.5f, 2f);
        input.wheel(0f, 0f);

        assertEquals(List.of("button 1 ↓", "button 1 ↑", "button 5 ↓", "scroll 120,0", "scroll -60,240"), engine.log);
    }

    @Test
    void 끊으면_눌린_것을_떼고_PC_커서는_건드리지_않는다() {
        streaming();
        down(A, 0);
        input.button(StreamInput.BUTTON_LEFT, true);
        engine.log.clear();

        stream.leave();
        engine.run(3000);   // 끊기 전에 PC 클립보드를 가져온다 (#394)

        assertEquals(List.of("key 29 ↑", "button 1 ↑", "disconnect"), engine.log.stream().filter(l -> !l.startsWith("clipboard")).toList(),
                "끊기 전에 떼고, Ctrl+Alt+Shift+N 은 보내지 않는다");
        assertTrue(input.pocketopCursor(), "영상이 없으면 Pocketop 커서가 다시 보인다 (상태 글 화면)");
    }

    // ================= 디버그 명령 =================
    @Test
    void 디버그_명령_input_은_입력_상태를_보인다() {
        streaming();
        String s = stream.debug("input");
        assertTrue(s.contains("상대 모드"), s);
        assertTrue(s.contains("아직 못 봄"), s);
    }

    @Test
    void 디버그_명령_pccursor_는_영상을_보지_않고_한_번_뒤집고_수식키는_다시_눌러_둔다() {
        // 시험용: PC 커서를 일부러 꺼서 확인이 다시 켜는지 본다. 키보드로는 Ctrl+Alt+Shift+N 이 같은 일을 한다 (PC 로 그대로 간다)
        assertTrue(stream.flipPcCursor().contains("영상이 오는 동안"));
        assertTrue(engine.log.isEmpty(), engine.log.toString());

        streaming();
        down(CTRL_LEFT, StreamInput.MOD_CTRL);
        down(ALT_LEFT, StreamInput.MOD_CTRL | StreamInput.MOD_ALT);
        down(SHIFT_LEFT, 7);
        engine.log.clear();

        String answer = stream.debug("pccursor");

        assertTrue(answer.contains("뒤집었어요"), answer);
        List<String> expected = new ArrayList<>(List.of("key 59 ↑", "key 57 ↑", "key 113 ↑"));
        expected.addAll(PC_CURSOR_TOGGLE);
        expected.addAll(List.of("key 113 ↓ mod=2", "key 57 ↓ mod=6", "key 59 ↓ mod=7"));
        assertEquals(expected, engine.log);
        assertFalse(engine.pcCursorShown);
    }

    @Test
    void 걷어낸_디버그_명령은_없다() {
        streaming();
        for (String gone : List.of("mode", "cursor", "pcshape")) {
            String answer = stream.debug(gone);
            assertFalse(answer.contains("모드") && answer.contains("바꿨"), answer);
            assertTrue(answer.contains("pccheck"), "모르는 명령이면 쓸 수 있는 명령을 보인다: " + answer);
        }
    }

    // ================= PC 커서 확인 (#281·#400): 영상을 보고 꺼진 PC 커서를 켠다 =================
    @Test
    void 이미_켜져_있으면_확인은_뒤집지_않는다() {
        streamingOnScreen();

        String answer = check();

        assertTrue(answer.contains("이미 맞아요"), answer);
        assertEquals(0, flips(), engine.log.toString());
        assertTrue(engine.pcCursorShown);
    }

    @Test
    void PC_커서가_꺼져_있으면_확인이_Pocketop_마우스_자리로_옮겨_보고_켠다() {
        // #400 의 갇힘: 커서가 하나도 없었다 (Apollo 의 PC 커서가 꺼져 있었다)
        streamingOnScreen();
        engine.pcCursorShown = false;
        engine.capture();

        String answer = check();

        assertTrue(answer.contains("꺼져 있어 켰어요"), answer);
        assertEquals(1, flips());
        assertTrue(engine.pcCursorShown);
        assertEquals(1280, engine.pointerX, "PC 커서는 Pocketop 마우스가 마지막으로 있던 자리에 둔다");
        assertEquals(720, engine.pointerY);
    }

    @Test
    void 확인은_PC_커서만_잠깐_옮겼다가_제자리로_되돌린다() {
        streamingOnScreen();

        check();

        List<String> moves = new ArrayList<>();
        for (String l : engine.log) if (l.startsWith("pos ")) moves.add(l);
        assertEquals(List.of("pos 1288,728 / 2560x1440", "pos 1280,720 / 2560x1440", "pos 1288,728 / 2560x1440", "pos 1280,720 / 2560x1440"), moves);
        assertEquals(1280, engine.pointerX);
        assertEquals(720, engine.pointerY);
    }

    @Test
    void Pocketop_마우스_자리를_모르면_확인하지_않는다() {
        streaming();

        String answer = check();

        assertTrue(answer.contains("자리를 몰라요"), answer);
        assertEquals(List.of(), engine.log);
    }

    @Test
    void PC_의_프로그램이_커서를_숨긴_자리에서는_뒤집어_보고_그래도_없으면_되돌린다() {
        // 게임 창 위: 시스템 커서를 숨긴다. 켜도 영상에 커서가 없으면 Apollo 의 켜고 끄기로는 알 수 없다 — 확인 전 그대로 둔다
        streamingOnScreen();
        engine.appHidesCursor = true;
        engine.capture();

        String answer = check();

        assertTrue(answer.contains("숨기고 있어요"), answer);
        assertEquals(2, flips(), "뒤집어 보고 되돌렸다");
        assertTrue(engine.pcCursorShown, "켜져 있던 PC 커서를 끈 채 두지 않는다");
    }

    @Test
    void PC_가_커서를_직접_그리면_이미_보인다고_본다() {
        // 남는 위험 (#400): 게임이 제 커서(메이플 장갑)를 그리는 자리에서는 PC 커서가 꺼져 있어도 켜진 것으로 본다
        streamingOnScreen();
        engine.pcCursorShown = false;
        engine.softwareCursor = true;
        engine.capture();

        String answer = check();

        assertTrue(answer.contains("이미 맞아요"), answer);
        assertEquals(0, flips());
    }

    @Test
    void 뒤집은_뒤_화면이_움직여_알_수_없으면_되돌린다() {
        streamingOnScreen();
        engine.pcCursorShown = false;
        engine.capture();
        String[] answer = {null};
        input.checkPcCursor((sure, a) -> answer[0] = a);
        for (int i = 0; i < 300 && flips() < 1; i++) engine.run(10);
        assertEquals(1, flips());
        engine.busyScreen = true;   // 뒤집은 뒤를 보는 동안 화면이 움직인다

        engine.run(5000);

        assertTrue(answer[0].contains("알 수 없어요"), answer[0]);
        assertEquals(2, flips(), "보인 것을 보지 못했으면 확인 전 그대로");
        assertFalse(engine.pcCursorShown);
    }

    @Test
    void 화면이_움직이는_중이면_알_수_없다고_하고_뒤집지_않는다() {
        streamingOnScreen();
        engine.pcCursorShown = false;
        engine.busyScreen = true;

        String answer = check();

        assertTrue(answer.contains("알 수 없어요"), answer);
        assertEquals(0, flips());
    }

    @Test
    void 새_프레임이_오지_않거나_영상을_못_읽으면_알_수_없다고_하고_뒤집지_않는다() {
        streamingOnScreen();
        engine.run(500);
        engine.stalled = true;
        String answer = check();
        assertTrue(answer.contains("영상이 오지 않아"), answer);
        assertEquals(0, flips());

        engine.stalled = false;
        engine.unreadable = true;
        answer = check();
        assertTrue(answer.contains("읽지 못해"), answer);
        assertEquals(0, flips());
    }

    @Test
    void 확인_중에_누르면_옮겨_둔_PC_커서를_먼저_되돌리고_누른다() {
        streamingOnScreen();
        input.checkPcCursor((sure, a) -> {});
        // 두 번째 옮김(커서를 보는 옮김)을 보낸 사이까지
        long nudges = 0;
        for (int i = 0; i < 300 && nudges < 2; i++) {
            engine.run(10);
            nudges = engine.log.stream().filter(l -> l.equals("pos 1288,728 / 2560x1440")).count();
        }
        assertEquals(2, nudges);
        engine.log.clear();

        input.button(StreamInput.BUTTON_LEFT, true);

        assertEquals(List.of("pos 1280,720 / 2560x1440", "button 1 ↓"), engine.log);
        assertTrue(engine.lastCheck().contains("그만둠"), engine.lastCheck());
    }

    @Test
    void 뒤집은_뒤_확인을_그만두면_되돌린다() {
        streamingOnScreen();
        engine.appHidesCursor = true;   // 켜져 있는데 영상에 없다
        engine.capture();
        input.checkPcCursor((sure, a) -> {});
        for (int i = 0; i < 300 && flips() < 1; i++) engine.run(10);
        assertEquals(1, flips());
        assertFalse(engine.pcCursorShown);

        input.button(StreamInput.BUTTON_LEFT, true);

        assertEquals(2, flips());
        assertTrue(engine.pcCursorShown, "켜져 있던 PC 커서를 끈 채 두지 않는다");
    }

    @Test
    void 끊으면_확인을_그만둔다() {
        streamingOnScreen();
        String[] answer = {null};
        input.checkPcCursor((sure, a) -> answer[0] = a);
        engine.run(100);

        stream.leave();
        engine.run(3000);

        assertTrue(answer[0].contains("그만뒀어요"), answer[0]);
        assertEquals(0, flips());
    }

    // ----- 저절로 하는 확인: 붙은 뒤 마우스를 움직이기 전에 한 번, PC 마다 Pocketop 프로세스에서 한 번 -----
    @Test
    void 붙은_뒤_움직이기_전에_마우스가_멈추면_저절로_보고_꺼진_PC_커서를_켠다() {
        streamingOnScreen();
        engine.pcCursorShown = false;
        engine.capture();

        engine.run(StreamInput.QUIET_MS + 4000);

        assertTrue(engine.pcCursorShown);
        assertTrue(engine.lastCheck().contains("꺼져 있어 켰어요"), engine.lastCheck());
        assertTrue(input.status().contains("켜진 것을 봤음"), input.status());
    }

    @Test
    void 마우스를_움직인_뒤에는_저절로_보지_않는다() {
        // PC 커서 자리를 모른다: 절대 좌표를 보내면 손에 쥔 커서가 튀고 게임은 화면이 튈 수 있다
        streamingOnScreen();
        engine.pcCursorShown = false;
        input.moveBy(5f, 3f);
        engine.log.clear();

        engine.run(StreamInput.QUIET_MS + 4000);

        assertNull(engine.lastCheck());
        assertEquals(List.of(), engine.log);
    }

    @Test
    void 저절로_보는_중에_움직이면_그만두고_다시_보지_않는다() {
        streamingOnScreen();
        engine.pcCursorShown = false;
        engine.capture();
        for (int i = 0; i < 300 && engine.log.stream().noneMatch(l -> l.startsWith("pos ")); i++) engine.run(10);

        input.moveBy(4f, 0f);
        engine.run(StreamInput.QUIET_MS + 4000);

        assertTrue(engine.lastCheck().contains("그만둠"), engine.lastCheck());
        assertFalse(engine.pcCursorShown, "다음에 붙을 때 다시 본다");
    }

    @Test
    void 저절로_보는_중에_누르면_그만두고_마우스가_멈추면_다시_본다() {
        streamingOnScreen();
        engine.pcCursorShown = false;
        engine.capture();
        for (int i = 0; i < 300 && engine.log.stream().noneMatch(l -> l.startsWith("pos ")); i++) engine.run(10);

        input.button(StreamInput.BUTTON_LEFT, true);
        input.button(StreamInput.BUTTON_LEFT, false);
        engine.run(StreamInput.QUIET_MS + 4000);

        assertTrue(engine.pcCursorShown, "누르기만 했으면 PC 커서 자리는 그대로라 다시 본다");
    }

    @Test
    void 켜진_것을_본_PC_는_다시_붙어도_저절로_보지_않는다() {
        streamingOnScreen();
        engine.run(StreamInput.QUIET_MS + 4000);
        assertTrue(engine.lastCheck().contains("이미 맞아요"), engine.lastCheck());

        stream.leave();
        stream.enter();
        engine.events.started();
        input.pocketopSpot(1280f, 720f, 0, 0, 2560, 1440);
        engine.notes.clear();
        engine.log.clear();
        engine.run(StreamInput.QUIET_MS + 4000);

        assertNull(engine.lastCheck(), "모니터 앱을 바꿀 때마다 PC 커서를 움찔하게 하지 않는다");
        assertEquals(List.of(), engine.log);
    }

    @Test
    void pccursor_로_뒤집으면_다음에_붙을_때_다시_본다() {
        streamingOnScreen();
        engine.run(StreamInput.QUIET_MS + 4000);
        stream.debug("pccursor");
        assertFalse(engine.pcCursorShown);

        stream.leave();
        stream.enter();
        engine.events.started();
        input.pocketopSpot(1280f, 720f, 0, 0, 2560, 1440);
        engine.capture();
        engine.run(StreamInput.QUIET_MS + 4000);

        assertTrue(engine.pcCursorShown);
    }

    @Test
    void 영상_조각_셋으로_커서를_가른다() {
        int w = 96, h = 96;
        int[] plain = new int[w * h];
        java.util.Arrays.fill(plain, 0xff808080);
        int[] at = plain.clone(), moved = plain.clone();
        FakeStreamEngine.drawArrow(at, w, h, 20, 20);
        FakeStreamEngine.drawArrow(moved, w, h, 32, 32);
        assertEquals(PcCursorLook.Look.VISIBLE, PcCursorLook.of(at, moved, at, w, h));
        assertEquals(PcCursorLook.Look.HIDDEN, PcCursorLook.of(plain, plain, plain, w, h));
        int[] other = plain.clone();
        java.util.Arrays.fill(other, 0, w * 10, 0xffffffff);   // 위쪽 띠가 바뀜 (호버 등 커서보다 큰 것)
        assertEquals(PcCursorLook.Look.UNSURE, PcCursorLook.of(plain, other, plain, w, h));
        assertEquals(PcCursorLook.Look.UNSURE, PcCursorLook.of(at, moved, plain, w, h), "제자리로 왔는데 다르면 화면이 바뀐 것");
    }

    // ================= 절대 좌표 =================
    @Test
    void 영상이_모니터를_꽉_채우면_커서_위치가_그대로_간다() {
        assertArrayEquals(new int[]{100, 51}, StreamInput.absolute(100.4f, 50.6f, 0, 0, 2560, 1440));
        assertArrayEquals(new int[]{2559, 1439}, StreamInput.absolute(2559f, 1439f, 0, 0, 2560, 1440));
    }

    @Test
    void 좌우_레터박스가_있으면_영상_사각형_기준으로_옮기고_검은_띠_위는_가장자리로_붙인다() {
        // 모니터 2560x1440 가운데에 4:3 영상 1920x1440 (왼쪽 띠 320)
        assertArrayEquals(new int[]{0, 0}, StreamInput.absolute(320f, 0f, 320, 0, 1920, 1440));
        assertArrayEquals(new int[]{960, 720}, StreamInput.absolute(1280f, 720f, 320, 0, 1920, 1440));
        assertArrayEquals(new int[]{0, 700}, StreamInput.absolute(100f, 700f, 320, 0, 1920, 1440), "왼쪽 띠");
        assertArrayEquals(new int[]{1919, 1439}, StreamInput.absolute(2500f, 1439f, 320, 0, 1920, 1440), "오른쪽 띠");
    }

    @Test
    void 위아래_레터박스도_같다() {
        // 모니터 2560x1440 가운데에 21:9 에 가까운 영상 2560x1080 (위 띠 180)
        assertArrayEquals(new int[]{0, 0}, StreamInput.absolute(0f, 100f, 0, 180, 2560, 1080), "위 띠");
        assertArrayEquals(new int[]{1280, 540}, StreamInput.absolute(1280f, 720f, 0, 180, 2560, 1080));
        assertArrayEquals(new int[]{2559, 1079}, StreamInput.absolute(2559f, 1300f, 0, 180, 2560, 1080), "아래 띠");
    }

    @Test
    void 영상_사각형을_모르면_보내지_않는다() {
        assertNull(StreamInput.absolute(10f, 10f, 0, 0, 0, 0));
    }

    // ================= 즐겨찾기의 단축키 (#157) =================
    @Test
    void 단축키는_차례로_누르고_거꾸로_떼고_쥐고_있던_수식키는_돌려놓는다() {
        streaming();
        down(CTRL_LEFT, StreamInput.MOD_CTRL);
        engine.log.clear();

        assertTrue(input.strike(List.of(42, 23)));   // Shift+I

        assertEquals(List.of("key 113 ↑", "key 59 ↓ mod=1", "key 37 ↓ mod=1", "key 37 ↑ mod=1", "key 59 ↑", "key 113 ↓ mod=2"), engine.log);
    }

    @Test
    void PC_에_붙어_있지_않으면_단축키를_보내지_않고_알린다() {
        assertFalse(input.strike(List.of(23)));
        streaming();
        engine.untranslatable.add(37);
        assertFalse(input.strike(List.of(23)), "PC 로 보낼 수 없는 키");
    }

    // ================= 검색창 (#160) =================
    @Test
    void 검색창을_열기_앞에_눌린_Win_을_Ctrl_로_가린다() {
        streaming();
        input.key(META_LEFT, 125, 3, true, 0, StreamInput.MOD_META);
        engine.log.clear();
        input.coverModifiers();
        assertEquals(List.of("key 113 ↓ mod=10", "key 113 ↑ mod=8"), engine.log, "Ctrl 2, Win 8");
        input.releaseAll();
        engine.log.clear();
        input.coverModifiers();
        assertEquals(List.of(), engine.log);
    }
}
