package io.github.gjaku1031.pocketop.input;

import static org.junit.jupiter.api.Assertions.assertEquals;

import android.view.KeyEvent;

import org.junit.jupiter.api.Test;

/** 키 라우팅 순서: 어느 키가 어디로 가는지, 무엇이 무엇보다 먼저인지 (이슈 #78, 문라이트 갈래는 #85, 모니터 터미널 없앰 #412 ②) */
class KeyRouteTest {

    /** 데스크탑(처음 모니터 앱)에서 키보드를 잡고 있는 보통 상태의 누름 */
    private static KeyRoute.Input key(int code) {
        KeyRoute.Input in = new KeyRoute.Input();
        in.key = code;
        in.action = KeyEvent.ACTION_DOWN;
        in.keyboardCapture = true;
        in.guiApp = true;
        return in;
    }

    private static KeyRoute.Input up(KeyRoute.Input in) { in.action = KeyEvent.ACTION_UP; return in; }
    private static KeyRoute.Input meta(KeyRoute.Input in) { in.meta = true; return in; }
    private static KeyRoute.Input ctrl(KeyRoute.Input in) { in.ctrl = true; return in; }
    private static KeyRoute.Input shift(KeyRoute.Input in) { in.shift = true; return in; }

    private static String route(KeyRoute.Input in) { return KeyRoute.route(in).toString(); }

    @Test void 데스크탑에서는_Cmd_조합까지_모든_키가_게스트로() {
        // ADR-0031 결정 7: Pocketop 의 Cmd 단축키(⌘E 등)는 모니터 터미널과 함께 없앴다. ⌘E 는 KDE 기본(Dolphin)
        for (int k : new int[]{KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_C, KeyEvent.KEYCODE_V, KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_L, KeyEvent.KEYCODE_0}) {
            assertEquals("GUI", route(meta(key(k))), "⌘" + KeyEvent.keyCodeToString(k));
            assertEquals("GUI", route(up(meta(key(k)))), "뗌도");
        }
        assertEquals("GUI", route(key(KeyEvent.KEYCODE_A)));
        assertEquals("GUI", route(key(KeyEvent.KEYCODE_F2)));
        assertEquals("GUI", route(shift(ctrl(key(KeyEvent.KEYCODE_V)))));
        KeyRoute.Input space = ctrl(key(KeyEvent.KEYCODE_SPACE));
        space.hangulToggle = true;
        assertEquals("GUI", route(space), "한/영은 GUI 갈래 안에서 (게스트 pocketop-ime, ADR-0008)");
    }

    @Test void 데스크탑에서_Ctrl_더하기_빼기_0_은_게스트로() {
        // 글자 크기는 폰 터미널에서만 (모니터 터미널을 없앤 뒤 데스크탑 앱의 확대·축소)
        assertEquals("GUI", route(ctrl(key(KeyEvent.KEYCODE_EQUALS))));
        assertEquals("GUI", route(ctrl(key(KeyEvent.KEYCODE_0))));
    }

    @Test void 데스크탑에서_볼륨_전원만_폰으로() {
        assertEquals("SYSTEM", route(key(KeyEvent.KEYCODE_VOLUME_UP)));
        assertEquals("SYSTEM", route(key(KeyEvent.KEYCODE_VOLUME_DOWN)));
        assertEquals("SYSTEM", route(key(KeyEvent.KEYCODE_POWER)));
        assertEquals("GUI", route(key(KeyEvent.KEYCODE_HOME)), "홈 키는 게스트로 (전과 같음)");
    }

    @Test void 데스크탑에서_마우스가_만든_키는_먹는다() {
        // 옆 버튼은 MouseController 가 BTN_SIDE·BTN_EXTRA 로 보낸다. 같은 버튼으로 안드로이드가 만든 키까지 가면 두 번 간다 (#220)
        KeyRoute.Input back = key(KeyEvent.KEYCODE_BACK);
        back.mouseSource = true;
        assertEquals("CONSUME", route(back));
        assertEquals("CONSUME", route(up(back)));
    }

