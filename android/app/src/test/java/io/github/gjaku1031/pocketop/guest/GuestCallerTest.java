package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

/** 붙은 프로그램의 조상에서 확장 찾기 (ADR-0048) */
class GuestCallerTest {
    private static final int APP = 100;
    @TempDir File proc;

    private void process(int pid, int parent, String... env) throws IOException {
        File d = new File(proc, String.valueOf(pid));
        assertTrue(d.mkdirs() || d.isDirectory());
        Files.writeString(new File(d, "environ").toPath(), env.length == 0 ? "" : String.join("\0", env) + "\0");
        Files.writeString(new File(d, "status").toPath(), "Name:\tx\nPid:\t" + pid + "\nPPid:\t" + parent + "\nUid:\t1 1 1 1\n");
    }

    private List<String> of(int pid) throws IOException { return GuestCaller.extensions(proc, pid, APP); }

    @Test void 사람의_셸에서_띄운_것은_비어_있다() throws IOException {
        process(200, APP, "HOME=/home/ubuntu");
        process(201, 200, "HOME=/home/ubuntu", "X_POCKETOP_EXT_ID=a", "POCKETOP_EXT_ID=");
        assertEquals(List.of(), of(201));
    }

    @Test void 자신의_환경을_지워도_조상에_남아_있다() throws IOException {
        process(200, APP, "POCKETOP_EXT_ID=example.a");
        process(201, 200);
        assertEquals(List.of("example.a"), of(201));
    }

    @Test void 남의_이름을_대면_둘_다_보인다() throws IOException {
        process(200, APP, "POCKETOP_EXT_ID=example.a");
        process(201, 200, "POCKETOP_EXT_ID=example.b");
        process(202, 201, "POCKETOP_EXT_ID=example.b");
        assertEquals(List.of("example.b", "example.a"), of(202));
    }

    @Test void 앱에서_멈추고_앱의_환경은_보지_않는다() throws IOException {
        process(APP, 50, "POCKETOP_EXT_ID=app");
        process(200, APP);
        assertEquals(List.of(), of(200));
    }

    @Test void 조상이_끝났으면_거기까지만_붙은_것을_못_읽으면_모른다() throws IOException {
        process(201, 200, "POCKETOP_EXT_ID=example.a");   // 200 은 없다
        assertEquals(List.of("example.a"), of(201));
        assertThrows(IOException.class, () -> of(999));
    }

    @Test void 고리가_되어도_끝난다() throws IOException {
        process(200, 201);
        process(201, 200, "POCKETOP_EXT_ID=example.a");
        assertEquals(List.of("example.a"), of(200));
    }

    /** 막지 못하는 것 (ADR-0048): 환경을 지우고 exec 했고 부모는 사람의 셸이다 */
    @Test void 환경을_지우고_exec_하면_보이지_않는다() throws IOException {
        process(200, APP, "HOME=/home/ubuntu");
        process(201, 200, "POCKETOP_EXT_ID=example.a");
        assertEquals(List.of("example.a"), of(201));
        process(201, 200);
        assertEquals(List.of(), of(201));
    }

    @Test void 떨어져_나가기만_하면_제_환경에_남아_있다() throws IOException {
        process(201, 1, "POCKETOP_EXT_ID=example.a");
        assertEquals(List.of("example.a"), of(201));
    }

    // ================= 터미널 (#148) =================
    private static final String T = "POCKETOP_EXT_ID=term", BY_B = "POCKETOP_EXT_BY=example.b";
    private static final int PTY = 34816, PHONE = 34817;

    private void tty(int pid, int tty) throws IOException {
        Files.writeString(new File(proc, pid + "/stat").toPath(), pid + " (a) b (c) S 1 " + pid + " " + pid + " " + tty + " -1 4194304 0\n");
    }
    private void process(int pid, int parent, int tty, String... env) throws IOException {
        process(pid, parent, env);
        tty(pid, tty);
    }
    /** 터미널의 확장, 그것을 열게 한 확장이 있으면 " < " 뒤에 */
    private static String terminal(GuestCaller.Callers c) {
        GuestCaller.Terminal t = c.terminal();
        return t == null ? null : t.openedBy().isEmpty() ? t.extension() : t.extension() + " < " + String.join(" ", t.openedBy());
    }
    private String terminal(int pid) throws IOException { return terminal(GuestCaller.callers(proc, pid, APP)); }

    /** 앱 → 확장의 서비스(200) → 터미널 에뮬레이터(201) → 셸(202) → 사람이 띄운 프로그램(203) */
    private void terminalTree(String... env) throws IOException {
        process(200, APP, 0, env);
        process(201, 200, 0, env);
        process(202, 201, PTY, env);
        process(203, 202, PTY, env);
    }

    @Test void 확장이_연_터미널_안이면_그_확장이다() throws IOException {
        terminalTree(T);
        assertEquals("term", terminal(203));
        process(204, 203, 0, T);
        assertEquals("term", terminal(204), "사람이 띄운 Claude 가 터미널에서 떼어 띄운 것");
        process(204, 203, PTY);
        assertEquals("term", terminal(204), "환경을 비운 것");
    }

    @Test void 확장의_서비스와_위젯에는_터미널이_없다() throws IOException {
        terminalTree(T);
        assertNull(terminal(200));
        assertNull(terminal(201));
        process(210, 200, 0, T);
        assertNull(terminal(210));
    }

