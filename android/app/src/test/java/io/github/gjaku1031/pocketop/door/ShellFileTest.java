package io.github.gjaku1031.pocketop.door;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

/** 셸 폴더의 작은 글 파일: 권한, 갈아 쓰기, 못 읽을 때 */
class ShellFileTest {
    @TempDir Path dir;

    private String mode(File f) throws IOException { return PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())); }

    @Test void 준_권한으로_갈아_쓰고_옆_파일을_남기지_않는다() throws IOException {
        File f = dir.resolve("a.port").toFile();
        ShellFile.write(f, "40123\n", ShellFile.ALL_READ);
        assertEquals("rw-r--r--", mode(f));
        assertEquals("40123", ShellFile.read(f));
        // 끊긴 상주가 남긴 옆 파일이 넓은 권한이어도 그 권한을 물려받지 않는다
        Files.write(dir.resolve("a.port.tmp"), "남은 것".getBytes());
        ShellFile.write(f, "비밀\n", ShellFile.SHELL_ONLY);
        assertEquals("rw-------", mode(f));
        assertEquals("비밀", ShellFile.read(f));
        assertArrayEquals(new String[]{"a.port"}, dir.toFile().list());
    }

    @Test void 없거나_못_쓰는_자리() {
        assertNull(ShellFile.read(dir.resolve("없음").toFile()));
        assertNull(ShellFile.read(dir.toFile()));
        assertThrows(IOException.class, () -> ShellFile.write(dir.resolve("없는/a").toFile(), "a", ShellFile.ALL_READ));
    }
}