    @Test void 잡은_마우스가_만든_뒤로_키는_안드로이드로_가지_않는다() {
        // 키보드 잡기만 놓은 상태: SYSTEM 으로 가면 Activity 뒤로라 Pocketop 이 빠진다 (#226 리뷰)
        for (int code : new int[]{KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_FORWARD}) {
            KeyRoute.Input released = key(code);
            released.keyboardCapture = false;
            released.mouseSource = true;
            released.mouseCapture = true;
            assertEquals("CONSUME", route(released));
        }
        // 마우스를 놓았으면 폰 화면의 마우스: 안드로이드 뒤로 그대로
        KeyRoute.Input free = key(KeyEvent.KEYCODE_BACK);
        free.keyboardCapture = false;
        free.mouseSource = true;
        assertEquals("SYSTEM", route(free));
    }

    @Test void 모니터_앱이_둘_다_아니면_키는_갈_곳이_없어_먹는다() {
        KeyRoute.Input in = key(KeyEvent.KEYCODE_A);
        in.guiApp = false;
        assertEquals("CONSUME", route(in));
        in.key = KeyEvent.KEYCODE_HOME;
        assertEquals("SYSTEM", route(in));
    }

    /** 모니터 앱이 문라이트일 때의 누름 */
    private static KeyRoute.Input moon(int code) {
        KeyRoute.Input in = key(code);
        in.guiApp = false;
        in.moonlightApp = true;
        in.canSwitch = () -> true;
        return in;
    }

    @Test void 문라이트에서는_Win_Alt_Tab_까지_키가_스트림_PC_로_가고_볼륨_전원_홈은_폰으로() {
        assertEquals("STREAM", route(moon(KeyEvent.KEYCODE_A)));
        assertEquals("STREAM", route(meta(moon(KeyEvent.KEYCODE_D))), "Win+D: Pocketop 의 Cmd 단축키가 아니라 PC 로");
        assertEquals("STREAM", route(moon(KeyEvent.KEYCODE_META_LEFT)));
        KeyRoute.Input altTab = moon(KeyEvent.KEYCODE_TAB);
        altTab.alt = true;
        assertEquals("STREAM", route(altTab));
        assertEquals("STREAM", route(up(moon(KeyEvent.KEYCODE_A))), "뗌도 PC 로");
        assertEquals("SYSTEM", route(moon(KeyEvent.KEYCODE_HOME)), "PC 키 표에 없어 보내도 버려진다: 예전처럼 안드로이드로");
        assertEquals("SYSTEM", route(moon(KeyEvent.KEYCODE_APP_SWITCH)));
        assertEquals("STREAM", route(moon(KeyEvent.KEYCODE_F2)), "F2 도 Pocketop 의 이름 바꾸기가 아니라 PC 로");
        assertEquals("SYSTEM", route(moon(KeyEvent.KEYCODE_VOLUME_UP)));
        assertEquals("SYSTEM", route(moon(KeyEvent.KEYCODE_VOLUME_MUTE)));
        assertEquals("SYSTEM", route(moon(KeyEvent.KEYCODE_POWER)));
    }

    /** Ctrl+Alt+Shift 를 누른 채 */
    private static KeyRoute.Input cas(KeyRoute.Input in) { in.ctrl = in.alt = in.shift = true; return in; }

    @Test void 문라이트에서_Ctrl_Alt_Shift_Q_K_는_Pocketop_이_받는다() {
        assertEquals("SWITCH_APP", route(cas(moon(KeyEvent.KEYCODE_Q))));
        assertEquals("STREAM", route(cas(moon(KeyEvent.KEYCODE_M))), "마우스 모드 전환(M)은 #400 에서 걷어냈다: PC 로");
        assertEquals("STREAM_GRAB", route(cas(moon(KeyEvent.KEYCODE_K))), "문라이트의 K 는 키보드·마우스를 함께");
        // 뗌은 PC 쪽으로 넘긴다: 수식키보다 먼저 눌러 PC 에 눌려 있던 Q 라면 떼야 한다 (누른 적 없는 키의 뗌은 StreamInput 이 버린다)
        assertEquals("STREAM", route(up(cas(moon(KeyEvent.KEYCODE_Q)))));
        assertEquals("STREAM", route(up(cas(moon(KeyEvent.KEYCODE_K)))));
        KeyRoute.Input rep = cas(moon(KeyEvent.KEYCODE_K));
        rep.repeat = 1;
        assertEquals("CONSUME", route(rep), "누르고 있어도 한 번만");
        assertEquals("STREAM", route(cas(moon(KeyEvent.KEYCODE_N))), "그 밖의 Ctrl+Alt+Shift 조합(Apollo 의 PC 커서 토글 N 등)은 PC 로");
        KeyRoute.Input q = moon(KeyEvent.KEYCODE_Q);
        q.ctrl = q.alt = true;
        assertEquals("STREAM", route(q), "Shift 가 빠지면 PC 로");
    }

