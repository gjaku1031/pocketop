package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.guest.CursorBlur;
import io.github.gjaku1031.pocketop.guest.CursorBlur.Cost;
import io.github.gjaku1031.pocketop.guest.CursorBlur.Now;
import io.github.gjaku1031.pocketop.guest.CursorBlur.Side;
import io.github.gjaku1031.pocketop.guest.CursorBlur.State;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** {@code pocketop cursor-blur …}: 우분투의 답을 사람이 읽을 글로 */
class BlurCommandsTest {
    private final Fakes.FakePhone phone = new Fakes.FakePhone();
    private final List<Integer> measured = new ArrayList<>();
    private Now now = new Now(State.ON, "");
    private Cost cost;

    private Reply run(String... argv) {
        Commands cs = new Commands();
        BlurCommands.add(cs, new BlurCommands.Port() {
            @Override public Now now() { return now; }
            @Override public Cost measure(int seconds) { measured.add(seconds); return cost; }
        });
        return new Exchange(cs, phone, Entrance.GUEST).run(List.of(argv), t -> { }).reply();
    }

    @Test void 우분투의_화면_프로그램이_갱신되어_쉬면_그렇게_말한다() {
        now = new Now(State.OUTDATED, "4:6.6.8-0ubuntu0.1");
        assertEquals("Paused because Ubuntu’s display software was updated. It comes back when you update Pocketop\nUbuntu’s KWin version: 4:6.6.8-0ubuntu0.1", run("cursor-blur", "status").text);
    }

    @Test void 상태마다_글이_있다() {
        for (State s : State.values()) {
            now = new Now(s, "");
            Reply r = run("cursor-blur", "status");
            assertEquals(Exit.OK, r.exit);
            assertTrue(!r.text.isEmpty(), s.name());
        }
    }

    @Test void 잰_값을_견주어_보인다() {
        cost = new Cost(true, new Side(182, 240, 312, 1826, 3005, 181, 3), new Side(217, 163, 251, 44, 99, 216, 2));
        assertEquals("CPU per frame: 0.24 ms with blur, 0.16 ms without (slowest 5%: 0.31 ms, 0.25 ms)\nGPU per frame: 1.83 ms with blur, 0.04 ms without (slowest 5%: 3.01 ms, 0.10 ms)\n"
                + "Late frames: 3 of 181 with blur, 2 of 216 without", run("cursor-blur", "measure", "10").text);
        cost = new Cost(false, cost.on(), cost.off());
        assertTrue(run("cursor-blur", "measure").text.contains("GPU per frame: not available"));
        run("cursor-blur", "measure", "1");
        assertEquals(List.of(10, 20, 4), measured);
    }

    @Test void 재지_못하면_까닭을_말하고_실패한다() {
        now = new Now(State.CLOSED, "");
        Reply r = run("cursor-blur", "measure");
        assertEquals("Cursor motion blur: the desktop isn’t open", r.text);
        assertEquals(Exit.FAILED, r.exit);
        cost = new Cost(true, new Side(0, 0, 0, 0, 0, 0, 0), new Side(3, 1, 1, 1, 1, 1, 0));
        assertEquals(Exit.FAILED, run("cursor-blur", "measure").exit, "마우스를 움직이지 않았다");
    }
}
