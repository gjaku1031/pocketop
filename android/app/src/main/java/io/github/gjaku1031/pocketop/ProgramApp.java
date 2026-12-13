package io.github.gjaku1031.pocketop;

/**
 * 확장의 모니터 앱들의 adapter (#40, {@link MonitorApps}): 앞인 프로그램이 무엇인지는 {@link MonitorPrograms} 가 알고, 여기서는 컴포지터에
 * 그것을 보이게 한다. 프로그램은 데스크탑과 같은 컴포지터에 떠 있어 키·마우스·한글이 가는 길도 데스크탑의 것이다 ({@link DesktopApp}).
 */
final class ProgramApp implements MonitorApps.Adapter {
    private final MonitorPrograms programs;
    private final DesktopApp desktop;

    ProgramApp(MonitorPrograms programs, DesktopApp desktop) {
        this.programs = programs;
        this.desktop = desktop;
    }

    /** 앞을 바꾸기 전에 눌린 키를 뗀다: 뗌이 다른 프로그램으로 가면 앞의 프로그램에는 눌린 채 남는다 */
    @Override public void enter() {
        desktop.releaseInput();
        desktop.front(programs.mark());
    }

    @Override public void leave() {
        programs.rest();
        desktop.releaseInput();
        desktop.front("");
    }

    @Override public boolean switchable() { return !programs.isEmpty(); }

    @Override public boolean step() { return programs.next(); }

    @Override public boolean key(KeyRoute.Kind kind, MonitorApps.Key k) { return desktop.key(kind, k); }

    @Override public boolean strike(io.github.gjaku1031.pocketop.favourite.Shortcut s, io.github.gjaku1031.pocketop.input.KeyboardLayout layout) { return desktop.strike(s, layout); }

    /** 데스크탑의 adapter 가 같은 컴포지터에 눌러 둔 것을 뗀다 */
    @Override public void releaseInput() { }

    @Override public io.github.gjaku1031.pocketop.gui.GuiClient gui() { return desktop.gui(); }
}
