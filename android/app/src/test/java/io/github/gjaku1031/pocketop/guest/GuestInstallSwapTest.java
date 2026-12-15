package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 1단계가 옛 rootfs 를 새것으로 바꿔 넣다 끊긴 자리 (#230): 사용자의 홈(ssh 키·작업 파일)을 잃지 않는다.
 * 예전에는 다음 설치가 시작하자마자 옛 rootfs(그때 이름 linuxfs.old)를 지워, '다시 설치(홈 유지)' 가 홈을 옮기기 전에 끊겼으면 홈이 사라졌다.
 */
class GuestInstallSwapTest {
    @TempDir Path files;

    private void put(String rel, String content) throws IOException {
        Files.createDirectories(files.resolve(rel).getParent());
        Files.write(files.resolve(rel), content.getBytes(StandardCharsets.UTF_8));
    }

    private boolean has(String rel) { return Files.exists(files.resolve(rel)); }

    private void mark(String what) throws IOException { put(GuestInstall.SWAP_MARK, what); }

    @Test void 표시가_없으면_아무것도_건드리지_않는다() throws IOException {
        put("linuxfs/usr/bin/bash", "");
        put("linuxfs.install-old/home/ubuntu/.ssh/id_ed25519", "키");
        assertEquals(GuestInstall.Recovered.NONE, GuestInstall.recoverSwap(files.toFile(), true));
        assertTrue(has("linuxfs.install-old/home/ubuntu/.ssh/id_ed25519"));
    }

    @Test void Backup_가져오기의_linuxfs_old_는_건드리지_않는다() throws IOException {
        mark(GuestInstall.WIPE);
        put("linuxfs/usr/bin/bash", "");
        put("linuxfs.old/home/ubuntu/work.txt", "가져오기 전 우분투");
        assertEquals(GuestInstall.Recovered.FINISHED, GuestInstall.recoverSwap(files.toFile(), true));
        assertTrue(has("linuxfs.old/home/ubuntu/work.txt"));
    }

    @Test void 새_rootfs_가_들어가기_전에_끊겼으면_옛_rootfs_를_되돌린다() throws IOException {
        mark(GuestInstall.WIPE);   // 초기화였어도 사용자가 다시 고르게 되돌린다
        put("linuxfs.install-old/home/ubuntu/work.txt", "작업");
        put("linuxfs.new/usr/bin/bash", "");
        assertEquals(GuestInstall.Recovered.RESTORED, GuestInstall.recoverSwap(files.toFile(), false));
        assertTrue(has("linuxfs/home/ubuntu/work.txt"));
        assertFalse(has("linuxfs.install-old"));
        assertFalse(has(GuestInstall.SWAP_MARK));
    }

    @Test void 홈_유지_중에_끊겼으면_홈을_옮기고_finish_때_옛_rootfs_를_지운다() throws IOException {
        mark(GuestInstall.KEEP_HOME);
        put("linuxfs/var/lib/pocketop/base", "ubuntu-base-26.04.1\n");
        Files.createDirectories(files.resolve("linuxfs/home/ubuntu"));   // 새 rootfs 의 빈 홈
        put("linuxfs.install-old/home/ubuntu/.ssh/id_ed25519", "키");
        put("linuxfs.install-old/usr/bin/bash", "");

        // 앱이 켜질 때: 이름 바꾸기만
        assertEquals(GuestInstall.Recovered.HOME_MOVED, GuestInstall.recoverSwap(files.toFile(), false));
        assertTrue(has("linuxfs/home/ubuntu/.ssh/id_ed25519"));
        assertTrue(has("linuxfs.install-old/usr/bin/bash"), "지우기는 설치 스레드에서");
        assertTrue(has(GuestInstall.SWAP_MARK));

        // 다음 일이 시작될 때: 옛 rootfs 를 지우고 표시도 지운다
        assertEquals(GuestInstall.Recovered.FINISHED, GuestInstall.recoverSwap(files.toFile(), true));
        assertTrue(has("linuxfs/home/ubuntu/.ssh/id_ed25519"));
        assertFalse(has("linuxfs.install-old"));
        assertFalse(has(GuestInstall.SWAP_MARK));
    }

    @Test void 홈_유지를_finish_로_한_번에() throws IOException {
        mark(GuestInstall.KEEP_HOME);
        Files.createDirectories(files.resolve("linuxfs/home/ubuntu"));
        put("linuxfs.install-old/home/ubuntu/work.txt", "작업");
        assertEquals(GuestInstall.Recovered.HOME_MOVED, GuestInstall.recoverSwap(files.toFile(), true));
        assertTrue(has("linuxfs/home/ubuntu/work.txt"));
        assertFalse(has("linuxfs.install-old"));
    }

    @Test void 초기화_중에_끊겼으면_옛_rootfs_를_마저_지운다() throws IOException {
        mark(GuestInstall.WIPE);
        put("linuxfs/usr/bin/bash", "");
        put("linuxfs.install-old/home/ubuntu/work.txt", "작업");
        assertEquals(GuestInstall.Recovered.NONE, GuestInstall.recoverSwap(files.toFile(), false), "켤 때는 지우지 않는다");
        assertTrue(has("linuxfs.install-old/home/ubuntu/work.txt"));
        assertEquals(GuestInstall.Recovered.FINISHED, GuestInstall.recoverSwap(files.toFile(), true));
        assertFalse(has("linuxfs.install-old"));
        assertTrue(has("linuxfs/usr/bin/bash"));
        assertFalse(has(GuestInstall.SWAP_MARK));
    }
}
