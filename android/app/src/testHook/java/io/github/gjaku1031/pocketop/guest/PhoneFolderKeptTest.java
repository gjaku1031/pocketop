package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 우분투를 지우거나 다시 까는 길마다: 우분투 안에 폰을 가리키는 링크가 있어도 폰의 파일은 그대로다 (ADR-0078).
 * 앱 쪽의 지우기는 훅 없이 돌아 묶은 폴더가 보이지 않는다. 남는 위험은 링크뿐이라 링크를 곳곳에 두고 본다.
 */
class PhoneFolderKeptTest {
    @TempDir Path dir;
    private Path files, phone;

    @BeforeEach void phone() throws IOException {
        files = Files.createDirectories(dir.resolve("files"));
        phone = Files.createDirectories(dir.resolve("phone"));
        Files.createDirectories(phone.resolve("Download"));
        Files.writeString(phone.resolve("Download/a.txt"), "폰의 파일");
    }

    @AfterEach void 폰의_파일은_늘_그대로다() throws IOException {
        assertEquals("폰의 파일", Files.readString(phone.resolve("Download/a.txt")));
    }

    /** 폰을 가리키는 링크를 여러 자리에 둔 우분투 */
    private Path ubuntu(String name) throws IOException {
        Path root = files.resolve(name);
        Files.createDirectories(root.resolve("home/ubuntu/work"));
        Files.writeString(root.resolve("home/ubuntu/work.txt"), "작업");
        Files.createSymbolicLink(root.resolve("sdcard"), phone);
        Files.createSymbolicLink(root.resolve("home/ubuntu/Phone"), phone);
        Files.createSymbolicLink(root.resolve("home/ubuntu/work/a.txt"), phone.resolve("Download/a.txt"));
        Files.createSymbolicLink(root.resolve("home/ubuntu/work/dl"), phone.resolve("Download"));
        return root;
    }

    private boolean has(String rel) { return Files.exists(files.resolve(rel)); }

    @Test void 우분투를_통째로_지울_때() throws IOException {
        GuestInstall.deleteTree(ubuntu("linuxfs").toFile());
        assertFalse(has("linuxfs"));
    }

    @Test void 초기화하고_다시_깔_때() throws IOException {
        ubuntu("linuxfs.install-old");
        Files.createDirectories(files.resolve("linuxfs/usr/bin"));
        Files.writeString(files.resolve(GuestInstall.SWAP_MARK), GuestInstall.WIPE);
        assertEquals(GuestInstall.Recovered.FINISHED, GuestInstall.recoverSwap(files.toFile(), true));
        assertFalse(has("linuxfs.install-old"));
    }

    @Test void 홈을_두고_다시_깔_때는_링크도_링크로_옮긴다() throws IOException {
        ubuntu("linuxfs.install-old");
        Files.createDirectories(files.resolve("linuxfs/var/lib/pocketop"));
        Files.writeString(files.resolve("linuxfs/var/lib/pocketop/base"), "ubuntu-base-26.04.1\n");
        ubuntuHome(files.resolve("linuxfs"));   // 새 우분투의 홈에도 링크가 있을 때 (지우고 옛 홈을 넣는다)
        Files.writeString(files.resolve(GuestInstall.SWAP_MARK), GuestInstall.KEEP_HOME);
        GuestInstall.recoverSwap(files.toFile(), true);
        assertFalse(has("linuxfs.install-old"));
        assertTrue(Files.isSymbolicLink(files.resolve("linuxfs/home/ubuntu/Phone")));
        assertEquals("작업", Files.readString(files.resolve("linuxfs/home/ubuntu/work.txt")));
    }

    private void ubuntuHome(Path root) throws IOException {
        Files.createDirectories(root.resolve("home/ubuntu"));
        Files.createSymbolicLink(root.resolve("home/ubuntu/Phone"), phone);
    }

    @Test void 백업으로_바꾸고_옛_우분투와_찌꺼기를_치울_때() throws IOException {
        ubuntu("linuxfs");
        ubuntu("linuxfs.old");   // 앞의 가져오기가 남긴 것
        ubuntu("import/linuxfs");
        ImportSwap.swap(files.toFile(), files.resolve("import").toFile(), root -> { });
        ImportSwap.commit(files.toFile());
        for (File f : ImportSwap.sweep(files.toFile())) Trees.removeTree(f);
        Trees.removeTree(files.resolve("import").toFile());
        Trees.removeTree(files.resolve(ImportSwap.OLD).toFile());
        assertTrue(has("linuxfs/home/ubuntu/work.txt"));
        assertFalse(has(ImportSwap.OLD));
    }

    @Test void 데스크탑을_깔다_남은_폴더를_치울_때() throws IOException {
        Path root = ubuntu("linuxfs");
        Path aside = root.resolve(DesktopPack.ASIDE);
        Files.createDirectories(aside);
        Files.createSymbolicLink(aside.resolve("phone"), phone);
        DesktopPack.clearAside(root.toFile());
        assertFalse(Files.exists(aside));
        Files.createSymbolicLink(aside, phone);   // 그 폴더 자신이 링크여도
        DesktopPack.clearAside(root.toFile());
        assertFalse(Files.isSymbolicLink(aside));
    }
}
