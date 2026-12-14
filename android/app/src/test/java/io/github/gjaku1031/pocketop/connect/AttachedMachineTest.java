package io.github.gjaku1031.pocketop.connect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Set;

/** 확장 ssh 로 붙은 머신 (#160). 쓰는 쪽은 extensions/ssh/lib/go */
class AttachedMachineTest {
    @TempDir File home;

    private void mark(int pid, String text, long at) throws IOException {
        File f = new File(home, AttachedMachine.EXTENSION + "/" + pid);
        f.getParentFile().mkdirs();
        Files.writeString(f.toPath(), text);
        assertTrue(f.setLastModified(at));
    }

    private String now(Integer... alive) { return AttachedMachine.extension(home, Set.of(alive)::contains); }

    @Test void 살아_있는_셸_가운데_마지막에_붙은_것() throws IOException {
        assertNull(now(1));
        mark(11, "dev phone\n", 1_000);
        mark(12, "box unknown\n", 3_000);
        mark(13, "home desktop\n", 2_000);
        assertEquals("box", now(11, 12, 13));
        assertEquals("home", now(11, 13), "죽은 셸의 표시는 보지 않는다");
        assertNull(now(99));
    }

    @Test void 우분투_안의_herdr_와_꼴이_틀린_이름은_머신이_아니다() throws IOException {
        mark(11, "-oProxyCommand=x phone\n", 1_000);
        assertNull(now(11));
        mark(12, "@local phone\n", 2_000);
        assertNull(now(11, 12));
    }

    @Test void 확장이_쓰는_자리와_꼴() throws IOException {
        File ext = new File("../../extensions/ssh");
        String path = Files.readString(new File(ext, "py/paths.py").toPath()), go = Files.readString(new File(ext, "lib/go").toPath());
        assertTrue(path.contains("\"" + new File(AttachedMachine.EXTENSION).getParent() + "\"") && path.contains("os.path.join(STATE, \"attached\")"));
        assertTrue(go.contains("mark=$state/attached/$$") && go.contains("printf '%s %s\\n' \"$me\""));
    }
}