    @Test void 문라이트에서_키보드를_놓으면_안드로이드로_가고_Pocketop_단축키는_그대로_듣는다() {
        KeyRoute.Input a = moon(KeyEvent.KEYCODE_A);
        a.keyboardCapture = false;
        assertEquals("SYSTEM", route(a));
        KeyRoute.Input k = cas(moon(KeyEvent.KEYCODE_K));
        k.keyboardCapture = false;
        assertEquals("STREAM_GRAB", route(k), "놓은 뒤 다시 잡을 길");
        KeyRoute.Input q = cas(moon(KeyEvent.KEYCODE_Q));
        q.keyboardCapture = false;
        assertEquals("SWITCH_APP", route(q));
    }

    @Test void 문라이트에서_Ctrl_Space_는_PC_의_한영_키가_되고_Space_는_가지_않는다() {
        KeyRoute.Input in = ctrl(moon(KeyEvent.KEYCODE_SPACE));
        in.hangulToggle = true;
        assertEquals("STREAM_HANGUL", route(in));
        in.repeat = 1;
        assertEquals("CONSUME", route(in), "누르고 있어도 한 번만");
        in.repeat = 0;
        // Space 를 먼저 누르고 Ctrl 을 누른 뒤 Space 를 떼면, PC 에 눌려 있던 Space 를 떼야 한다
        assertEquals("STREAM", route(up(in)));
        assertEquals("STREAM", route(moon(KeyEvent.KEYCODE_SPACE)), "Ctrl 없는 Space 는 PC 로");
    }

    @Test void 문라이트에서_Ctrl_말고_다른_수식키가_함께면_Space_조합은_PC_로_간다() {
        KeyRoute.Input in = shift(ctrl(moon(KeyEvent.KEYCODE_SPACE)));
        in.hangulToggle = true;
        assertEquals("STREAM", route(in), "Ctrl+Shift+Space");
        in = ctrl(moon(KeyEvent.KEYCODE_SPACE));
        in.hangulToggle = true;
        in.alt = true;
        assertEquals("STREAM", route(in), "Ctrl+Alt+Space");
        in = meta(ctrl(moon(KeyEvent.KEYCODE_SPACE)));
        in.hangulToggle = true;
        assertEquals("STREAM", route(in), "Ctrl+Win+Space");
    }

    @Test void 데스크탑의_Ctrl_Alt_Shift_Q_는_갈_앱이_있을_때만_Pocketop_이_받는다() {
        KeyRoute.Input q = cas(key(KeyEvent.KEYCODE_Q));
        assertEquals("GUI", route(q), "갈 곳이 없으면 다른 조합처럼 게스트로");
        q.canSwitch = () -> true;
        assertEquals("SWITCH_APP", route(q));
        q.repeat = 1;
        assertEquals("CONSUME", route(q), "누르고 있어도 한 번만");
    }

    @Test void 문라이트를_나온_Q_는_뗄_때까지_먹는다() {
        // Ctrl+Alt+Shift+Q 로 데스크탑에 돌아온 뒤에도 Q 를 누르고 있으면 반복이 온다: 데스크탑에 q 가 들어가면 안 된다
        KeyRoute.Input rep = cas(key(KeyEvent.KEYCODE_Q));
        rep.repeat = 3;
        rep.heldSinceSwitch = true;
        assertEquals("CONSUME", route(rep));
        assertEquals("CONSUME", route(up(rep)));
        KeyRoute.Input other = key(KeyEvent.KEYCODE_Q);
        assertEquals("GUI", route(other), "뗀 뒤의 Q 는 데스크탑으로");
    }

