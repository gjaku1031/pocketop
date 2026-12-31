package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.command.GuestPath;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

/** 지금 판의 우분투 파일: 앱 폴더 안의 rootfs */
class HookGuestTest {
    @TempDir Path tmp;

    private static String at(String guestPath) {
        return HookGuest.onPhone(new File("/data/files/linuxfs"), new File("/storage/emulated/0"), GuestPath.guest(Guest.HOME, guestPath)).getPath();
    }

    @Test void 게스트_경로를_폰_경로로() {
        assertEquals("/data/files/linuxfs/home/ubuntu/a.json", at("~/a.json"));
        assertEquals("/data/files/linuxfs/home/ubuntu/d/a.json", at("d/a.json"));
        assertEquals("/data/files/linuxfs/tmp/x", at("/tmp/x"));
        assertEquals("/storage/emulated/0/Download/Pocketop/b.pocketopbak", at("/sdcard/Download/Pocketop/b.pocketopbak"));
        assertEquals("/storage/emulated/0", at("/sdcard"));
        assertEquals("/data/files/linuxfs/sdcard2/x", at("/sdcard2/x"), "이름이 비슷한 다른 폴더");
        assertEquals("/data/files/linuxfs/etc/passwd", at("/tmp/../../../etc/passwd"), ".. 로 rootfs 밖으로 나가지 못한다");
    }

    /** 우분투의 설정 파일은 다른 폴더에 두고 링크로 잇는 사람이 많다. 링크는 우분투의 뿌리에서 본다 */
    @Test void 링크를_따라_읽고_못_읽으면_던진다() throws IOException {
        File root = tmp.toFile();
        Path home = Files.createDirectories(tmp.resolve("srv/fake")), ssh = Files.createDirectories(home.resolve(".ssh")), dots = Files.createDirectories(home.resolve("dots"));
        Path config = ssh.resolve("config");
        String path = "/srv/fake/.ssh/config";
        assertNull(HookGuest.read(root, path, 100, true), "없는 파일");
        Files.writeString(dots.resolve("ssh"), "Host fakebox\n");
        for (String to : new String[]{"/srv/fake/dots/ssh", "../dots/ssh"}) {
            Files.deleteIfExists(config);
            Files.createSymbolicLink(config, Path.of(to));
            assertEquals("Host fakebox\n", new String(HookGuest.read(root, path, 100, true)), to);
        }
        assertThrows(IOException.class, () -> HookGuest.read(root, path, 100, false), "바꿔치기할 수 있는 자리면 링크를 거절한다");
        assertThrows(IOException.class, () -> HookGuest.read(root, path, 5, true), "너무 크다");
    }

    @Test void 폴더가_링크여도_따라_읽는다() throws IOException {
        Files.writeString(Files.createDirectories(tmp.resolve("srv/dots")).resolve("config"), "Host a\n");
        Files.createDirectories(tmp.resolve("srv/fake"));
        Files.createSymbolicLink(tmp.resolve("srv/fake/.ssh"), Path.of("/srv/dots"));
        assertEquals("Host a\n", new String(HookGuest.read(tmp.toFile(), "/srv/fake/.ssh/config", 100, true)));
    }

    @Test void 비밀은_앱만_읽고_다시_두면_바뀐다() throws IOException {
        File f = tmp.resolve("run/pocketop.token").toFile();
        for (String secret : new String[]{"하나", "둘"}) {
            GuestFiles.putSecret(f, secret.getBytes());
            assertArrayEquals(secret.getBytes(), Files.readAllBytes(f.toPath()));
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())));
        }
        assertEquals(1, f.getParentFile().list().length, "임시 파일이 남지 않는다");
    }

    @Test void 주소를_여는_스크립트가_이_이름의_소켓에_붙는다() throws IOException {
        assertTrue(HookGuest.OPEN.startsWith("pocketop-"), "폰 전체에 하나인 이름이다");
        assertTrue(Files.readString(Path.of("../../guest/assets/linux/pocketop-open")).contains("\"\\0" + HookGuest.OPEN + "\""));
    }
}
