package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;


/** 우분투 트리 지우기: UTF-8 이 아닌 이름·쓰기 권한 없는 폴더·밖을 가리키는 링크가 있어도 (#231 실기, F-30) */
class TreesTest {
    @TempDir Path dir;

    @Test
    void UTF8_이_아닌_이름이_든_stage_를_통째로_지우고_링크_너머는_건드리지_않는다() throws Exception {
        File outside = dir.resolve("outside").toFile();
        assertTrue(outside.mkdirs());
        Files.writeString(outside.toPath().resolve("keep"), "k");
        sh(dir.toFile(), "mkdir -p import/linuxfs/home/ubuntu/ro"
                + " && printf x > \"import/linuxfs/home/ubuntu/$(printf 'a\\377b')\""
                + " && mkdir \"import/linuxfs/home/ubuntu/$(printf 'd\\300\\055')\""
                + " && printf y > import/linuxfs/home/ubuntu/ro/f && chmod 555 import/linuxfs/home/ubuntu/ro"   // 0555 폴더 안
                + " && ln -s \"$PWD/outside\" import/linuxfs/out");
        File stage = dir.resolve("import").toFile();

        Trees.removeTree(stage);

        assertFalse(Files.exists(stage.toPath()), "stage 가 남음");
        assertTrue(Files.exists(outside.toPath().resolve("keep")), "링크가 가리키던 밖의 파일은 그대로");
        Trees.removeTree(stage);   // 없으면 그대로
    }

    @Test
    void 가는_길의_폴더가_폰을_가리키는_링크면_지우지_않는다() throws Exception {
        Files.createDirectories(dir.resolve("phone/old"));
        Files.writeString(dir.resolve("phone/old/photo.jpg"), "사진");
        java.util.List<String> phone = java.util.List.of(dir.resolve("phone").toRealPath().toString());
        Path root = dir.resolve("files/linuxfs");
        // 사용자가 rootfs 의 폴더를 폰으로 옮기고 링크로 이어 두었다
        Files.createDirectories(root.resolve("usr"));
        Files.createSymbolicLink(root.resolve("usr/local"), dir.resolve("phone"));
        assertThrows(IOException.class, () -> Trees.removeTree(root.resolve("usr/local/old").toFile(), phone));
        assertThrows(IOException.class, () -> Trees.removeTree(dir.resolve("phone").toFile(), phone));
        assertTrue(Files.exists(dir.resolve("phone/old/photo.jpg")));
        Trees.removeTree(root.resolve("usr/local").toFile(), phone);   // 링크 자신은 링크만 지운다
        assertFalse(Files.isSymbolicLink(root.resolve("usr/local")));
        assertTrue(Files.exists(dir.resolve("phone/old/photo.jpg")));
    }

    @Test
    void 폰_저장소의_경로는_거절한다() {
        for (String p : new String[]{"/storage/emulated/0/Download/x", "/sdcard/Download/x", "/mnt/user/0/emulated/0/x", "/data/media/0/x"})
            assertThrows(IOException.class, () -> Trees.removeTree(new File(p)), p);
    }

    @Test
    void 얕은_경로는_거절한다() {
        assertThrows(IOException.class, () -> Trees.removeTree(new File("/")));
        assertThrows(IOException.class, () -> Trees.removeTree(new File("/data")));
    }

    private static void sh(File cwd, String script) throws Exception {
        Process p = new ProcessBuilder("bash", "-c", script).directory(cwd).inheritIO().start();
        assertEquals(0, p.waitFor());
    }
}
