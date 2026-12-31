package io.github.gjaku1031.pocketop.connectrace;

import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.shellinput.InputDoor;

import org.junit.jupiter.api.Test;

/**
 * 폰 전체에 하나뿐인 이름에 앱 이름이 붙어 있는지. 셸 폴더의 파일과 abstract 소켓은 앱마다 나뉘지 않는다: 이전 앱의 이름으로 시작하는 이름을
 * 그대로 쓰면 둘을 나란히 깐 폰에서 나중에 뜬 쪽이 소켓을 열지 못하고, 포트 파일은 서로 덮어쓴다.
 */
class PhoneWideNamesTest {
    private static final String SHELL = "/data/local/tmp/" + io.github.gjaku1031.pocketop.BuildConfig.SHELL_NAME + "-";

    @Test void 셸_폴더의_파일() {
        assertTrue(SHELL.startsWith("/data/local/tmp/pocketop"), SHELL);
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
}