    @Test void 문라이트에서_마우스가_만든_키는_먹는다() {
        // 옆 버튼·우클릭을 안드로이드가 BACK·FORWARD 키로도 알린다. 버튼은 마우스 쪽에서 이미 PC 로 보냈다
        KeyRoute.Input back = moon(KeyEvent.KEYCODE_BACK);
        back.mouseSource = true;
        assertEquals("CONSUME", route(back));
        assertEquals("CONSUME", route(up(back)));
        KeyRoute.Input nav = moon(KeyEvent.KEYCODE_BACK);
        nav.virtualKeyboard = true;
        assertEquals("PHONE_BACK", route(up(nav)), "폰 화면의 뒤로 버튼은 문라이트에서도 폰 뒤로");
    }

    @Test void 잡기_토글은_키보드를_놓아도_동작하고_나머지는_안드로이드로() {
        KeyRoute.Input in = shift(ctrl(key(KeyEvent.KEYCODE_K)));
        in.alt = true;
        in.keyboardCapture = false;
        assertEquals("TOGGLE_KEYBOARD", route(in));
        in.key = KeyEvent.KEYCODE_M;
        assertEquals("TOGGLE_MOUSE", route(in));
        assertEquals("CONSUME", route(up(in)));
        KeyRoute.Input other = key(KeyEvent.KEYCODE_A);
        other.keyboardCapture = false;
        assertEquals("SYSTEM", route(other));
    }

    @Test void 화면_뒤로_버튼은_뗄_때_폰_뒤로() {
        KeyRoute.Input in = key(KeyEvent.KEYCODE_BACK);
        in.virtualKeyboard = true;
        assertEquals("CONSUME", route(in));
        assertEquals("PHONE_BACK", route(up(in)));
    }

    @Test void 폰_터미널이_열려_있으면_키는_모두_폰_터미널로() {
        KeyRoute.Input a = key(KeyEvent.KEYCODE_A);
        a.phoneTerminal = true;
        assertEquals("PHONE_TERMINAL", route(a));
        KeyRoute.Input cmd = meta(key(KeyEvent.KEYCODE_K));
        cmd.phoneTerminal = true;
        assertEquals("PHONE_TERMINAL", route(cmd), "모니터 명령보다 먼저");
        KeyRoute.Input back = up(key(KeyEvent.KEYCODE_BACK));
        back.virtualKeyboard = true;
        back.phoneTerminal = true;
        assertEquals("PHONE_TERMINAL", route(back), "뒤로 가기는 폰 터미널이 닫는다");
        KeyRoute.Input released = key(KeyEvent.KEYCODE_A);
        released.keyboardCapture = false;
        released.phoneTerminal = true;
        assertEquals("PHONE_TERMINAL", route(released), "키보드를 놓은 상태여도");
        KeyRoute.Input gui = key(KeyEvent.KEYCODE_A);
        gui.phoneTerminal = true;
        assertEquals("PHONE_TERMINAL", route(gui), "모니터가 데스크탑이어도");
    }

    @Test void 폰_터미널이_열려_있으면_모니터가_문라이트여도_키는_폰_터미널로_가고_스트림_PC_로는_가지_않는다() {
        // 순서: 폰 터미널 갈래가 문라이트 갈래(Pocketop 단축키 Q·M·K, 한/영, STREAM)보다 먼저다 (#101 이 #85 보다 앞)
        KeyRoute.Input a = moon(KeyEvent.KEYCODE_A);
        a.phoneTerminal = true;
        assertEquals("PHONE_TERMINAL", route(a));
        KeyRoute.Input q = cas(moon(KeyEvent.KEYCODE_Q));
        q.phoneTerminal = true;
        assertEquals("PHONE_TERMINAL", route(q), "문라이트 끊기 단축키도 폰 터미널의 키");
        KeyRoute.Input k = cas(moon(KeyEvent.KEYCODE_K));
        k.phoneTerminal = true;
        k.keyboardCapture = false;
        assertEquals("PHONE_TERMINAL", route(k));
        KeyRoute.Input space = ctrl(moon(KeyEvent.KEYCODE_SPACE));
        space.phoneTerminal = true;
        space.hangulToggle = true;
        assertEquals("PHONE_TERMINAL", route(space), "Ctrl+Space 는 PC 의 한/영이 아니라 폰 터미널의 한/영");
        KeyRoute.Input win = moon(KeyEvent.KEYCODE_META_LEFT);
        win.phoneTerminal = true;
        assertEquals("PHONE_TERMINAL", route(up(win)), "뗌도");
        KeyRoute.Input held = cas(moon(KeyEvent.KEYCODE_Q));
        held.phoneTerminal = true;
        held.heldSinceSwitch = true;
        assertEquals("PHONE_TERMINAL", route(held));
        KeyRoute.Input plus = ctrl(moon(KeyEvent.KEYCODE_EQUALS));
        plus.phoneTerminal = true;
        assertEquals("TEXT_SIZE 2", route(plus), "글자 크기는 폰 터미널 규칙 그대로");
        KeyRoute.Input vol = moon(KeyEvent.KEYCODE_VOLUME_UP);
        vol.phoneTerminal = true;
        assertEquals("SYSTEM", route(vol));
    }

