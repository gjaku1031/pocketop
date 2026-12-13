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
