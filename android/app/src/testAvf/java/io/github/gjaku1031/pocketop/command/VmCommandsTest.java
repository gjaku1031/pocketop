package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.gui.GpuDriver;
import io.github.gjaku1031.pocketop.vm.VmPort;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** {@code pocketop vm …}: 인자가 그대로 가는지, 등급, 꽂힌 것이 없을 때의 답 */
class VmCommandsTest {
    private final List<String> did = new ArrayList<>();
    @TempDir File dir;
    private final TestCatalog t = new TestCatalog();

    @BeforeEach void plug() {
        t.developer = true;
        VmCommands.use(new VmPort() {
            @Override public String status() { return "off"; }
            @Override public String start(int memMb, Consumer<String> progress) { did.add("start " + memMb); return "on"; }
            @Override public String stop(boolean force, Consumer<String> progress) { did.add("stop " + force); return "off"; }
            @Override public String swap(String choice) { did.add("swap " + choice); return "auto"; }
            @Override public String powerOff() { throw new AssertionError(); }
            @Override public java.io.Closeable hold() { throw new AssertionError(); }
            @Override public void install(io.github.gjaku1031.pocketop.vm.VmDisks.Fresh fresh, io.github.gjaku1031.pocketop.vm.VmInstall.Watch w) { throw new AssertionError(); }
            @Override public List<String> log(boolean previous, int lines) { did.add("log " + previous + " " + lines); return List.of(); }
        }, new GpuDriver(dir));
    }

    @AfterEach void unplug() { VmCommands.use(null, null); }

    private Reply run(String... argv) { return t.run(Entrance.GUEST, argv).reply(); }

    @Test void 인자가_그대로_간다() {
        run("vm", "start");
        run("vm", "start", "3072");
        run("vm", "start", "memory=4096");
        run("vm", "stop");
        run("vm", "stop", "--force");
        run("vm", "swap");
        run("vm", "swap", "off");
        assertTrue(run("vm", "swap", "maybe").error);
        run("vm", "log", "5", "--previous");
        assertEquals(List.of("start 0", "start 3072", "start 4096", "stop false", "stop true", "swap null", "swap off", "log true 5"), did);
        assertEquals("No console output", run("vm", "log").text);
    }

    @Test void GPU_드라이버를_고른다() {
        assertTrue(run("vm", "gpu").text.startsWith("radv:"));
        assertEquals("Set to system. Takes effect the next time the desktop connects", run("vm", "gpu", "system").text);
        assertTrue(run("vm", "gpu").text.startsWith("system:"));
        assertTrue(run("vm", "gpu", "other").error);
    }

    @Test void 개발자_옵션이_없으면_상태만_본다() {
        t.developer = false;
        assertEquals("off", run("vm", "status").text);
        for (String c : new String[] {"start", "stop", "swap", "gpu", "log"}) assertTrue(run("vm", c).error, c);
        assertEquals(List.of(), did);
    }

    @Test void 꽂힌_것이_없으면_없다고_답한다() {
        VmCommands.use(null, null);
        assertEquals("No virtual machine here", run("vm", "status").text);
    }
}
