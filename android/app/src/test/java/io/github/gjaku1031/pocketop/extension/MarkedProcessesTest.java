package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.TreeSet;

class MarkedProcessesTest {
    @TempDir Path proc;

    private void process(int pid, String... env) throws Exception {
        Files.write(Files.createDirectories(proc.resolve("" + pid)).resolve("environ"), (String.join("\0", env) + "\0").getBytes());
    }

    @Test void 표시가_있는_것만() throws Exception {
        process(10, "HOME=/home/ubuntu", "POCKETOP_RUN=service:a.b/run");
        process(11, "POCKETOP_RUN=service:a.b/run", "X=1");   // 낳은 것
        process(12, "POCKETOP_RUN=service:a.b/run2");
        process(13, "HOME=/home/ubuntu", "NOT_POCKETOP_RUN=service:a.b/run");
        Files.createDirectories(proc.resolve("14"));   // 그새 끝남
        process(15);
        assertEquals(new TreeSet<>(List.of(10, 11)), new TreeSet<>(MarkedProcesses.find(proc, "service:a.b/run"::equals)));
        assertEquals(new TreeSet<>(List.of(10, 11, 12)), new TreeSet<>(MarkedProcesses.find(proc, m -> true)));
    }

    /** 엔진이 넣는 꼴과 앱이 찾는 꼴이 같다 */
    @Test void 표시는_엔진이_넣는_것과_같다() throws Exception {
        String engine = Files.readString(Path.of("../../guest/rootfs/usr/local/lib/pocketop/ext_engine.py"));
        assertTrue(engine.contains(MarkedProcesses.VARIABLE + "=\"%s:%s/%s\" % (\"%s-%s\" % (kind, how) if how else kind, ext_id, name)"));
        assertEquals("tile-monitor:a.b/term", new ExtensionRun("a.b", ExtensionRun.Kind.TILE, "term", ExtensionRun.How.MONITOR).mark());
        assertEquals("a.b", ExtensionRun.ext("tile-monitor:a.b/term"));
        assertEquals("a.b", ExtensionRun.ext("service:a.b/run"));
        for (ExtensionRun.Kind k : ExtensionRun.Kind.values()) assertEquals(k != ExtensionRun.Kind.SETTING, ExtensionRun.opened(new ExtensionRun("a.b", k, "x", ExtensionRun.How.GUEST).mark()), k.name());
        assertFalse(ExtensionRun.opened("service:a.b/run"));
        assertEquals("service:a.b/run", new Services.Key("a.b", Records.Program.Kind.SERVICE, "run").mark());
        for (Records.Program.Kind k : Records.Program.Kind.values()) assertTrue(engine.contains("\"" + k.word + "\":"), k.word);
    }
}
