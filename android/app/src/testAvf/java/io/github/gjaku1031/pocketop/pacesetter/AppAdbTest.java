package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.ShownText;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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

    /**
     * 붙는 사이에 안드로이드가 서버만 죽이면 진짜 adb 는 명령을 받은 클라이언트가 서버를 스스로 띄워 붙는다 (37.0.1 로 확인).
     * 앱이 띄운 것이 아니라도 다 쓰면 내려야 한다: 남으면 셸 권한이 열린 채고 폰에 "무선 디버깅 연결됨" 이 남는다
     */
    @Test void stopsAServerThatACommandStartedByItself() throws IOException {
        install("""
                #!/bin/sh
                sock=${2#localfilesystem:}
                shift 2
                case "$1" in
                  server) echo $$ > "$sock.pid"; : > "$sock"; while [ -e "$sock" ]; do sleep 0.05; done; rm -f "$sock.pid" ;;
                  kill-server) rm -f "$sock" ;;
                  connect) kill -9 "$(cat "$sock.pid")"; rm -f "$sock" "$sock.pid"
                    "$0" -L "localfilesystem:$sock" server > /dev/null 2>&1 &
                    while [ ! -e "$sock" ]; do sleep 0.05; done; echo "connected to $2" ;;
                esac
                """);
        PacesetterFlowTest.FakePorts ports = new PacesetterFlowTest.FakePorts();
        ports.last = 40001;
        List<Runnable> later = new ArrayList<>();
        PhoneLink link = new PhoneLink(adb.cmd, adb, ports, new PhoneLink.Host() {
            @Override public void later(long ms, Runnable r) { later.add(r); }
            @Override public void log(String line) { }
        });
        try (PhoneLink.Use u = link.use()) {
            assertTrue(u.connect(new ArrayList<>()).ready());
            assertFalse(adb.serverUp(), "앱이 띄운 서버는 죽었다");
            assertTrue(socket.exists(), "명령이 띄운 서버가 듣는다");
        }
        later.forEach(Runnable::run);
        assertFalse(socket.exists(), "다 썼으면 듣는 서버가 없다");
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

    /** APK 에 adb 가 빠졌으면 우분투가 아니라 앱을 다시 깔라고 한다 */
    @Test void saysToReinstallTheAppWhenTheApkHasNoAdb() {
        assertEquals(ShownText.of(R.string.pacer_app_adb_run), adb.notInstalled(adb.install()));
    }

    @Test void saysSoWhenThereIsNoProgram() {
        assertThrows(IOException.class, adb::startServer);
        assertTrue(adb.run(List.of("devices"), 1_000).failed());
    }
}
