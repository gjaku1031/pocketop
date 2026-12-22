package io.github.gjaku1031.pocketop.shellinput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 입력 상주를 띄우고 내리는 셸 명령 줄과 답 읽기 (ADR-0037) */
class InputShellTest {
    static final String APK = "/data/app/~~Zx3-_w==/io.github.gjaku1031.pocketop-9aB==/base.apk";
    static final String HEAD = "CLASSPATH='" + APK + "' app_process /system/bin io.github.gjaku1031.pocketop.shellinput.ShellInputMain ";

    @Test void 띄우기는_뒤로_돌리고_출력을_버린_뒤_상태를_묻는다() {
        assertEquals("trap '' HUP; " + HEAD + "run '" + APK + "' 'io.example.app' 10051 </dev/null >/dev/null 2>&1 & p=$!; sleep 2; kill -0 $p 2>/dev/null || { wait $p; echo \"pocketop-exit $?\"; }; " + HEAD + "status",
                InputShell.launch(APK, "io.example.app", 10051));
    }

    @Test void 작은따옴표가_든_경로와_인자도_한_낱말로() {
        String head = "CLASSPATH='/a'\\''b' app_process /system/bin io.github.gjaku1031.pocketop.shellinput.ShellInputMain ";
        assertEquals("trap '' HUP; " + head + "run '/a'\\''b' 'io.ex'\\''; reboot' 1 </dev/null >/dev/null 2>&1 & p=$!; sleep 2; kill -0 $p 2>/dev/null || { wait $p; echo \"pocketop-exit $?\"; }; " + head + "status",
                InputShell.launch("/a'b", "io.ex'; reboot", 1));
    }

    @Test void 내리기와_상태() {
        assertEquals(HEAD + "stop", InputShell.stop(APK));
        assertEquals(HEAD + "status", InputShell.status(APK));
    }

    @Test void 상주가_떠_있다는_답만_떠_있는_것이다() {
        assertTrue(InputShell.running("입력 상주 상태: 입력 상주 pid 4321 · 문 127.0.0.1:40123\n"));
        assertFalse(InputShell.running("입력 상주 상태: 입력 상주 없음\n"));
        assertFalse(InputShell.running("입력 상주 상태: 실패: status 가 예외로 끝남 (logcat PocketopShellInput)\n"));
        assertFalse(InputShell.running(""), "app_process 가 뜨지 못했다");
    }

    @Test void 상태_줄은_머리_뒤만_꺼낸다() {
        assertEquals("상주 pid 4321 · 문 40123",
                InputShell.statusLine("WARNING: linker: something\n입력 상주 상태: 상주 pid 4321 · 문 40123\n"));
        assertNull(InputShell.statusLine("Error: Could not find or load main class\n"));
        assertNull(InputShell.statusLine(""));
    }
}
