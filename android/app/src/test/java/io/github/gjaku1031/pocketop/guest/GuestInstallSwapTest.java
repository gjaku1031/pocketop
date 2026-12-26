package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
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

    @Test void 표시가_비었거나_모르는_글이면_홈을_지우지_않고_옮긴다() throws IOException {
        for (String lost : new String[] {"", "\0\0\0\0", "wip"}) {
            mark(lost);
            Files.createDirectories(files.resolve("linuxfs/home/ubuntu"));
            put("linuxfs.install-old/home/ubuntu/work.txt", "작업");
            assertEquals(GuestInstall.Recovered.HOME_MOVED, GuestInstall.recoverSwap(files.toFile(), true));
            assertTrue(has("linuxfs/home/ubuntu/work.txt"));
            assertFalse(has("linuxfs.install-old") || has(GuestInstall.SWAP_MARK));
            Files.delete(files.resolve("linuxfs/home/ubuntu/work.txt"));
        }
    }

    @Test void 표시를_잃었어도_우분투가_옛_것뿐이면_되돌린다() throws IOException {
        put("linuxfs.install-old/home/ubuntu/work.txt", "작업");
        assertEquals(GuestInstall.Recovered.RESTORED, GuestInstall.recoverSwap(files.toFile(), false));
        assertTrue(has("linuxfs/home/ubuntu/work.txt"));
        assertEquals(GuestInstall.Recovered.NONE, GuestInstall.recoverSwap(files.toFile(), true));
        assertTrue(has("linuxfs/home/ubuntu/work.txt"));
    }

    @Test void 가져오기가_바꾸다_끊긴_자리는_가져오기_쪽에_맡긴다() throws IOException {
        put("linuxfs.install-old/usr/bin/bash", "찌꺼기");
        put(ImportSwap.OLD + "/home/ubuntu/work.txt", "작업");
        put(ImportSwap.MARK, "had");
        assertEquals(GuestInstall.Recovered.NONE, GuestInstall.recoverSwap(files.toFile(), false));
        assertTrue(ImportSwap.undo(files.toFile()));
        assertTrue(has("linuxfs/home/ubuntu/work.txt"));
    }

    /** '홈 유지' 의 단계마다 끊어 본다: 다시 뜬 앱과 다음 일을 지나면 홈은 늘 우분투 안에 있다 */
    @Test void 홈_유지는_어느_단계에서_끊겨도_홈이_남는다() throws IOException {
        java.util.List<String> cuts = java.util.List.of("표시만 씀", "옛 것을 비켜 둠", "새 것을 넣음", "새 홈을 지움", "홈을 옮김", "옛 것을 지움");
        for (int cut = 0; cut < cuts.size(); cut++) for (String text : new String[] {GuestInstall.KEEP_HOME, ""}) {
            Path dir = Files.createDirectory(files.resolve("앱" + cut + text));
            File f = dir.toFile();
            Files.createDirectories(dir.resolve("linuxfs/home/ubuntu"));
            Files.writeString(dir.resolve("linuxfs/home/ubuntu/work.txt"), "작업");
            Files.createDirectories(dir.resolve("linuxfs.new/home/ubuntu"));
            Files.writeString(dir.resolve(GuestInstall.SWAP_MARK), text);
            Path old = dir.resolve(GuestInstall.OLD), root = dir.resolve("linuxfs");
            if (cut >= 1) Files.move(root, old);
            if (cut >= 2) Files.move(dir.resolve("linuxfs.new"), root);
            if (cut >= 3) Files.delete(root.resolve("home/ubuntu"));
            if (cut >= 4) Files.move(old.resolve("home/ubuntu"), root.resolve("home/ubuntu"));
            if (cut >= 5) Trees.removeTree(old.toFile());

            GuestInstall.recoverSwap(f, false);   // 앱이 뜰 때
            GuestInstall.recoverSwap(f, true);    // 다음 일
            assertEquals("작업", Files.readString(root.resolve("home/ubuntu/work.txt")), cuts.get(cut));
            assertFalse(Files.exists(old) || Files.exists(dir.resolve(GuestInstall.SWAP_MARK)), cuts.get(cut));
        }
    }
}
