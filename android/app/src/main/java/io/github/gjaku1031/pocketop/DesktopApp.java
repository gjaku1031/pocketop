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
        /** 컴포지터가 보일 것 (#40): 확장의 프로그램의 실행 표시, 데스크탑이면 빈 글 */
        void front(String run);
        /** 데스크탑을 바라나 (#40). false 면 컴포지터는 두고 데스크탑만 내린다 */
        void desktopWanted(boolean on);
        /** 마우스가 갈 곳 (시험에서는 null) */
        io.github.gjaku1031.pocketop.gui.GuiClient client();
        /** 모니터 안내를 정할 데스크탑 상태: 우분투·데스크탑 설치, 데스크탑이 떴는지·포기했는지·띄운 지 얼마, 브라우저 여는 중 */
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

    @Override public void leave() { releaseInput(); }

    @Override public boolean switchable() { return true; }

    /**
     * 데스크탑: 물리 키보드의 스캔코드를 그대로 컴포지터로 (반복은 게스트가 한다).
     * Ctrl+Space 한/영과 한글 조합은 폰 터미널과 같은 규칙: 글자는 게스트 pocketop-ime 로 (ADR-0008).
     * <p>
     * 누름을 게스트로 보낸 키는 뗄 때까지 게스트 것이다 (#98): 그 반복과 뗌은 조합기가 먹지 못한다.
     * 조합기는 키를 그때의 상태로만 보아서, 누른 사이에 상태가 바뀌면 누름은 흘리고 뗌은 먹는다 (조합이 시작된 뒤의 백스페이스 뗌,
     * 수식키를 먼저 뗀 조합의 글자 뗌, 한/영이 바뀌거나 입력란이 생긴 뒤의 뗌, Ctrl 을 쥔 뒤의 스페이스 뗌).
     * 뗌이 안 가면 게스트는 그 키를 눌린 것으로 알아 게스트 앱이 혼자 되풀이하고, 컴포지터는 그 키의 다음 누름을 버린다
     */
    @Override public boolean key(KeyRoute.Kind kind, MonitorApps.Key k) {
        if (kind != KeyRoute.Kind.GUI) return false;
        int sc = k.scan();
        boolean first = k.down() && k.repeat() == 0;
        if (sc > 0 && keysDown.contains(sc)) {
            if (first) {
                // 뗌을 받지 못한 키를 다시 눌렀다: 게스트에서 먼저 뗀다 (눌린 채면 컴포지터가 이 누름을 버린다).
                // 어느 키인지는 적지 않는다 (친 글자). 이 줄이 보이면 뗌이 앱에 오지 않는 길이 아직 있다
                android.util.Log.w(PocketopActivity.TAG, "데스크탑: 뗌을 받지 못한 키를 다시 눌러 게스트에서 먼저 뗌");
                keysDown.remove(sc);
                compositor.key(sc, false);
            } else {
                if (k.up()) {
                    text.key(k.hangul());   // 조합기도 뗌을 안다 (영문으로 흘린 글자의 끝). 먹었다고 답해도 게스트에는 보낸다
                    keysDown.remove(sc);
                    compositor.key(sc, false);
                }
                return true;
            }
        }
        if (text.key(k.hangul())) return true;
        if (sc > 0 && first) { keysDown.add(sc); compositor.key(sc, true); }
        return true;
    }

    /** 쥐고 있던 키를 먼저 뗀다: 남은 수식키가 섞이면 다른 단축키가 된다 */
    @Override public boolean strike(io.github.gjaku1031.pocketop.favourite.Shortcut s, io.github.gjaku1031.pocketop.input.KeyboardLayout layout) {
        releaseInput();
        java.util.List<Integer> scans = s.scans(layout);
        for (int sc : scans) compositor.key(sc, true);
        for (int i = scans.size() - 1; i >= 0; i--) compositor.key(scans.get(i), false);
        return true;
    }

    @Override public io.github.gjaku1031.pocketop.gui.GuiClient gui() { return compositor.client(); }

    /** 조합 중 글자를 확정하고 데스크탑에 누른 채 남은 키를 뗀다 */
    @Override public void releaseInput() {
        text.flush();
        for (int sc : keysDown) compositor.key(sc, false);
        keysDown.clear();
    }

    private static final int LEFT_CTRL = 29, RIGHT_CTRL = 97;
    /** Alt 둘과 ⌘ 둘의 스캔코드 */
    private static final java.util.Set<Integer> LONELY = java.util.Set.of(56, 100, 125, 126);

    /** Ctrl 이 눌려 있으면 이미 혼자가 아니다 */
    @Override public void coverModifiers() {
        if (java.util.Collections.disjoint(keysDown, LONELY) || keysDown.contains(LEFT_CTRL) || keysDown.contains(RIGHT_CTRL)) return;
        compositor.key(LEFT_CTRL, true);
        compositor.key(LEFT_CTRL, false);
    }

    /** Pocketop 이 데스크탑을 내리기 전: 조합 중 글자는 버리고 눌린 키를 뗀다 */
    void down() {
        text.discard();
        releaseInput();
    }

    /** 컴포지터를 내린다 */
    void quit() { compositor.quit(); }

    void front(String run) { compositor.front(run); }

    void wanted(boolean on) { compositor.desktopWanted(on); }

    /** 뜨지 않는 데스크탑을 컴포지터째 다시 띄운다 */
    void restart() { compositor.restart(); }

    /** 모니터 안내용 데스크탑 상태 */
    void readNotice(MonitorNotice.State st) { compositor.readNotice(st); }
}