    @Test void 폰_터미널이_닫혀_있으면_문라이트_갈래는_그대로다() {
        assertEquals("STREAM", route(moon(KeyEvent.KEYCODE_A)));
        assertEquals("SWITCH_APP", route(cas(moon(KeyEvent.KEYCODE_Q))));
        assertEquals("STREAM", route(ctrl(moon(KeyEvent.KEYCODE_EQUALS))), "문라이트에서 Ctrl+= 는 Pocketop 의 글자 크기가 아니라 PC 로");
    }

    @Test void 폰_터미널에서도_볼륨_전원_홈은_안드로이드로() {
        for (int k : new int[]{KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_HOME}) {
            KeyRoute.Input in = key(k);
            in.phoneTerminal = true;
            assertEquals("SYSTEM", route(in));
        }
    }

    @Test void 폰_터미널에서도_Ctrl_더하기_빼기_0_은_글자_크기() {
        KeyRoute.Input plus = ctrl(key(KeyEvent.KEYCODE_EQUALS));
        plus.phoneTerminal = true;
        assertEquals("TEXT_SIZE 2", route(plus));
        KeyRoute.Input shiftPlus = shift(ctrl(key(KeyEvent.KEYCODE_EQUALS)));
        shiftPlus.phoneTerminal = true;
        assertEquals("TEXT_SIZE 2", route(shiftPlus), "Ctrl+Shift+= ('+')");
        KeyRoute.Input pad = ctrl(key(KeyEvent.KEYCODE_NUMPAD_SUBTRACT));
        pad.phoneTerminal = true;
        assertEquals("TEXT_SIZE -2", route(pad));
        KeyRoute.Input zero = ctrl(key(KeyEvent.KEYCODE_0));
        zero.phoneTerminal = true;
        assertEquals(KeyRoute.TEXT_RESET, KeyRoute.route(zero).textDelta);
        KeyRoute.Input released = up(ctrl(key(KeyEvent.KEYCODE_MINUS)));
        released.phoneTerminal = true;
        assertEquals("CONSUME", route(released), "뗌은 셸로 보내지 않고 먹는다");
        KeyRoute.Input noCtrl = key(KeyEvent.KEYCODE_MINUS);
        noCtrl.phoneTerminal = true;
        assertEquals("PHONE_TERMINAL", route(noCtrl), "Ctrl 없는 '-' 는 셸로");
    }

    // ================= 모니터 모달 (#19) =================
    private static KeyRoute.Input modal(KeyRoute.Input in) { in.monitorModal = true; return in; }

    private static KeyRoute.Input moon(KeyRoute.Input in) { in.guiApp = false; in.moonlightApp = true; in.canSwitch = () -> true; return in; }

    @Test void 모니터_모달이_떠_있으면_데스크탑으로_갈_키는_모두_모달로() {
        for (int k : new int[]{KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_F2, KeyEvent.KEYCODE_SHIFT_LEFT,
                KeyEvent.KEYCODE_MOVE_HOME}) {
            assertEquals("MONITOR_MODAL", route(modal(key(k))), KeyEvent.keyCodeToString(k));
            assertEquals("MONITOR_MODAL", route(up(modal(key(k)))), "뗌도");
        }
        assertEquals("MONITOR_MODAL", route(modal(meta(key(KeyEvent.KEYCODE_E)))), "⌘ 조합도 게스트로 가지 않는다");
        KeyRoute.Input space = modal(ctrl(key(KeyEvent.KEYCODE_SPACE)));
        space.hangulToggle = true;
        assertEquals("MONITOR_MODAL", route(space), "한/영도");
    }

