package io.github.gjaku1031.pocketop.connectrace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 셸에 보낼 명령 줄, 답 읽기, 디버그 명령 해석 (#271) */
class RaceShellTest {
    static final String APK = "/data/app/~~Zx3-_w==/io.github.gjaku1031.pocketop-9aB==/base.apk";
    static final String HEAD = "CLASSPATH='" + APK + "' app_process /system/bin io.github.gjaku1031.pocketop.connectrace.ConnectRaceMain ";

    @Test void 띄우기는_뒤로_돌리고_출력을_버린_뒤_상태를_묻는다() {
        assertEquals("trap '' HUP; " + HEAD + "run 120 1000 '" + APK + "' 'io.example.app' 10051 3 </dev/null >/dev/null 2>&1 & p=$!; sleep 2; kill -0 $p 2>/dev/null || { wait $p; echo \"pocketop-exit $?\"; }; " + HEAD + "status",
                RaceShell.launch(APK, 120, 1000, "io.example.app", 10051, 3));
    }

    @Test void 작은따옴표가_든_경로와_인자도_한_낱말로() {
        String head = "CLASSPATH='/a'\\''b' app_process /system/bin io.github.gjaku1031.pocketop.connectrace.ConnectRaceMain ";
        assertEquals("trap '' HUP; " + head + "run 60 0 '/a'\\''b' 'io.ex'\\''; reboot' 1 0 </dev/null >/dev/null 2>&1 & p=$!; sleep 2; kill -0 $p 2>/dev/null || { wait $p; echo \"pocketop-exit $?\"; }; " + head + "status",
                RaceShell.launch("/a'b", 60, 0, "io.ex'; reboot", 1, 0));
    }

    @Test void 내리기와_상태() {
        assertEquals(HEAD + "stop", RaceShell.stop(APK));
        assertEquals(HEAD + "status", RaceShell.status(APK));
    }

    @Test void 상태_줄은_머리_뒤만_꺼낸다() {
        assertEquals("상주 pid 4321 (목표 120Hz, 폴링 1000us) · 외부 화면 없음 · 마지막: 기록 없음",
                RaceShell.statusLine("WARNING: linker: something\n경주 상태: 상주 pid 4321 (목표 120Hz, 폴링 1000us) · 외부 화면 없음 · 마지막: 기록 없음\n"));
        assertNull(RaceShell.statusLine("Error: Could not find or load main class\n"));
        assertNull(RaceShell.statusLine(""));
    }

    @Test void 디버그_명령() {
        assertEquals(new RaceShell.Request(RaceShell.Kind.ON, 0, 1000, null), RaceShell.parse("on"), "목표를 주지 않으면 0 = Pocketop 설정의 것 (#389)");
        assertEquals(new RaceShell.Request(RaceShell.Kind.ON, 144, 1000, null), RaceShell.parse("on 144"));
        assertEquals(new RaceShell.Request(RaceShell.Kind.ON, 120, 0, null), RaceShell.parse(" on 120 0 "));
        assertEquals(RaceShell.Kind.OFF, RaceShell.parse("off").kind());
        assertEquals(RaceShell.Kind.STATUS, RaceShell.parse("status").kind());
        assertEquals(RaceShell.Kind.STATUS, RaceShell.parse("").kind());
    }

    @Test void 틀린_디버그_명령은_까닭을_답한다() {
        assertTrue(RaceShell.parse("on fast").error().startsWith("쓰는 법: "));
        assertTrue(RaceShell.parse("on 120 1000 7").error().startsWith("쓰는 법: "));
        assertTrue(RaceShell.parse("on 10").error().startsWith("모르는 값: 목표 10Hz"));
        assertTrue(RaceShell.parse("on 120 9000").error().startsWith("모르는 값: 폴링 9000us"));
        assertTrue(RaceShell.parse("go").error().startsWith("모르는 명령: go"));
    }
}