    @Test void 폰_터미널에서_도는_타일의_명령은_앱이_연_터미널이다() throws IOException {
        process(200, APP, PHONE, T);
        process(201, 200, PHONE, T);
        assertNull(terminal(201));
        process(202, 201, 0, T);
        assertNull(terminal(202), "떼어 띄워도");
    }

    @Test void 사람의_셸에는_터미널의_확장이_없다() throws IOException {
        process(200, APP, PHONE, "HOME=/root");
        assertNull(terminal(200));
        assertEquals(List.of(), of(200));
    }

    @Test void 다른_확장이_열게_한_터미널이면_그_이름이_함께_나온다() throws IOException {
        process(190, APP, 0, "POCKETOP_EXT_ID=example.b");
        terminalTree(T);
        process(200, 190, 0, T);
        assertEquals("term < example.b", terminal(203), "조상");
        terminalTree(T, BY_B);   // 같은 pid 에서 exec 했거나 부른 쪽이 먼저 끝났다
        assertEquals("term < example.b", terminal(203), "명령이 남긴 이름");
        assertEquals(List.of("term", "example.b"), of(203));
    }

    @Test void 터미널_안에_다른_확장이_있으면_아니다() throws IOException {
        terminalTree(T);
        process(204, 203, PTY, "POCKETOP_EXT_ID=example.b", "POCKETOP_EXT_BY=term");
        assertNull(terminal(204), "그 안에서 부른 다른 확장의 명령");
        process(204, 203, PTY, T, BY_B);
        assertNull(terminal(204), "다른 확장이 안에서 이 확장의 명령으로 바꿔 exec 했다");
        terminalTree(T, BY_B);
        process(204, 203, PTY, "POCKETOP_EXT_ID=example.b", "POCKETOP_EXT_BY=example.b term");
        assertNull(terminal(204), "연 확장이라도 안에서는 안 된다");
    }

    @Test void 겹겹이_연_터미널은_맨_바깥부터_본다() throws IOException {
        terminalTree(T);
        process(204, 203, PTY, T);
        process(205, 204, PHONE, T);
        assertEquals("term", terminal(205), "그 안에서 script 나 tmux");
        process(204, 203, PTY, "POCKETOP_EXT_ID=example.b");
        process(205, 204, PHONE, T);
        assertNull(terminal(205), "다른 확장이 안에서 또 열었다");
        // 다른 확장의 터미널 안에서 사람이 이 확장의 터미널을 열었다: 맨 바깥의 것은 다른 확장의 것이다
        terminalTree("POCKETOP_EXT_ID=example.b");
        process(204, 203, PTY, T, BY_B);
        process(205, 204, PHONE, T, BY_B);
        assertNull(terminal(205));
    }

    @Test void 터미널에서_띄운_tmux_서버_안의_셸도_된다() throws IOException {
        process(300, 1, 0, T);   // 서버는 부모에게서 떨어져 나간다
        process(301, 300, PTY, T);
        assertEquals("term", terminal(301));
    }

    @Test void 조상이나_터미널을_다_읽지_못했으면_아니다() throws IOException {
        terminalTree(T);
        assertTrue(new File(proc, "200/environ").delete());
        assertNull(terminal(203));
        terminalTree(T);
        assertTrue(new File(proc, "201/stat").delete());
        assertNull(terminal(203));
    }

    /** 커널의 stat 을 바로 읽는다: script 가 연 터미널의 안과 밖 */
    @Test void 진짜_터미널() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(new File("/usr/bin/script").canExecute() && new File("/proc/self/environ").canRead());
        for (boolean inside : new boolean[] {true, false}) {
            File out = new File(proc, "pid-" + inside);
            String say = "echo $$ > " + out + ".new; mv " + out + ".new " + out + "; read x";
            ProcessBuilder pb = inside ? new ProcessBuilder("/usr/bin/script", "-qc", say, "/dev/null") : new ProcessBuilder("/bin/sh", "-c", say);
            pb.environment().put("POCKETOP_EXT_ID", "term");
            Process p = pb.redirectErrorStream(true).redirectOutput(new File("/dev/null")).start();
            try {
                for (int i = 0; i < 500 && !out.exists(); i++) Thread.sleep(20);
                int pid = Integer.parseInt(Files.readString(out.toPath()).trim());
                int self = Integer.parseInt(new File("/proc/self").getCanonicalFile().getName());
                assertEquals(inside ? "term" : null, terminal(GuestCaller.callers(new File("/proc"), pid, self)));
            } finally {
                p.getOutputStream().close();
                p.waitFor();
            }
        }
    }

    /** 진짜 /proc 의 꼴: 이름을 물려받은 sh 의 자식이 환경을 지우고 돌 때 */
    @Test void 진짜_프로세스() throws Exception {
        File real = new File("/proc/self/environ");
        org.junit.jupiter.api.Assumptions.assumeTrue(real.canRead());
        ProcessBuilder pb = new ProcessBuilder("/bin/sh", "-c", "env -i /bin/sh -c 'echo $$; read x'; true");
        pb.environment().put("POCKETOP_EXT_ID", "example.real");
        Process p = pb.start();
        try {
            int pid = Integer.parseInt(new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream())).readLine().trim());
            assertEquals(List.of("example.real"), GuestCaller.extensions(new File("/proc"), pid, Integer.parseInt(new File("/proc/self").getCanonicalFile().getName())));
        } finally {
            p.getOutputStream().close();
            p.waitFor();
        }
    }
}
