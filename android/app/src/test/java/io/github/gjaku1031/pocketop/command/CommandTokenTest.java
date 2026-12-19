package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;

/** 명령 소켓의 첫 줄 */
class CommandTokenTest {
    @TempDir File dir;

    @Test void 파일의_토큰으로_인사하면_받고_다르면_받지_않는다() throws Exception {
        CommandToken a = new CommandToken();
        File f = new File(dir, "pocketop.token");
        a.write(f);
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())));
        String token = new String(Files.readAllBytes(f.toPath())).trim();
        assertTrue(a.check("pocketop 1 " + token));
        assertFalse(a.check("pocketop 1 " + token + "x"));
        assertFalse(a.check("pocketop 2 " + token));
        assertFalse(a.check(null));
        assertFalse(new CommandToken().check("pocketop 1 " + token), "앱이 다시 뜨면 토큰이 바뀐다");
    }
}
