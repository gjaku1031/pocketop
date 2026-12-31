package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** 데스크톱이 도는지: 가짜 /proc 의 실행 파일과 올린 드라이버로 */
class DesktopRunningTest {
    @TempDir Path dir;

    private File root() { return dir.resolve("data/io.github.gjaku1031.pocketop/files/linuxfs").toFile(); }

    private Path proc() { return dir.resolve("proc"); }

    private void process(int pid, String exe, String maps) throws IOException {
        Path p = proc().resolve(Integer.toString(pid));
        Files.createDirectories(p);
        Files.createSymbolicLink(p.resolve("exe"), Path.of(exe));
        if (maps != null) Files.write(p.resolve("maps"), maps.getBytes(StandardCharsets.UTF_8));
    }

    /** 폰에서 보이는 rootfs 경로 (/data/user/0 쪽 이름) */
    private static final String GUEST = "/data/user/0/io.github.gjaku1031.pocketop/files/linuxfs";

    @Test void 게스트_프로그램이_없으면_돌지_않는다() throws IOException {
        Files.createDirectories(proc());
        process(10, "/system/bin/app_process64", null);
        process(11, GUEST + "/usr/bin/bash", "7f00 r-xp " + GUEST + "/usr/lib/libc.so.6\n");
        assertFalse(DesktopRunning.look(proc(), root()));
    }

    @Test void KWin_이_있으면_돈다() throws IOException {
        process(20, GUEST + "/usr/bin/kwin_wayland", null);
        assertTrue(DesktopRunning.look(proc(), root()));
    }

    @Test void 드라이버를_올린_게스트_프로그램이_있으면_돈다() throws IOException {
        process(30, GUEST + "/usr/bin/vkcube", "7f00 r-xp " + GUEST + "/usr/local/lib/dd-turnip/libvulkan_freedreno.so\n");
        assertTrue(DesktopRunning.look(proc(), root()));
    }

    @Test void 앱_밖_프로세스의_같은_이름은_세지_않는다() throws IOException {
        process(40, "/usr/bin/kwin_wayland", null);
        assertFalse(DesktopRunning.look(proc(), root()));
    }
}
