package io.github.gjaku1031.pocketop;

import io.github.gjaku1031.pocketop.extension.ExtensionRun;
import io.github.gjaku1031.pocketop.terminal.TerminalBackend;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 폰 터미널 화면에 겹쳐 연 것들: 맨 위가 보이는 것이고, 그것이 끝나거나 사람이 닫으면 그 아래의 하던 것으로 돌아간다. 화면이 열린 채로도
 * 모니터의 막대에서 확장의 터미널을 열 수 있어서 있다. 화면만 바꾼다: 터미널을 띄우거나 끝내지 않는다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험). 메인 스레드 전용.
 */
final class TerminalStack {
    /** 폰 화면 */
    interface Screen {
        /** 보이던 것을 떠나기 바로 앞: 조합 중 글자를 치던 곳에 넣는다 */
        void leave();
        void open(TerminalBackend b);
        /** 열린 화면에 보이는 것만 바꾼다 */
        void swap(TerminalBackend from, TerminalBackend to);
        void close(TerminalBackend from);
    }

    /** @param run 확장의 프로그램, 로컬 셸이면 null */
    private record Entry(ExtensionRun run, TerminalBackend terminal) { }

    private final Screen screen;
    private final List<Entry> entries = new ArrayList<>();

    TerminalStack(Screen screen) { this.screen = screen; }

    /** 보이는 터미널, 닫혀 있으면 null */
    TerminalBackend shown() { return entries.isEmpty() ? null : entries.get(entries.size() - 1).terminal; }

    /** 닫으면 돌아갈 것이 아래에 있다 */
    boolean covers() { return entries.size() > 1; }

    /** 맨 위에 보인다. 이미 보고 있으면 그대로고, 아래에 있던 것이면 위로 올린다 (같은 것이 두 번 쌓이지 않는다) */
    void show(ExtensionRun run, TerminalBackend terminal) {
        TerminalBackend from = shown();
        if (terminal == from) return;
        if (from != null) screen.leave();
        entries.removeIf(e -> Objects.equals(e.run, run));
        entries.add(new Entry(run, terminal));
        if (from == null) screen.open(terminal);
        else screen.swap(from, terminal);
    }

    /** 사람이 보던 것을 닫았다. 그 프로그램은 그대로 돈다 */
    void back() {
        TerminalBackend from = shown();
        if (from == null) return;
        screen.leave();
        entries.remove(entries.size() - 1);
        if (entries.isEmpty()) screen.close(from);
        else screen.swap(from, shown());
    }

    /** 그 프로그램이 끝났다. 아래에 있던 것이면 돌아갈 곳에서만 빠진다 */
    void ended(ExtensionRun run) {
        if (!entries.isEmpty() && run.equals(entries.get(entries.size() - 1).run)) back();
        else entries.removeIf(e -> run.equals(e.run));
    }

    /** 화면이 통째로 사라졌다 */
    void clear() { entries.clear(); }
}
