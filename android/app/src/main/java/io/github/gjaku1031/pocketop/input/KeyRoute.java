package io.github.gjaku1031.pocketop.input;

import android.view.KeyEvent;

/**
 * 키 라우팅: 키·수식키·지금 상태 → 그 키를 어디로 보낼지. 판단만 하는 순수 함수이고, 보내는 일은 {@link PocketopActivity} 가 한다.
 * 위에서부터 처음 맞는 칸으로 간다. 순서가 곧 규칙이다.
 * 모니터 앱은 데스크탑·문라이트 둘이다 (ADR-0031): Pocketop 의 Cmd 단축키는 없다. 데스크탑의 ⌘ 조합은 모두 게스트 KDE(Super)로 간다.
 * 모니터 화면이 없어도 키는 지금 모니터 앱으로 간다 (데스크탑이 없으면 GuiClient 가 버린다).
 */
public final class KeyRoute {
    private KeyRoute() { }

    /** 키가 갈 곳 */
    public enum Kind {
        /** 안드로이드에 넘긴다 (super.dispatchKeyEvent: 볼륨·전원 등) */
        SYSTEM,
        /** 먹고 아무것도 하지 않는다 (단축키의 뗌·반복, 단축키가 없는 Cmd 조합) */
        CONSUME,
        /** 폰 터미널이 열려 있다: 키는 모두 그쪽으로 ({@link PhoneTerminal#key}, 뒤로 가기·한/영 조합 포함) */
        PHONE_TERMINAL,
        /** 폰 화면의 글 칸(설정 검색)에 포커스가 있다: 안드로이드에 넘겨 그 칸이 받는다 (super.dispatchKeyEvent) */
        PHONE_FIELD,
        /** 폰 화면 뒤로 (화면 내비게이션 바 뒤로를 뗄 때) */
        PHONE_BACK,
        /** 모니터 모달이 떠 있다: 모니터 앱으로 갈 키는 모두 모달이 받는다. 답이 아닌 키는 모달이 삼킨다 */
        MONITOR_MODAL,
        /** Ctrl+Alt+Shift+K / M: 키보드·마우스 잡기 토글 (놓은 상태에서도) */
        TOGGLE_KEYBOARD,
        TOGGLE_MOUSE,
        /** 데스크탑(게스트 Chrome 포함): 한글 조합 뒤 스캔코드 그대로 컴포지터로 */
        GUI,
        /** 문라이트: 스트림 PC 로 (누름·뗌 모두) */
        STREAM,
        /** 문라이트 Ctrl+Space: PC 에 한/영 키 */
        STREAM_HANGUL,
        /** Ctrl+Alt+Shift+Q: 다음 모니터 앱으로 ({@link MonitorApps#switchNext}) */
        SWITCH_APP,
        /** 문라이트 Ctrl+Alt+Shift+K: 키보드·마우스를 함께 놓기/잡기 (놓은 상태에서도) */
        STREAM_GRAB,
        /** Ctrl + / − / 0: 폰 터미널 글자 크기 ({@link #textDelta}) */
        TEXT_SIZE,
        /**
         * 명령({@code input key}·{@code input combo})이 넣은 키인데 가려던 갈래가 막힌 곳이다: 버린다. 가려던 갈래는 {@link Route#refused}.
         * 막힌 곳은 안드로이드(시스템 키·폰 뒤로), 모니터 모달, 게임 스트리밍 PC 다 (명령이 사람 대신 Pocketop 의 창에 답하거나 다른 컴퓨터에 치지 않게)
         */
        REFUSED
    }

    /** {@link Kind#TEXT_SIZE} 의 textDelta: 기본 크기로 */
    public static final int TEXT_RESET = Integer.MIN_VALUE;

