package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
        process(10, "HOME=/home/ubuntu", "POCKETOP_FAVOURITE=fav:1");
        process(11, "POCKETOP_FAVOURITE=fav:1", "X=1");   // 낳은 것
        process(12, "POCKETOP_FAVOURITE=fav:2");
        process(13, "HOME=/home/ubuntu", "NOT_POCKETOP_FAVOURITE=fav:1");
        Files.createDirectories(proc.resolve("14"));   // 그새 끝남
        process(15);
        assertEquals(new TreeSet<>(List.of(10, 11)), new TreeSet<>(MarkedProcesses.find(proc, "POCKETOP_FAVOURITE", "fav:1"::equals)));
        assertEquals(new TreeSet<>(List.of(10, 11, 12)), new TreeSet<>(MarkedProcesses.find(proc, "POCKETOP_FAVOURITE", m -> true)));
    }
}
