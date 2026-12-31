package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** {@code pocketop port …}: 등급과, 앱의 서비스가 아직 뜨지 않았을 때의 답. 여는 것은 PhonePortsTest 와 vm/session/net/test.sh 가 본다 */
class PortCommandsTest {
    private final TestCatalog t = new TestCatalog();

    @Test void 보기와_닫기는_늘_되고_여는_것은_개발자_옵션이_있어야_한다() {
        PortCommands.use(null);
        String none = "Ports are not ready yet: open Pocketop on the phone";
        assertEquals(none, t.run(Entrance.GUEST, "port", "status").reply().text);
        assertEquals(none, t.run(Entrance.GUEST, "port", "close").reply().text);
        assertTrue(t.run(Entrance.GUEST, "port", "open", "22").reply().text.contains("Developer options"));
        t.developer = true;
        assertEquals(none, t.run(Entrance.GUEST, "port", "open", "22").reply().text);
    }

    @Test void 서버에서는_아무것도_되지_않는다() {
        t.developer = true;
        for (String c : new String[] {"status", "open", "close"}) assertTrue(t.run(Entrance.REMOTE, "port", c).reply().error, c);
    }
}