    /** 판단 결과 */
    public static final class Route {
        public final Kind kind;
        /** TEXT_SIZE 일 때만: +2 / −2 / {@link #TEXT_RESET} */
        public final int textDelta;
        /** REFUSED 일 때만: 넣은 키가 가려던 갈래. 그 밖에는 null */
        public final Kind refused;
        private Route(Kind kind, int textDelta) { this(kind, textDelta, null); }
        private Route(Kind kind, int textDelta, Kind refused) { this.kind = kind; this.textDelta = textDelta; this.refused = refused; }
        @Override public String toString() { return kind + (kind == Kind.TEXT_SIZE ? " " + textDelta : kind == Kind.REFUSED ? " " + refused : ""); }
    }

    private static Route to(Kind k) { return new Route(k, 0); }

    /** 키 하나와 그때 상태. KeyEvent 를 읽어 채우는 일은 PocketopActivity 가 한다 (단위 테스트의 android.jar 는 껍데기라) */
    public static final class Input {
        public int key;
        /** KeyEvent.ACTION_DOWN / ACTION_UP / ACTION_MULTIPLE */
        public int action;
        public int repeat;
        public boolean ctrl, alt, shift, meta;
        /** 화면 내비게이션 바(가상 키보드 장치)에서 온 키 */
        public boolean virtualKeyboard;
        /** KeyEvent.isModifierKey(key) */
        public boolean modifierKey;
        /** 폰 터미널이 열려 있음 */
        boolean phoneTerminal;
        /** 폰 화면의 글 칸(설정 검색)에 포커스가 있다: 글쇠는 그 칸으로 (안드로이드 갈래) */
        boolean phoneField;
        /** 마우스 장치가 만든 키 (옆 버튼·우클릭 → BACK·FORWARD) */
        public boolean mouseSource;
        /** 마우스를 잡고 있는지 (포인터 캡처: 마우스 버튼은 MouseController 가 받는다) */
        boolean mouseCapture;
        /** 모니터 앱을 바꾼 단축키의 글자 키(Q)가 그 뒤로 아직 눌려 있다 */
        boolean heldSinceSwitch;
        /** 모니터 모달이 떠 있다 (결정 41) */
        boolean monitorModal;
        /** 모니터 모달이 삼킨 키가 모달이 닫힌 뒤에도 아직 눌려 있다 */
        boolean heldSinceModal;
        /** 한/영 토글 키인지 (HangulKeys 가 만든 키의 isToggle: 눌러 둔 Ctrl 타일 포함) */
        public boolean hangulToggle;
        /** 명령({@code input key}·{@code input combo})이 넣은 키 (바깥 키보드가 아니다): 막힌 갈래면 {@link Kind#REFUSED} */
        public boolean injected;

        /** 키보드를 잡고 있는지 (놓으면 안드로이드로) */
        boolean keyboardCapture;
        /** 모니터 앱이 데스크탑 */
        public boolean guiApp;
        /** 모니터 앱이 문라이트 */
        public boolean moonlightApp;
        /** 전환이 갈 다른 모니터 앱이 있다. 저장된 PC 를 읽는 값이라 그 단축키일 때만 묻는다 */
        public java.util.function.BooleanSupplier canSwitch = () -> false;

        boolean down() { return action == KeyEvent.ACTION_DOWN; }
        boolean firstDown() { return down() && repeat == 0; }
    }

    static Route route(Input in) {
        Route r = natural(in);
        if (!in.injected) return r;
        // 명령이 넣은 키는 바깥 키보드와 같은 규칙으로 갈래를 정한 뒤, 사람만 가야 할 곳이면 버린다 (ADR-0070 결정 4).
        // Pocketop 의 단축키(잡기 바꿈·모니터 앱 전환)·데스크탑·폰 터미널·글자 크기는 그대로다: 게스트 프로그램이 이미 가진 힘보다 늘지 않는다
        switch (r.kind) {
            case SYSTEM: case PHONE_FIELD: case PHONE_BACK: case MONITOR_MODAL: case STREAM: case STREAM_HANGUL: case STREAM_GRAB:
                return new Route(Kind.REFUSED, 0, r.kind);
            default:
                return r;
        }
    }

