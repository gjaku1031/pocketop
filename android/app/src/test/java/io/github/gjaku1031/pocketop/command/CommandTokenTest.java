package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 명령 소켓의 첫 줄 */
class CommandTokenTest {
    @Test void 파일의_토큰으로_인사하면_받고_다르면_받지_않는다() throws Exception {
        CommandToken a = new CommandToken();
        String token = new String(a.file()).trim();
        assertTrue(a.check("pocketop 1 " + token));
        assertFalse(a.check("pocketop 1 " + token + "x"));
        assertFalse(a.check("pocketop 2 " + token));
        assertFalse(a.check(null));
        assertFalse(new CommandToken().check("pocketop 1 " + token), "앱이 다시 뜨면 토큰이 바뀐다");
    }
}