    @Test void 모니터_모달이_떠_있으면_문라이트의_키도_PC_로_가지_않는다() {
        assertEquals("MONITOR_MODAL", route(modal(moon(key(KeyEvent.KEYCODE_W)))));
        assertEquals("MONITOR_MODAL", route(up(modal(moon(key(KeyEvent.KEYCODE_W))))));
        KeyRoute.Input space = modal(moon(ctrl(key(KeyEvent.KEYCODE_SPACE))));
        space.hangulToggle = true;
        assertEquals("MONITOR_MODAL", route(space), "PC 의 한/영 키도 보내지 않는다");
    }

    @Test void 모니터_모달이_떠_있어도_볼륨_전원과_Pocketop_단축키는_그대로() {
        assertEquals("SYSTEM", route(modal(key(KeyEvent.KEYCODE_VOLUME_UP))));
        assertEquals("SYSTEM", route(modal(key(KeyEvent.KEYCODE_POWER))));
        assertEquals("SYSTEM", route(modal(key(KeyEvent.KEYCODE_HOME))), "안드로이드의 홈 키는 문라이트에서처럼 폰으로");
        KeyRoute.Input k = modal(shift(ctrl(key(KeyEvent.KEYCODE_K))));
        k.alt = true;
        assertEquals("TOGGLE_KEYBOARD", route(k));
        KeyRoute.Input q = modal(moon(shift(ctrl(key(KeyEvent.KEYCODE_Q)))));
        q.alt = true;
        assertEquals("SWITCH_APP", route(q));
    }

    @Test void 키보드를_놓았으면_모니터_모달이_떠_있어도_키는_안드로이드로() {
        KeyRoute.Input in = modal(key(KeyEvent.KEYCODE_ENTER));
        in.keyboardCapture = false;
        assertEquals("SYSTEM", route(in));
    }

    @Test void 폰_터미널이_열려_있으면_모니터_모달보다_폰_터미널이_먼저다() {
        KeyRoute.Input in = modal(key(KeyEvent.KEYCODE_ENTER));
        in.phoneTerminal = true;
        assertEquals("PHONE_TERMINAL", route(in));
    }

    @Test void 모달이_삼킨_키는_닫힌_뒤_뗄_때까지_먹는다() {
        KeyRoute.Input in = key(KeyEvent.KEYCODE_ENTER);
        in.heldSinceModal = true;
        in.repeat = 3;
        assertEquals("CONSUME", route(in));
        assertEquals("CONSUME", route(up(in)));
    }

    /** 명령이 넣은 키 ({@code input key}·{@code input combo}) */
    private static KeyRoute.Input injected(KeyRoute.Input in) { in.injected = true; return in; }

    @Test void 명령이_넣은_키는_데스크탑과_폰_터미널에만_간다() {
        // ADR-0070 결정 4: 바깥 키보드와 같은 갈래를 타되, 사람만 가야 할 곳(안드로이드·모니터 모달·게임 스트리밍 PC)이면 버린다
        assertEquals("GUI", route(injected(key(KeyEvent.KEYCODE_A))));
        assertEquals("GUI", route(injected(meta(key(KeyEvent.KEYCODE_E)))), "데스크탑의 ⌘ 조합은 게스트 것");
        KeyRoute.Input term = injected(key(KeyEvent.KEYCODE_A));
        term.phoneTerminal = true;
        assertEquals("PHONE_TERMINAL", route(term));
        KeyRoute.Input size = injected(ctrl(key(KeyEvent.KEYCODE_EQUALS)));
        size.phoneTerminal = true;
        assertEquals("TEXT_SIZE 2", route(size));
    }

