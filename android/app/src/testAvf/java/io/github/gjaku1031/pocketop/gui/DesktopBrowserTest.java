package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.guest.GuestCommand;
import io.github.gjaku1031.pocketop.guest.NoGuest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** 주소가 바뀌지 않고 가는지, 멎은 스크립트가 다음 주소를 막지 않는지. 진짜 데스크탑에서 보는 것은 {@code vm/session/terminal/desktop-test.sh} */
@Timeout(30)
class DesktopBrowserTest {
    /** 스크립트마다 이 셸의 프로그램을 차례로 돌린다 */
    private static final class Desk extends NoGuest {
        final BlockingQueue<String> scripts = new LinkedBlockingQueue<>();
        final BlockingQueue<Process> started = new LinkedBlockingQueue<>();

        @Override public boolean desktopUp() { return true; }
        @Override public Process start(GuestCommand c) throws IOException {
            Process p = new ProcessBuilder("sh", "-c", scripts.remove()).start();
            started.add(p);
            return p;
        }
    }

    @Test void systemdLeavesTheAddressAlone() {
        String url = "https://example.com/?a=${HOME}&b=$$x&c=%h";
        List<String> argv = DesktopBrowser.unit("/run/pocketop/bin/pocketop-browser", url);
        assertTrue(argv.indexOf("--expand-environment=no") < argv.indexOf("--"));
        assertEquals(List.of("--", "/run/pocketop/bin/pocketop-browser", url), argv.subList(argv.indexOf("--"), argv.size()));
    }

    @Test void aStuckScriptDoesNotBlockTheNext() throws Exception {
        Desk desk = new Desk();
        BlockingQueue<Boolean> shown = new LinkedBlockingQueue<>();
        DesktopBrowser b = new DesktopBrowser(desk, shown::add, 1000, 500);
        desk.scripts.addAll(List.of("exec sleep 60", "exit 0"));
        b.open("");
        b.open("");
        assertFalse(shown.poll(10, TimeUnit.SECONDS));
        assertTrue(shown.poll(10, TimeUnit.SECONDS));
        assertTrue(desk.started.remove().waitFor(5, TimeUnit.SECONDS));   // 멎은 것은 끊었다
    }
}
