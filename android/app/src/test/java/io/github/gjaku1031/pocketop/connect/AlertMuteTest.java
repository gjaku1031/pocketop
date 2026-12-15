package io.github.gjaku1031.pocketop.connect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.connect.MachineAlerts.Result;
import io.github.gjaku1031.pocketop.failure.ShownFailure;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Collections;
import java.util.List;

/** 머신의 폰 알림 끄기 목록 고치기: 앱이 만든 명령 줄을 진짜 sh 와 pocketop-machine-probe 로 돌린다 (HOME 은 임시 폴더) */
class AlertMuteTest {
    @TempDir Path home;

    Path file() { return home.resolve(".config/pocketop/alert-mute"); }

    String text() throws IOException { return new String(Files.readAllBytes(file()), StandardCharsets.UTF_8); }

    void write(String s) throws IOException {
        Files.createDirectories(file().getParent());
        Files.write(file(), s.getBytes(StandardCharsets.UTF_8));
    }

    /** MachineLink 처럼 probe 파일과 명령 한 줄을 sh 의 표준 입력으로 넣는다 */
    MachineAlerts run(String command) throws Exception {
        File out = home.resolve("out").toFile(), in = home.resolve("in").toFile();
        String probe = new String(Files.readAllBytes(new File("../../guest/assets/linux/pocketop-machine-probe").toPath()), StandardCharsets.UTF_8);
        Files.write(in.toPath(), (probe + "\n" + command + "\n").getBytes(StandardCharsets.UTF_8));
        ProcessBuilder pb = new ProcessBuilder("sh", "-s").directory(home.toFile()).redirectInput(in).redirectErrorStream(true).redirectOutput(out);
        pb.environment().put("HOME", home.toString());
        pb.environment().put("PATH", "/usr/bin:/bin");
        assertEquals(0, pb.start().waitFor());
        String s = new String(Files.readAllBytes(out.toPath()), StandardCharsets.UTF_8);
        assertTrue(s.endsWith("@end\n"), s);
        return MachineAlerts.parse(s.substring(0, s.length() - 5));
    }

    MachineAlerts edit(boolean mute, String name) throws Exception { return run(AlertMute.command(mute, name)); }

    @Test
    void 파일이_없어도_끄고_같은_이름은_한_줄() throws Exception {
        MachineAlerts a = edit(true, "helper-*");
        assertEquals(Result.ADDED, a.result);
        assertEquals(List.of("helper-*"), a.names(), "고친 뒤의 목록");
        assertNull(a.agents, "herdr 가 없는 머신");
        assertEquals(Result.SAME, edit(true, " helper-* ").result);
        assertEquals("helper-*\n", text());
    }

    @Test
    void 다른_줄과_주석은_그대로() throws Exception {
        write("# 메모\n\n  lead  \n01\na\\tb\n끝줄");
        assertEquals(Result.ADDED, edit(true, "1").result, "숫자 꼴도 글자로 견준다 (01 과 1 은 다르다)");
        assertEquals("# 메모\n\n  lead  \n01\na\\tb\n끝줄\n1\n", text(), "마지막 줄바꿈이 없던 줄에 붙지 않는다");
        assertEquals(Result.REMOVED, edit(false, "lead").result, "앞뒤 빈칸은 무시");
        assertEquals(Result.REMOVED, edit(false, "a\\tb").result);
        assertEquals("# 메모\n\n01\n끝줄\n1\n", text());
    }

    @Test
    void 없는_이름을_켜면_없다고_하고_파일을_만들지_않는다() throws Exception {
        assertEquals(Result.NONE, edit(false, "lead").result);
        assertFalse(Files.exists(file()));
        write("lead-2\nhelper-*\n");
        assertEquals(Result.NONE, edit(false, "lead").result);
        assertEquals(Result.NONE, edit(false, "helper-1").result, "묶음은 적힌 글 그대로만 뺀다");
        assertEquals("lead-2\nhelper-*\n", text());
    }

    @Test
    void 이름으로_머신에서_다른_명령이_돌지_않는다() throws Exception {
        for (String n : List.of("'; touch hacked; '", "$(touch hacked)", "`touch hacked`", "a\"; touch hacked; \"", "it's \\ $HOME & | > x", "-n", "패인 하나")) {
            MachineAlerts a = edit(true, n);
            assertEquals(Result.ADDED, a.result, n);
            assertEquals(List.of(n), a.names(), "글자 그대로 적힌다");
            assertEquals(Result.REMOVED, edit(false, n).result, n);
            assertEquals("", text(), n);
        }
        assertFalse(Files.exists(home.resolve("hacked")));
        assertFalse(Files.exists(home.resolve("x")));
    }

    @Test
    void 한_줄에_담을_수_없는_이름은_보내지_않는다() {
        for (String n : List.of("a\ntouch hacked", "a\rb", "a\0b", "a\tb", "", "  ", "# 메모", "@end", "a".repeat(AlertMute.MAX_NAME + 1))) {
            ShownFailure e = assertThrows(ShownFailure.class, () -> AlertMute.command(true, n), n);
            assertTrue(e.getMessage().endsWith("바꾸지 않았어요"), e.getMessage());
        }
    }

    @Test
    void 권한과_링크를_지키고_임시_파일을_남기지_않는다() throws Exception {
        Path real = home.resolve("dotfiles-mute");
        Files.write(real, "lead\n".getBytes(StandardCharsets.UTF_8));
        Files.setPosixFilePermissions(real, PosixFilePermissions.fromString("rw-------"));
        Files.createDirectories(file().getParent());
        Files.createSymbolicLink(file(), real);
        assertEquals(Result.ADDED, edit(true, "b").result);
        assertTrue(Files.isSymbolicLink(file()));
        assertEquals("lead\nb\n", text());
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(real)));
        try (var s = Files.list(home)) { assertFalse(s.anyMatch(p -> p.toString().contains(".pocketop-"))); }
    }

    @Test
    void 고칠_수_없으면_실패라고_한다() throws Exception {
        Files.createDirectories(file());   // 파일 자리에 폴더
        assertEquals(Result.FAIL, edit(true, "lead").result);
        assertEquals(Result.FAIL, MachineAlerts.parse("@result\n@agents\n").result, "결과 낱말이 없음");
    }

    @Test
    void 앱이_읽는_200줄이_차면_더하지_않는다() throws Exception {
        write(String.join("", Collections.nCopies(199, "# 메모\n")));
        assertEquals(Result.ADDED, edit(true, "a").result);
        assertEquals(Result.FULL, edit(true, "b").result);
        assertEquals(List.of("a"), run("pocketop_agents").names());
    }
}
