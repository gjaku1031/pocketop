package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;


import org.junit.jupiter.api.Test;

import java.util.List;

/** 명령 remote: 여는 것은 개발자 옵션 + 폰 허용, 통로로 온 부름은 열지 못함, 닫기·상태는 늘. 통로의 부름도 같은 문을 지난다 */
class RemoteCommandsTest {
    final TestCatalog t = new TestCatalog();

    @Test void 열기는_개발자_옵션과_폰_허용_뒤에() {
        assertEquals(Exit.DEVELOPER_OFF, t.run(Entrance.GUEST, "remote", "open", "dev").reply().exit);
        t.developer = true;
        Reply denied = t.run(Entrance.GUEST, "remote", "open", "dev").reply();
        assertEquals(Exit.DENIED, denied.exit, denied.text);
        assertTrue(t.remoteDid.isEmpty(), "허용 전에는 우분투에 닿지 않는다");
        String msg = t.phone.messages.get(0);
        assertTrue(msg.contains("우분투의 프로그램이") && msg.contains("\"dev\"") && msg.contains("60분"), msg);
        t.phone.allow = true;
        Reply ok = t.run(Entrance.GUEST, "remote", "open", "dev", "15").reply();
        assertEquals(Exit.OK, ok.exit, ok.text);
        assertEquals(List.of("start dev 900", "shown dev"), t.remoteDid);
    }

    @Test void 옵션처럼_보이는_이름과_넘는_시간은_묻기_전에_거절한다() {
        t.developer = true;
        t.phone.allow = true;
        for (String[] argv : new String[][]{{"remote", "open", "-oProxyCommand=touch x"}, {"remote", "open", "a b"}, {"remote", "open", "dev", "721"}, {"remote", "open", "dev", "0"}}) {
            Reply r = t.run(Entrance.GUEST, argv).reply();
            assertTrue(r.error, String.join(" ", argv) + " → " + r.text);
        }
        assertTrue(t.phone.asked.isEmpty(), "폰에 묻지 않는다");
        assertTrue(t.remoteDid.isEmpty());
    }

    @Test void 통로로_온_부름은_통로를_열지_못한다() {
        t.developer = true;
        t.phone.allow = true;
        Reply r = t.run(Entrance.REMOTE, "remote", "open", "other").reply();
        assertTrue(r.error, r.text);
        assertTrue(t.phone.asked.isEmpty());
        assertTrue(t.remoteDid.isEmpty());
    }

    @Test void 닫기와_상태는_늘_된다() {
        t.developer = true;
        t.phone.allow = true;
        t.run(Entrance.GUEST, "remote", "open", "dev");
        t.developer = false;
        Reply status = t.run(Entrance.REMOTE, "remote", "status").reply();
        assertEquals(Exit.OK, status.exit, status.text);
        assertTrue(status.text.contains("dev"), status.text);
        Reply close = t.run(Entrance.REMOTE, "remote", "close").reply();
        assertEquals(Exit.OK, close.exit, close.text);
        assertTrue(t.remoteDid.contains("stop dev") && t.remoteDid.contains("hidden"));
        assertEquals(Exit.OK, t.run(Entrance.GUEST, "remote", "close").reply().exit, "닫힌 것을 다시 닫아도 된다");
    }

    @Test void 통로의_부름도_같은_등급이고_허용_창은_서버를_말한다() {
        assertEquals(Exit.DEVELOPER_OFF, t.run(Entrance.REMOTE, "settings", "set", "phoneTextSize", "20").reply().exit);
        t.developer = true;
        assertEquals(Exit.OK, t.run(Entrance.REMOTE, "settings", "set", "phoneTextSize", "20").reply().exit);
        Reply r = t.run(Entrance.REMOTE, "settings", "reset-all").reply();
        assertEquals(Exit.DENIED, r.exit, r.text);
        String msg = t.phone.messages.get(0);
        assertTrue(msg.startsWith("서버 \"dev\"에서 하려는 작업:"), msg);
        assertEquals(Exit.NOT_A_COMMAND, t.run(Entrance.REMOTE, "developer", "on").reply().exit);
    }

    @Test void 통로로_온_부름의_비밀값은_폰의_입력_창에만_묻고_창에_서버를_보인다() throws Exception {
        char[] got = Commands.phoneIo(t.phone, Entrance.REMOTE, "dev", p -> { }).secret("업데이트 토큰", "GitHub 토큰");
        assertEquals(null, got);
        assertEquals(List.of("secret 업데이트 토큰"), t.phone.asked);
        assertTrue(t.phone.messages.get(0).startsWith("서버 \"dev\"에서 요청함") && t.phone.messages.get(0).endsWith("GitHub 토큰"), t.phone.messages.get(0));
    }
}
