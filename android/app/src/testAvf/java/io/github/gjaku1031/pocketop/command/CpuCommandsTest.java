package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.cpulimit.CpuChoice;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** {@code pocketop cpu …}: 이 폰에 없으면 그렇게 말하고, 모르는 값은 받지 않는다 */
class CpuCommandsTest {
    private final List<Boolean> chose = new ArrayList<>();
    private final TestCatalog t = new TestCatalog();

    private void plug() {
        t.developer = true;
        CpuChoice.use(new CpuChoice() {
            @Override public Look look() { throw new AssertionError(); }
            @Override public void choose(boolean cool) { chose.add(cool); }
            @Override public String status() { return "status"; }
            @Override public void remind() { throw new AssertionError(); }
            @Override public boolean giveBack(Runnable done) { throw new AssertionError(); }
            @Override public void addObserver(Runnable r) { throw new AssertionError(); }
            @Override public void removeObserver(Runnable r) { throw new AssertionError(); }
        });
    }

    @AfterEach void unplug() { CpuChoice.use(null); }

    private Reply run(String... argv) { return t.run(Entrance.GUEST, argv).reply(); }

    @Test void 고르고_상태를_본다() {
        plug();
        assertEquals("Power saving mode will be on while the desktop is in use", run("cpu", "set", "cool").text);
        assertEquals("CPU performance set to normal", run("cpu", "set", "normal").text);
        assertEquals(List.of(true, false), chose);
        assertEquals("status", run("cpu", "status").text);
    }

    @Test void 모르는_값은_받지_않는다() {
        plug();
        assertTrue(run("cpu", "set", "light").error);
        assertEquals(List.of(), chose);
    }

    @Test void 이_폰에_없으면_그렇게_말한다() {
        t.developer = true;
        assertEquals("CPU performance can’t be changed on this phone", run("cpu", "status").text);
        assertTrue(run("cpu", "set", "cool").error);
    }
}
