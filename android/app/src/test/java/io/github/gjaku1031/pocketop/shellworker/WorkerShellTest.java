package io.github.gjaku1031.pocketop.shellworker;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** 일꾼 상주를 띄우고 내리는 셸 한 줄: 다른 상주(RaceShell·InputShell)와 같은 꼴 */
class WorkerShellTest {
    static final String APK = "/data/app/~~Zx3-_w==/io.github.gjaku1031.pocketop-9aB==/base.apk";
    static final String HEAD = "CLASSPATH='" + APK + "' app_process /system/bin io.github.gjaku1031.pocketop.shellworker.ShellWorkerMain ";

    @Test void 띄우기는_HUP_를_무시하고_뒤로_돌리고_출력을_버린다() {
        assertEquals("trap '' HUP; " + HEAD + "run '" + APK + "' 'io.example.app' 10051 </dev/null >/dev/null 2>&1 & p=$!; sleep 1; kill -0 $p 2>/dev/null || { wait $p; echo \"pocketop-exit $?\"; }",
                WorkerShell.launch(APK, "io.example.app", 10051));
    }

    @Test void 내리기() {
        assertEquals(HEAD + "stop", WorkerShell.stop(APK));
    }

    @Test void 작은따옴표가_든_경로와_인자도_한_낱말로() {
        assertEquals("trap '' HUP; CLASSPATH='/a'\\''b' app_process /system/bin io.github.gjaku1031.pocketop.shellworker.ShellWorkerMain run '/a'\\''b' 'io.ex'\\''; reboot' 1 </dev/null >/dev/null 2>&1 & p=$!; sleep 1; kill -0 $p 2>/dev/null || { wait $p; echo \"pocketop-exit $?\"; }",
                WorkerShell.launch("/a'b", "io.ex'; reboot", 1));
    }

    @Test void 멈춘_상주를_갈아_치울_때는_먼저_모두_내린다() {
        // 같은 인자의 새 상주는 떠 있는 것을 쌍둥이로 보고 물러난다 (Residents.plan)
        assertEquals(HEAD + "stop; " + WorkerShell.launch(APK, "io.example.app", 10051), WorkerShell.launch(true, APK, "io.example.app", 10051));
        assertEquals(WorkerShell.launch(APK, "io.example.app", 10051), WorkerShell.launch(false, APK, "io.example.app", 10051));
    }
}