    /** 바깥 키보드의 키가 가는 갈래 (위에서부터 처음 맞는 칸) */
    private static Route natural(Input in) {
        int k = in.key;
        // 폰 터미널: 잡기 토글·키보드 놓기보다 먼저 (모니터가 없을 때 쓰는 화면이라 모니터 쪽 규칙은 타지 않는다). 볼륨·전원·홈만 안드로이드로
        // 글자 크기(Ctrl + / − / 0)는 TEXT_SIZE 칸에 (폰 터미널 크기)
        if (in.phoneTerminal) {
            if (systemKey(k)) return to(Kind.SYSTEM);
            Route size = textSize(in);
            return size != null ? size : to(Kind.PHONE_TERMINAL);
        }
        if (k == KeyEvent.KEYCODE_BACK && in.virtualKeyboard)
            return to(in.action == KeyEvent.ACTION_UP ? Kind.PHONE_BACK : Kind.CONSUME);
        // 잡은 마우스의 옆 버튼이 만든 BACK·FORWARD 키: 버튼은 MouseController 가 이미 넘겼다 (데스크탑 BTN_SIDE·문라이트 X1).
        // 키보드 잡기를 놓았어도 SYSTEM(안드로이드 뒤로)으로 가면 Pocketop 이 빠진다.
        // 마우스를 놓았으면 폰 화면의 마우스라 안드로이드 뒤로 그대로
        if (in.mouseSource && in.mouseCapture && (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_FORWARD)) return to(Kind.CONSUME);
        // Ctrl+Alt+Shift+Q 로 모니터 앱을 바꾼 뒤 아직 눌린 Q: 반복이 그 앱에 글자로 들어가지 않게 뗄 때까지 먹는다
        if (in.heldSinceSwitch) return to(Kind.CONSUME);
        // 모니터 모달에 답한 ⏎ 를 누르고 있다: 모달이 닫힌 뒤의 반복과 뗌이 모니터 앱에 가지 않게 뗄 때까지 먹는다
        if (in.heldSinceModal) return to(Kind.CONSUME);
        // 모니터 앱 전환. 갈 곳이 없으면 다른 조합처럼 지금 앱으로 간다
        if (k == KeyEvent.KEYCODE_Q && in.ctrl && in.alt && in.shift && in.down() && in.canSwitch.getAsBoolean()) return to(in.firstDown() ? Kind.SWITCH_APP : Kind.CONSUME);
        // 문라이트의 Pocketop 단축키: K 키보드·마우스 잡기. 아래 잡기 토글보다 먼저 — 같은 K 가 문라이트에서는 뜻이 다르다.
        // M(마우스 절대 ↔ 상대)은 걷어냈다 (상대 모드 하나): 문라이트에서는 다른 조합처럼 PC 로 간다.
        // 누름만 Pocketop 이 받는다. 뗌은 아래로 흘려 PC 쪽에 맡긴다: 수식키보다 먼저 눌러 PC 에 눌려 있던 키라면 떼야 한다
        if (in.moonlightApp && in.ctrl && in.alt && in.shift && in.down() && k == KeyEvent.KEYCODE_K)
            return to(in.firstDown() ? Kind.STREAM_GRAB : Kind.CONSUME);
        if (!in.moonlightApp && in.ctrl && in.alt && in.shift && (k == KeyEvent.KEYCODE_K || k == KeyEvent.KEYCODE_M)) {
            if (!in.firstDown()) return to(Kind.CONSUME);
            return to(k == KeyEvent.KEYCODE_K ? Kind.TOGGLE_KEYBOARD : Kind.TOGGLE_MOUSE);
        }
        // 폰 화면의 글 칸에 치는 중: 키보드를 잡고 있어도 그 칸이 받는다 (안드로이드가 포커스 뷰에 준다). 위의 Pocketop 단축키는 그대로다
        if (in.phoneField) return to(Kind.PHONE_FIELD);
        if (!in.keyboardCapture) return to(Kind.SYSTEM);
        // 모니터 모달 (결정 41): 떠 있는 동안 모니터 앱으로 갈 키는 모두 모달이 받는다. 게스트와 스트림 PC 에는 하나도 가지 않는다.
        // 위의 Pocketop 단축키(잡기 바꿈, 모니터 앱 전환)는 그대로다: 모달이 떠 있어도 키보드를 폰으로 돌릴 수 있어야 한다.
        // 키보드를 놓았으면 키는 폰 것이라 모달도 받지 않는다 (폰 모달로 답한다)
        if (in.monitorModal) return to(systemKey(k) ? Kind.SYSTEM : Kind.MONITOR_MODAL);
        // 문라이트: 스트림 PC 로 (Win, Alt+Tab 까지). Pocketop 의 Cmd 단축키·한글 조합은 쓰지 않는다.
        // 볼륨·전원은 폰이 하고, 홈·최근 앱 키는 PC 키 표(상류 KeyboardTranslator)에 없어 보내도 버려지므로 안드로이드에 둔다
        if (in.moonlightApp) {
            if (systemKey(k)) return to(Kind.SYSTEM);
            if (in.mouseSource) return to(Kind.CONSUME);
            // Ctrl+Space (다른 수식키 없이): Pocketop 의 한/영 자리. PC 에는 Space 대신 한/영 키(VK_HANGUL)를 보낸다 (조합은 Windows IME 가 한다).
            // Ctrl+Shift+Space 같은 조합은 PC 프로그램의 단축키라 그대로 보낸다. 뗌은 PC 쪽에 맡긴다 (Space 를 먼저 누르고 Ctrl 을 눌렀을 수 있다)
            if (in.hangulToggle && !in.alt && !in.shift && !in.meta && in.down())
                return to(in.firstDown() ? Kind.STREAM_HANGUL : Kind.CONSUME);
            return to(Kind.STREAM);
        }
        // 데스크탑: 모든 키(⌘ 조합 포함)를 게스트로 (ADR-0031 결정 7, ⌘E = KDE 기본 Dolphin). 볼륨·전원만 폰이 한다
        if (in.guiApp) {
            if (k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_POWER) return to(Kind.SYSTEM);
            // 마우스 옆 버튼이 만든 BACK·FORWARD 키: 버튼은 마우스 쪽에서 이미 BTN_SIDE·BTN_EXTRA 로 보냈다 (문라이트와 같음)
            if (in.mouseSource) return to(Kind.CONSUME);
            return to(Kind.GUI);
        }
        // 그 밖 (모니터 앱이 둘 다 아님): 키가 갈 곳이 없다. 볼륨·전원·홈만 안드로이드로, 나머지는 폰 셸로 새지 않게 먹는다.
        // 데스크탑의 모니터 안내 동안은 위 GUI 칸이다: 컴포지터가 없으면 GuiClient 가 버린다
        if (systemKey(k)) return to(Kind.SYSTEM);
        return to(Kind.CONSUME);
    }

