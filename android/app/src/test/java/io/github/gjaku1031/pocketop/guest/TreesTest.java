package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import io.github.gjaku1031.pocketop.backup.GuestTarTest;

/** 우분투 트리 지우기: UTF-8 이 아닌 이름·쓰기 권한 없는 폴더·밖을 가리키는 링크가 있어도 (#231 실기, F-30) */
class TreesTest {
    @TempDir Path dir;

    @Test
    void UTF8_이_아닌_이름이_든_stage_를_통째로_지우고_링크_너머는_건드리지_않는다() throws Exception {
        File outside = dir.resolve("outside").toFile();
        assertTrue(outside.mkdirs());
        Files.writeString(outside.toPath().resolve("keep"), "k");
        GuestTarTest.sh(dir.toFile(), "mkdir -p import/linuxfs/home/ubuntu/ro"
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
    void 얕은_경로는_거절한다() {
        assertThrows(IOException.class, () -> Trees.removeTree(new File("/")));
        assertThrows(IOException.class, () -> Trees.removeTree(new File("/data")));
    }
}
