package io.github.gjaku1031.pocketop.capability;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.capability.Readings.Found;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** 폰에 보내는 셸 한 줄을 진짜 sh 로 돌린다: 안드로이드의 service·sfdo 자리에 가짜를 둔다 */
class ShellAnswerCommandTest {
    @TempDir Path bin;

    private void fake(String name, String says) throws Exception {
        File f = bin.resolve(name).toFile();
        Files.write(f.toPath(), ("#!/bin/sh\necho \"" + says + "\"\n").getBytes(StandardCharsets.UTF_8));
        assertEquals(true, f.setExecutable(true));
    }

    private ShellAnswer run() throws Exception {
        ProcessBuilder pb = new ProcessBuilder("/bin/sh", "-c", ShellAnswer.COMMAND).redirectErrorStream(true);
        pb.environment().put("PATH", bin.toString());
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        p.waitFor();
        return ShellAnswer.parse(out);
    }

    @Test void 둘_다_있다() throws Exception {
        fake("sfdo", "");
        fake("service", "Service $2: found");
        assertEquals(new ShellAnswer(Found.YES, Found.YES), run());
    }

    @Test void 둘_다_없다() throws Exception {
        fake("service", "Service $2: not found");
        assertEquals(new ShellAnswer(Found.NO, Found.NO), run());
    }

    @Test void service_의_말을_모르면_HAL_은_모름() throws Exception {
        fake("service", "cmd: Failure");
        assertEquals(new ShellAnswer(Found.NO, Found.UNKNOWN), run());
    }
}
