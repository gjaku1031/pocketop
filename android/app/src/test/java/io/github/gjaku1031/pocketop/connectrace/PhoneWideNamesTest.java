package io.github.gjaku1031.pocketop.connectrace;

import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.shellinput.InputDoor;
import io.github.gjaku1031.pocketop.web.GuestOpen;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 폰 전체에 하나뿐인 이름에 앱 이름이 붙어 있는지. 셸 폴더의 파일과 abstract 소켓은 앱마다 나뉘지 않는다: 이전 앱의 이름으로 시작하는 이름을
 * 그대로 쓰면 둘을 나란히 깐 폰에서 나중에 뜬 쪽이 소켓을 열지 못하고, 포트 파일은 서로 덮어쓴다.
 */
class PhoneWideNamesTest {
    private static final String SHELL = "/data/local/tmp/pocketop-";

    @Test void 셸_폴더의_파일() {
        assertTrue(ConnectRaceMain.STATUS_FILE.getPath().startsWith(SHELL));
        assertTrue(ConnectRaceMain.BACKOFF_MEMORY.getPath().startsWith(SHELL));
        assertTrue(ConnectRaceMain.HELD_BACK_FILE.getPath().startsWith(SHELL));
        assertTrue(ClipDoor.PORT_FILE.startsWith(SHELL));
        assertTrue(InputDoor.PORT_FILE.startsWith(SHELL));
        assertTrue(io.github.gjaku1031.pocketop.shellworker.WorkerDoor.PORT_FILE.startsWith(SHELL));
        assertTrue(io.github.gjaku1031.pocketop.door.ResidentLog.RACE.startsWith(SHELL));
        assertTrue(io.github.gjaku1031.pocketop.door.ResidentLog.WORKER.startsWith(SHELL));
        assertTrue(io.github.gjaku1031.pocketop.door.ResidentLog.INPUT.startsWith(SHELL));
    }

    @Test void 게스트가_붙는_소켓은_이름이_앱과_같다() throws IOException {
        assertGuestUses("pocketop-open", GuestOpen.SOCKET);
    }

    private static void assertGuestUses(String script, String socket) throws IOException {
        assertTrue(socket.startsWith("pocketop-"), socket);
        Path p = Paths.get("../../guest/assets/linux", script);
        String text = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
        assertTrue(text.contains("\"\\0" + socket + "\""), script + " 이 @" + socket + " 에 붙지 않는다");
    }
}