    @Test void 명령이_넣은_키는_스트리밍_PC_모니터_모달_안드로이드로_가지_않는다() {
        KeyRoute.Input stream = injected(key(KeyEvent.KEYCODE_A));
        stream.guiApp = false;
        stream.moonlightApp = true;
        assertEquals("REFUSED STREAM", route(stream), "다른 컴퓨터에 사람 대신 치지 않는다");
        KeyRoute.Input hangul = injected(ctrl(key(KeyEvent.KEYCODE_SPACE)));
        hangul.guiApp = false;
        hangul.moonlightApp = true;
        hangul.hangulToggle = true;
        assertEquals("REFUSED STREAM_HANGUL", route(hangul));
        KeyRoute.Input grab = injected(shift(ctrl(key(KeyEvent.KEYCODE_K))));
        grab.alt = true;
        grab.guiApp = false;
        grab.moonlightApp = true;
        assertEquals("REFUSED STREAM_GRAB", route(grab));
        KeyRoute.Input modal = injected(key(KeyEvent.KEYCODE_ENTER));
        modal.monitorModal = true;
        assertEquals("REFUSED MONITOR_MODAL", route(modal), "Pocketop 이 묻는 창에 사람 대신 답하지 않는다");
        KeyRoute.Input released = injected(key(KeyEvent.KEYCODE_A));
        released.keyboardCapture = false;
        assertEquals("REFUSED SYSTEM", route(released), "키보드를 놓았으면 키는 안드로이드 것");
        assertEquals("REFUSED SYSTEM", route(injected(key(KeyEvent.KEYCODE_VOLUME_UP))));
        KeyRoute.Input back = injected(key(KeyEvent.KEYCODE_BACK));
        back.virtualKeyboard = true;
        assertEquals("CONSUME", route(back), "화면 뒤로의 누름은 먹기만 한다 (뒤로 키는 이름표에도 없다)");
        assertEquals("REFUSED PHONE_BACK", route(up(back)));
    }

    @Test void 바깥_키보드의_키는_넣은_키_칸의_영향을_받지_않는다() {
        KeyRoute.Input stream = key(KeyEvent.KEYCODE_A);
        stream.guiApp = false;
        stream.moonlightApp = true;
        assertEquals("STREAM", route(stream));
        KeyRoute.Input modal = key(KeyEvent.KEYCODE_ENTER);
        modal.monitorModal = true;
        assertEquals("MONITOR_MODAL", route(modal));
    }

    @Test void 폰_글_칸에_포커스가_있으면_글쇠는_안드로이드로_Pocketop_단축키와_뒤로는_그대로() {
        KeyRoute.Input a = key(KeyEvent.KEYCODE_A);
        a.phoneField = true;
        assertEquals("PHONE_FIELD", route(a), "검색 칸이 받는다");
        KeyRoute.Input esc = key(KeyEvent.KEYCODE_ESCAPE);
        esc.phoneField = true;
        assertEquals("PHONE_FIELD", route(esc), "Esc 도 칸이 받아 검색을 비운다");
        KeyRoute.Input released = key(KeyEvent.KEYCODE_A);
        released.keyboardCapture = false;
        released.phoneField = true;
        assertEquals("PHONE_FIELD", route(released), "키보드를 놓았어도 칸 갈래 (거절 까닭을 가르려고)");
        KeyRoute.Input k = shift(ctrl(key(KeyEvent.KEYCODE_K)));
        k.alt = true;
        k.phoneField = true;
        assertEquals("TOGGLE_KEYBOARD", route(k), "키보드 잡기 단축키는 그대로");
        KeyRoute.Input back = up(key(KeyEvent.KEYCODE_BACK));
        back.virtualKeyboard = true;
        back.phoneField = true;
        assertEquals("PHONE_BACK", route(back), "화면의 뒤로는 폰 화면이 받아 검색부터 비운다");
    }

    /** 명령({@code input key})이 넣은 키는 폰 화면의 설정 검색 칸에 닿지 않는다: 까닭(PHONE_FIELD)이 거절 글을 가른다 */
    @Test void 넣은_키는_폰_글_칸에_닿지_않는다() {
        KeyRoute.Input a = injected(key(KeyEvent.KEYCODE_A));
        a.phoneField = true;
        assertEquals("REFUSED PHONE_FIELD", route(a));
        KeyRoute.Input released = injected(key(KeyEvent.KEYCODE_A));
        released.keyboardCapture = false;
        released.phoneField = true;
        assertEquals("REFUSED PHONE_FIELD", route(released), "키보드를 놓았어도 까닭은 칸");
    }
}
