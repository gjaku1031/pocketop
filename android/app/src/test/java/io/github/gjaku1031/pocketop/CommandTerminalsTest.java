package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import io.github.gjaku1031.pocketop.extension.ExtensionRun;
import io.github.gjaku1031.pocketop.terminal.TerminalBackend;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 폰 터미널에서 도는 확장의 프로그램 (#40) */
class CommandTerminalsTest {
    private static final class Terminal extends FakeTerminal {
        TerminalBackend.Listener listener;
        @Override public void setListener(TerminalBackend.Listener l) { listener = l; }
    }

    private long now;
    private final CommandTerminals terminals = new CommandTerminals(() -> now);
    private final List<String> told = new ArrayList<>();

    CommandTerminalsTest() { terminals.listen((run, failed) -> told.add(name(run) + (failed ? " 실패" : "")), told::add); }

    private static ExtensionRun run(String name) {
        int slash = name.indexOf('/');
        return new ExtensionRun(name.substring(0, slash), ExtensionRun.Kind.TILE, name.substring(slash + 1), ExtensionRun.How.TERMINAL);
    }

    private static String name(ExtensionRun run) { return run.ext() + "/" + run.id(); }

    private Set<String> running() { return terminals.running().stream().map(CommandTerminalsTest::name).collect(java.util.stream.Collectors.toSet()); }

    private Terminal open(String name) { return (Terminal) terminals.open(run(name), Terminal::new); }

    @Test void 같은_타일은_살아_있는_것을_잇고_다른_타일은_따로다() {
        Terminal a = open("a.b/ssh");
        assertSame(a, open("a.b/ssh"));
        assertNotSame(a, open("a.b/top"));
        assertEquals(Set.of("a.b/ssh", "a.b/top"), running());
    }

    @Test void 끝나면_빠지고_다시_누르면_새로_뜬다() {
        Terminal a = open("a.b/top");
        now = 60_000;
        a.listener.onSessionEnded(1);   // 오래 쓰다 끝낸 것은 실패가 아니다
        assertEquals(List.of("a.b/top"), told);
        assertEquals(Set.of(), running());
        assertNotSame(a, open("a.b/top"));
        a.listener.onSessionEnded(1);   // 앞의 것의 늦은 소식
        assertEquals(Set.of("a.b/top"), running());
    }

    @Test void 뜨자마자_0이_아닌_코드로_끝나면_실패다() {
        open("a.b/top").listener.onSessionEnded(127);
        open("a.b/one").listener.onSessionEnded(0);
        assertEquals(List.of("a.b/top 실패", "a.b/one"), told);
    }

    @Test void 하나나_모두를_내린다() {
        Terminal a = open("a.b/top");
        open("a.b/ssh");
        open("a.bc/top");
        terminals.stop(run("a.b/top"));
        terminals.stop(run("a.b/top"));
        assertEquals(Set.of("a.b/ssh", "a.bc/top"), running());
        a.listener.onSessionEnded(-1);
        assertEquals(List.of("a.b/top"), told, "내린 것의 끝은 한 번만 알린다");
        terminals.stopAll();
        assertEquals(Set.of(), running());
        assertEquals(3, told.size());
    }
}
