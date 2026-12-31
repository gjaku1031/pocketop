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

    private String text(String rel) throws IOException { return Files.readString(files.resolve(rel)); }

    @Test void 표시도_옛_rootfs_도_없으면_아무것도_건드리지_않는다() throws IOException {
        put("linuxfs/home/ubuntu/work.txt", "작업");
        assertEquals(GuestInstall.Recovered.NONE, GuestInstall.recoverSwap(files.toFile(), true));
        assertEquals("작업", text("linuxfs/home/ubuntu/work.txt"));
    }

    @Test void 표시_없는_옛_rootfs_의_홈은_쓰는_홈_안에_두고_나머지만_지운다() throws IOException {
        put("linuxfs/home/ubuntu/work.txt", "쓰는 것");
        put("linuxfs/home/ubuntu/recovered-home/x", "전에 둔 것");
        put("linuxfs.install-old/home/ubuntu/work.txt", "옛것");
        put("linuxfs.install-old/usr/bin/bash", "");

        assertEquals(GuestInstall.Recovered.HOME_KEPT, GuestInstall.recoverSwap(files.toFile(), false));
        assertEquals("쓰는 것", text("linuxfs/home/ubuntu/work.txt"));
        assertEquals("전에 둔 것", text("linuxfs/home/ubuntu/recovered-home/x"));
        assertEquals("옛것", text("linuxfs/home/ubuntu/recovered-home-2/work.txt"));
        assertTrue(has("linuxfs.install-old/usr/bin/bash"), "지우기는 설치 스레드에서");

        assertEquals(GuestInstall.Recovered.FINISHED, GuestInstall.recoverSwap(files.toFile(), true));
        assertFalse(has("linuxfs.install-old"), "다음 설치를 막지도 자리를 차지하지도 않는다");
        assertEquals("옛것", text("linuxfs/home/ubuntu/recovered-home-2/work.txt"));
    }

    @Test void 표시_없는_옛_rootfs_의_홈은_지금_홈이_비었으면_제자리로_간다() throws IOException {
        Files.createDirectories(files.resolve("linuxfs/home/ubuntu"));
        put("linuxfs.install-old/home/ubuntu/work.txt", "작업");
        assertEquals(GuestInstall.Recovered.HOME_MOVED, GuestInstall.recoverSwap(files.toFile(), true));
        assertEquals("작업", text("linuxfs/home/ubuntu/work.txt"));
        assertFalse(has("linuxfs.install-old"));
    }

    @Test void 옛_홈이_비었으면_쓰는_홈에_아무것도_두지_않는다() throws IOException {
        put("linuxfs/home/ubuntu/work.txt", "작업");
        Files.createDirectories(files.resolve("linuxfs.install-old/home/ubuntu"));
        assertEquals(GuestInstall.Recovered.FINISHED, GuestInstall.recoverSwap(files.toFile(), true));
        assertFalse(has("linuxfs/home/ubuntu/recovered-home"));
    }

    @Test void 홈_유지_중에_새_홈을_이미_썼으면_옛_홈이_제자리로_가고_새것도_남는다() throws IOException {
        mark(GuestInstall.KEEP_HOME);
        put("linuxfs/home/ubuntu/new.txt", "새것");
        put("linuxfs.install-old/home/ubuntu/work.txt", "작업");
        assertEquals(GuestInstall.Recovered.HOME_KEPT, GuestInstall.recoverSwap(files.toFile(), true));
        assertEquals("작업", text("linuxfs/home/ubuntu/work.txt"));
        assertEquals("새것", text("linuxfs/home/ubuntu/recovered-home/new.txt"));
        assertFalse(has("linuxfs.install-old") || has(GuestInstall.SWAP_MARK));
    }

    @Test void 새_홈을_비켜_두고_끊겨도_둘_다_남는다() throws IOException {
        mark(GuestInstall.KEEP_HOME);
        Files.createDirectories(files.resolve("linuxfs/home"));   // 새 홈은 이미 옛 홈 안으로 갔다
        put("linuxfs.install-old/home/ubuntu/work.txt", "작업");
        put("linuxfs.install-old/home/ubuntu/recovered-home/new.txt", "새것");
        GuestInstall.recoverSwap(files.toFile(), true);
        assertEquals("작업", text("linuxfs/home/ubuntu/work.txt"));
        assertEquals("새것", text("linuxfs/home/ubuntu/recovered-home/new.txt"));
    }

    @Test void 표시가_비었는데_새_홈을_쓰고_있었으면_그_홈은_그대로다() throws IOException {
        mark("");
        put("linuxfs/home/ubuntu/work.txt", "쓰는 것");
        put("linuxfs.install-old/home/ubuntu/work.txt", "지우다 남은 것");
        assertEquals(GuestInstall.Recovered.HOME_KEPT, GuestInstall.recoverSwap(files.toFile(), true));
        assertEquals("쓰는 것", text("linuxfs/home/ubuntu/work.txt"));
        assertEquals("지우다 남은 것", text("linuxfs/home/ubuntu/recovered-home/work.txt"));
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
