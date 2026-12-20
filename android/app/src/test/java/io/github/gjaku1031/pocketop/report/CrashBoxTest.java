package io.github.gjaku1031.pocketop.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/** 죽은 자리를 폰에 남기는 기록 (#23): 가장 새것이 남고, 옛 크래시 자동 보고의 파일은 지운다 (결정 115) */
class CrashBoxTest {
    @TempDir File dir;

    private static Crash crash(long at) { return new Crash(Crash.Kind.JAVA, at, ":wayland", "main", new Crash.App("0.6.0", 1), "java.lang.IllegalStateException\n\tat a.B.c(B.java:1)\n"); }

    @Test void 상한을_넘으면_오래된_것부터_지우고_가장_새것이_남는다() throws Exception {
        CrashBox box = new CrashBox(dir);
        for (int n = 1; n <= CrashBox.RAW + 2; n++) box.keep(crash(1000L * n), 42);
        List<Crash> kept = box.read();
        assertEquals(CrashBox.RAW, kept.size());
        assertEquals(3000L, kept.get(0).at(), "앞의 둘이 지워졌다");
        assertEquals(1000L * (CrashBox.RAW + 2), kept.get(kept.size() - 1).at(), "마지막에 죽은 것이 남는다");
    }

    @Test void 쓰다가_끊긴_기록은_건너뛴다() throws Exception {
        CrashBox box = new CrashBox(dir);
        box.keep(crash(1000), 1);
        Files.write(new File(dir, "raw/2000-2").toPath(), "{\"kind\":".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(dir, "raw/3000-3.tmp").toPath(), "x".getBytes(StandardCharsets.UTF_8));
        assertEquals(List.of(1000L), box.read().stream().map(Crash::at).toList());
    }

    @Test void 옛_판이_이름_끝에_붙인_횟수가_있어도_읽는다() throws Exception {
        CrashBox box = new CrashBox(dir);
        Files.createDirectories(new File(dir, "raw").toPath());
        Files.write(new File(dir, "raw/1000-7.2").toPath(), crash(1000).save().getBytes(StandardCharsets.UTF_8));
        assertEquals(List.of(1000L), box.read().stream().map(Crash::at).toList());
    }

    @Test void 옛_크래시_자동_보고의_파일은_지우고_남은_기록은_둔다() throws Exception {
        CrashBox box = new CrashBox(dir);
        box.keep(crash(1000), 1);
        Files.createDirectories(new File(dir, "out").toPath());
        Files.write(new File(dir, "out/1000-abcd").toPath(), "{}".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(dir, "out/2000-ef.tmp").toPath(), "{}".getBytes(StandardCharsets.UTF_8));
        for (String f : new String[]{"state.json", "asked", "server"}) Files.write(new File(dir, f).toPath(), "x".getBytes(StandardCharsets.UTF_8));

        assertTrue(box.sweepRetired());
        for (String f : new String[]{"out", "state.json", "asked", "server"}) assertFalse(new File(dir, f).exists(), f);
        assertEquals(1, box.read().size());
        assertFalse(box.sweepRetired(), "다시 부르면 지울 것이 없다");
    }
}
