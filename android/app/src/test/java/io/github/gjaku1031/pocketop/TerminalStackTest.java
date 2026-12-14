package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.extension.ExtensionRun;
import io.github.gjaku1031.pocketop.terminal.TerminalBackend;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 폰 터미널 화면에 겹쳐 연 것들: 막대의 칩을 폰 터미널이 열린 채로 누른다 */
class TerminalStackTest {
    private static final ExtensionRun LIST = run("a.b", "link"), OTHER = run("c.d", "top");

    private final List<String> log = new ArrayList<>();
    private final FakeTerminal shell = new FakeTerminal();
    private final CommandTerminals programs = new CommandTerminals(() -> 60_000);
    /** 화면에 붙어 있는 터미널 */
    private TerminalBackend attached;
    /** 떠날 때 조합 중 글자를 받은 터미널 */
    private TerminalBackend left;
    private final TerminalStack stack = new TerminalStack(new TerminalStack.Screen() {
        @Override public void leave() { left = shown(); }
        @Override public void open(TerminalBackend b) { assertNull(attached); attached = b; log.add("열기"); }
        @Override public void swap(TerminalBackend from, TerminalBackend to) { assertSame(attached, from); attached = to; log.add("바꾸기"); }
        @Override public void close(TerminalBackend from) { assertSame(attached, from); attached = null; log.add("닫기"); }
    });

    TerminalStackTest() { programs.listen((run, failed) -> stack.ended(run), text -> { }); }

    private static ExtensionRun run(String ext, String id) { return new ExtensionRun(ext, ExtensionRun.Kind.WIDGET, id, ExtensionRun.How.TERMINAL); }

    private TerminalBackend shown() { return stack.shown(); }

    private void openShell() { stack.show(null, shell); }

    /** 칩을 누른 것과 같다: 돌고 있으면 그것, 아니면 새로 띄워 보인다 */
    private FakeTerminal press(ExtensionRun run) {
        FakeTerminal t = (FakeTerminal) programs.open(run, FakeTerminal::new);
        stack.show(run, t);
        return t;
    }

    private void assertShellUntouched() {
        assertEquals(0, shell.finishes, "셸을 끝내지 않는다");
        assertEquals(0, shell.restarts, "셸을 새로 띄우지 않는다");
    }

    @Test void 셸이_열려_있어도_칩을_누르면_보이고_하던_셸은_끊기지_않는다() {
        openShell();
        FakeTerminal list = press(LIST);
        assertSame(list, attached);
        assertTrue(stack.covers());
        assertSame(shell, left, "조합 중 글자는 치던 셸에 들어간다");
        assertShellUntouched();
    }

    @Test void 확장의_프로그램이_끝나면_하던_셸로_돌아간다() {
        openShell();
        press(LIST).shellExits();
        assertSame(shell, attached);
        assertFalse(stack.covers());
        assertEquals(List.of("열기", "바꾸기", "바꾸기"), log);
        assertShellUntouched();
    }

    @Test void 사람이_확장의_화면을_닫으면_하던_셸로_돌아가고_프로그램은_남는다() {
        openShell();
        FakeTerminal list = press(LIST);
        stack.back();
        assertSame(shell, attached);
        assertEquals(0, list.finishes);
        assertEquals(Set.of(LIST), programs.running());
        assertSame(list, press(LIST), "다시 누르면 하던 것을 잇는다");
        assertSame(list, attached);
        assertShellUntouched();
    }

    @Test void 칩을_잇달아_눌러도_쌓이지_않는다() {
        openShell();
        FakeTerminal list = press(LIST);
        for (int i = 0; i < 5; i++) assertSame(list, press(LIST));
        assertEquals(List.of("열기", "바꾸기"), log);
        stack.back();
        assertSame(shell, attached, "한 번 닫으면 셸이다");
        stack.back();
        assertNull(attached);
    }

    @Test void 확장의_터미널이_열려_있을_때_다른_확장이_열면_그_위에_보이고_차례로_돌아온다() {
        openShell();
        FakeTerminal list = press(LIST), other = press(OTHER);
        assertNotSame(list, other);
        assertSame(other, attached);
        assertEquals(0, list.finishes, "먼저 열린 확장의 것도 끊지 않는다");
        stack.back();
        assertSame(list, attached);
        stack.back();
        assertSame(shell, attached);
    }

    @Test void 두_확장을_번갈아_눌러도_하나씩만_남는다() {
        openShell();
        for (int i = 0; i < 4; i++) { press(LIST); press(OTHER); }
        stack.back();
        stack.back();
        assertSame(shell, attached);
        assertFalse(stack.covers());
    }

    @Test void 아래에서_끝난_것은_보던_화면을_바꾸지_않고_돌아갈_곳에서_빠진다() {
        openShell();
        FakeTerminal list = press(LIST), other = press(OTHER);
        list.shellExits();
        assertSame(other, attached);
        stack.back();
        assertSame(shell, attached);
    }

    @Test void 홈에서_연_것은_끝나거나_닫으면_화면이_닫힌다() {
        press(LIST).shellExits();
        assertNull(attached);
        FakeTerminal list = press(LIST);
        stack.back();
        assertNull(attached);
        list.shellExits();   // 홈으로 나간 뒤에 끝난 것
        assertNull(attached);
        assertEquals(List.of("열기", "닫기", "열기", "닫기"), log);
    }
}
