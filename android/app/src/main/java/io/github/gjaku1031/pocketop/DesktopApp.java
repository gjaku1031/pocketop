package io.github.gjaku1031.pocketop;

/**
 * 데스크탑 모니터 앱의 adapter ({@link MonitorApps}): 키를 컴포지터로 보내고, 데스크탑을 떠나거나 내릴 때 게스트에 눌린 키를 뗀다.
 * 모니터 안내에 쓸 데스크탑 상태(설치·떴는지)도 여기서 읽는다. Activity 마다 하나 (그 Activity 의 컴포지터 연결을 쓴다)
 */
final class DesktopApp implements MonitorApps.Adapter {
    /** 컴포지터(:wayland)와 게스트 쪽. 운영은 {@code GuiClient}·{@code GuestState} */
    interface Compositor {
        /** 물리 키의 스캔코드(= Linux evdev) 누름·뗌 */
        void key(int scan, boolean down);
        /** 컴포지터 프로세스째 내린다 */
        void quit();
        /** 컴포지터 프로세스째 새로 띄운다 (#114) */
        void restart();
        /** 마우스가 갈 곳 (시험에서는 null) */
        io.github.gjaku1031.pocketop.gui.GuiClient client();
        /** 모니터 안내를 정할 데스크탑 상태: 우분투·데스크탑 설치, 데스크탑이 떴는지·포기했는지·띄운 지 얼마, Chrome 여는 중 */
        void readNotice(MonitorNotice.State st);
    }

    private final Compositor compositor;
    /** 데스크탑으로 내보내는 한글 조합 (폰 터미널 것과 따로) */
    private final io.github.gjaku1031.pocketop.input.HangulInput.Composition text;
    /**
     * 데스크탑에 누름을 보낸 키의 스캔코드 (#355). 뗌은 여기 있는 키만 보내고, 데스크탑을 떠날 때(문라이트로) 남은 것을 뗀다:
     * 떠난 뒤의 뗌은 데스크탑에 가지 않아 게스트에 그 키가 눌린 채 남는다. 들어온 뒤 뗌만 온 키(문라이트를 끊은 단축키)는 보내지 않는다
     */
    private final java.util.Set<Integer> keysDown = new java.util.HashSet<>();

    DesktopApp(Compositor compositor, io.github.gjaku1031.pocketop.input.HangulInput.Composition text) {
        this.compositor = compositor;
        this.text = text;
    }

    @Override public void enter() { }

    @Override public void leave() { releaseKeys(); }

    /**
     * 데스크탑: 물리 키보드의 스캔코드를 그대로 컴포지터로 (반복은 게스트가 한다).
     * Ctrl+Space 한/영과 한글 조합은 폰 터미널과 같은 규칙: 글자는 게스트 deck-ime 로 (ADR-0008)
     */
    @Override public boolean key(KeyRoute.Kind kind, MonitorApps.Key k) {
        if (kind != KeyRoute.Kind.GUI) return false;
        if (text.key(k.hangul())) return true;
        int sc = k.scan();
        if (sc > 0 && k.repeat() == 0) {
            if (k.down()) { keysDown.add(sc); compositor.key(sc, true); }
            else if (k.up() && keysDown.remove(sc)) compositor.key(sc, false);
        }
        return true;
    }

    @Override public io.github.gjaku1031.pocketop.gui.GuiClient gui() { return compositor.client(); }

    /** 조합 중 글자를 확정하고 데스크탑에 누른 채 남은 키를 뗀다 */
    void releaseKeys() {
        text.flush();
        for (int sc : keysDown) compositor.key(sc, false);
        keysDown.clear();
    }

    /** Deck 이 데스크탑을 내리기 전: 조합 중 글자는 버리고 눌린 키를 뗀다 */
    void down() {
        text.discard();
        releaseKeys();
    }

    /** 컴포지터를 내린다 */
    void quit() { compositor.quit(); }

    /** 뜨지 않는 데스크탑을 컴포지터째 다시 띄운다 */
    void restart() { compositor.restart(); }

    /** 모니터 안내용 데스크탑 상태 */
    void readNotice(MonitorNotice.State st) { compositor.readNotice(st); }
}