    /** 문라이트에서도 안드로이드가 받는 키: 볼륨·전원·홈·최근 앱 */
    private static boolean systemKey(int k) {
        return k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_VOLUME_MUTE
                || k == KeyEvent.KEYCODE_POWER || k == KeyEvent.KEYCODE_HOME || k == KeyEvent.KEYCODE_APP_SWITCH;
    }

    /**
     * Ctrl + / − / 0: 폰 터미널 글자 크기.
     * 누름(반복 포함)은 TEXT_SIZE(±2 / {@link #TEXT_RESET}), 뗌은 CONSUME, 글자 크기 키가 아니면 null
     */
    private static Route textSize(Input in) {
        if (!in.ctrl || in.alt) return null;
        int k = in.key, delta = 0;
        if (k == KeyEvent.KEYCODE_EQUALS || k == KeyEvent.KEYCODE_PLUS || k == KeyEvent.KEYCODE_NUMPAD_ADD) delta = 2;
        else if (k == KeyEvent.KEYCODE_MINUS || k == KeyEvent.KEYCODE_NUMPAD_SUBTRACT) delta = -2;
        else if (k == KeyEvent.KEYCODE_0 || k == KeyEvent.KEYCODE_NUMPAD_0) delta = TEXT_RESET;
        if (delta == 0) return null;
        return in.down() ? new Route(Kind.TEXT_SIZE, delta) : to(Kind.CONSUME);
    }
}
