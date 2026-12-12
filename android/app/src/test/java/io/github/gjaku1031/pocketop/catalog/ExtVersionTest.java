package io.github.gjaku1031.pocketop.catalog;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ExtVersionTest {
    @Test void 수로_견준다() {
        String[] up = {"0.0.1", "0.0.9", "0.0.10", "0.1.0", "1.0.0", "1.2.0", "1.10.0", "2.0.0", "99999999999999999999.0.0"};
        for (int i = 1; i < up.length; i++) assertTrue(ExtVersion.of(up[i - 1]).compareTo(ExtVersion.of(up[i])) < 0, up[i]);
        assertTrue(ExtVersion.of("1.2.3").compareTo(ExtVersion.of("1.2.3")) == 0);
    }

    @Test void 꼴이_아니면_null() {
        for (String s : new String[]{null, "", "1.0", "v1.0.0", "1.0.0-beta", "01.0.0", "1.0.0\n", "1.0.0.x", "１.0.0", "1.0." + "9".repeat(40)}) assertNull(ExtVersion.of(s), s);
    }
}
