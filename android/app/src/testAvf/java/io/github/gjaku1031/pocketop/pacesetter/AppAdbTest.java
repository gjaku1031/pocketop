package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** 앱에 담긴 adb 를 띄우고 내리기: adb 자리에 셸 스크립트를 놓고 본다 */
class AppAdbTest {
    /** 서버는 소켓 자리에 파일을 만들고 그 파일이 없어질 때까지 돈다. 그 밖의 명령은 인자와 환경을 찍는다 */
    private static final String FAKE = """
            #!/bin/sh
            sock=${2#localfilesystem:}
            shift 2
            case "$1" in
              server) echo "server up"; : > "$sock"; while [ -e "$sock" ]; do sleep 0.05; done ;;
              kill-server) rm -f "$sock" ;;
              slow) exec sleep 30 ;;
              *) echo "$*"; echo "$HOME|$TMPDIR|$ADB_USB|$ADB_EMU"; echo oops >&2; exit 3 ;;
            esac
            """;

    @TempDir Path dir;
    private File home, libs, socket;
    private AppAdb adb;

    @BeforeEach void put() throws IOException {
        home = new File(dir.toFile(), "files/pacesetter-adb");
        libs = new File(dir.toFile(), "lib");
        socket = new File(home, "adb.sock");
        assertTrue(libs.mkdirs());
        adb = new AppAdb(home, libs);
    }

    @AfterEach void stop() { adb.stopServer(); }

    private void install(String script) throws IOException {
        File f = new File(libs, AppAdb.PROGRAM);
        Files.writeString(f.toPath(), script);
        assertTrue(f.setExecutable(true));
    }

    @Test void needsNoUbuntu() throws IOException {
        assertTrue(adb.available());
        assertFalse(adb.installed());
        install(FAKE);
        assertTrue(adb.installed());
    }

    @Test void startsAndStopsTheServer() throws IOException {
        install(FAKE);
        assertFalse(adb.serverUp());
        adb.startServer();
        assertTrue(adb.serverUp());
        assertTrue(adb.serverLog().contains("server up"));
        adb.stopServer();
        assertFalse(adb.serverUp());
        assertFalse(socket.exists());
        adb.startServer();   // 다시 띄울 수 있다
        assertTrue(adb.serverUp());
    }

    @Test void removesASocketLeftByADeadServer() throws IOException {
        install(FAKE);
        assertTrue(home.mkdirs());
        Files.writeString(socket.toPath(), "옛 것");
        adb.startServer();
        assertTrue(adb.serverUp());
        assertEquals(0, socket.length());
    }

    @Test void runsWithItsOwnHomeAndLooksAtNothingElse() throws IOException {
        install(FAKE);
        adb.startServer();
        PhoneLink.Run r = adb.run(adb.cmd.shell(40001, "id"), 5_000);
        assertEquals(3, r.exit());
        assertFalse(r.timedOut());
        assertEquals(List.of("-s 127.0.0.1:40001 shell id", home + "|" + home + "|0|0", "oops"), r.out().lines().toList());
    }

    @Test void killsACommandThatTakesTooLong() throws IOException {
        install(FAKE);
        assertTrue(home.mkdirs());
        PhoneLink.Run r = adb.run(List.of("-L", "localfilesystem:" + socket, "slow"), 200);
        assertTrue(r.timedOut());
        assertTrue(r.failed());
    }

    @Test void saysSoWhenTheServerEndsAtOnce() throws IOException {
        install("#!/bin/sh\nexit 1\n");
        assertThrows(IOException.class, adb::startServer);
        assertFalse(adb.serverUp());
    }

    @Test void saysSoWhenThereIsNoProgram() {
        assertThrows(IOException.class, adb::startServer);
        assertTrue(adb.run(List.of("devices"), 1_000).failed());
    }
}
