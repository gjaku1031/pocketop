package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * pulseaudio 를 띄우기 전 bash 조각 (#420 실기 12-06): 지난 pulse 가 남긴 mic.fifo 가 있으면 module-pipe-source 가 실패해
 * 'Pocketop 마이크' 소스가 없었다. 게스트 경로(/run/pocketop, /tmp/pulse-*)를 임시 폴더로 바꿔 진짜 bash 로 돌린다.
 */
class PulseStartTest {
    private static void run(Path dir) throws Exception {
        String script = (GuiService.STALE_PULSE_PID + " " + GuiService.STALE_MIC_FIFO)
                .replace("/run/pocketop", dir + "/run").replace("/tmp/pulse-", dir + "/tmp/pulse-");
        ProcessBuilder pb = new ProcessBuilder("/bin/bash", "-c", script).inheritIO();
        pb.environment().put("HOME", dir.toString());   // 이 기계의 진짜 pulse pid 파일을 보지 않게
        pb.start().waitFor();
    }

    private static Path fifo(Path dir) throws Exception {
        Files.createDirectories(dir.resolve("run"));
        Path f = dir.resolve("run/mic.fifo");
        new ProcessBuilder("mkfifo", f.toString()).start().waitFor();
        assertTrue(Files.exists(f));
        return f;
    }

    @Test void 지난_pulse_가_남긴_마이크_fifo_는_지운다() throws Exception {
        Path dir = Files.createTempDirectory("pulse");
        Path f = fifo(dir);
        run(dir);
        assertFalse(Files.exists(f), "남은 fifo 가 있으면 module-pipe-source 의 mkfifo 가 EEXIST 로 실패한다");
    }

    @Test void 살아_있는_pulse_의_fifo_는_둔다() throws Exception {
        Path dir = Files.createTempDirectory("pulse");
        Path f = fifo(dir);
        Files.createDirectories(dir.resolve("tmp/pulse-x"));
        // 살아 있는 pulse = STALE_PULSE_PID 를 거친 뒤에도 pid 파일이 남은 경우. 그 뒤에 도는 STALE_MIC_FIFO 만 돌려 흉내 낸다
        Files.write(dir.resolve("tmp/pulse-x/pid"), "1\n".getBytes());
        String script = GuiService.STALE_MIC_FIFO.replace("/run/pocketop", dir + "/run").replace("/tmp/pulse-", dir + "/tmp/pulse-");
        ProcessBuilder pb = new ProcessBuilder("/bin/bash", "-c", script).inheritIO();
        pb.environment().put("HOME", dir.toString());
        pb.start().waitFor();
        assertTrue(Files.exists(f), "pid 파일이 남아 있으면 그 pulse 가 쓰는 fifo 다");
    }

    @Test void fifo_가_아니면_건드리지_않는다() throws Exception {
        Path dir = Files.createTempDirectory("pulse");
        Files.createDirectories(dir.resolve("run"));
        Path f = Files.write(dir.resolve("run/mic.fifo"), "x".getBytes());
        run(dir);
        assertTrue(Files.exists(f));
    }
}
