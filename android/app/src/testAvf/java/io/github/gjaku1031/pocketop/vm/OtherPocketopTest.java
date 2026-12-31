package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

class OtherPocketopTest {
    @Test void 막힌_것은_있는_것이고_거절은_없는_것이다() {
        assertTrue(OtherPocketop.there("Permission denied"));
        assertFalse(OtherPocketop.there("Connection refused"));
        assertFalse(OtherPocketop.there(null));
    }

    /** 지금 판이 이름을 바꾸면 여기서 안다 */
    @Test void 지금_판이_듣는_이름이다() throws IOException {
        String hook = new String(Files.readAllBytes(new File("src/hook/java/io/github/gjaku1031/pocketop/guest/HookGuest.java").toPath()), java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(1, hook.split("OPEN = \"" + OtherPocketop.NAME + "\";", -1).length - 1);
    }
}
