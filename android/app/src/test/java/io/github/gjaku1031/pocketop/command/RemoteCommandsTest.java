package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;


import org.junit.jupiter.api.Test;

import java.util.List;

/** 명령 remote: 여는 것은 개발자 옵션 + 폰 허용, 통로로 온 부름은 열지 못함, 닫기·상태는 늘. 통로의 부름은 허용 목록 안에서 같은 문을 지나고, 폰에 창을 띄우지 않는다 */
class RemoteCommandsTest {
    final TestCatalog t = new TestCatalog();

    @Test void 열기는_개발자_옵션과_폰_허용_뒤에() {
        assertEquals(Exit.DEVELOPER_OFF, t.run(Entrance.GUEST, "remote", "open", "dev").reply().exit);
        t.developer = true;
        Reply denied = t.run(Entrance.GUEST, "remote", "open", "dev").reply();
        assertEquals(Exit.DENIED, denied.exit, denied.text);
        assertTrue(t.remoteDid.isEmpty(), "허용 전에는 우분투에 닿지 않는다");
        String msg = t.phone.messages.get(0);
        assertTrue(msg.contains("우분투의 프로그램이") && msg.contains("\"dev\"") && msg.contains("닫을 때까지(폰 알림의 닫기"), "분을 주지 않으면 닫을 때까지: " + msg);
        assertTrue(msg.contains("실제로 닿을 곳: \"me@192.0.2.10:22\"") && msg.contains("묻지 않고"), "닿을 곳과 묻지 않고 도는 것을 보인다: " + msg);
        t.phone.allow = true;
        Reply ok = t.run(Entrance.GUEST, "remote", "open", "dev", "15").reply();
        assertEquals(Exit.OK, ok.exit, ok.text);
        assertEquals(List.of("start dev 900", "shown dev"), t.remoteDid);
        assertEquals("me@192.0.2.10:22", t.remoteTo, "창에 보인 곳을 통로 프로그램에 준다");
        assertTrue(t.phone.messages.get(1).contains("15분 동안"), t.phone.messages.get(1));
        assertTrue(t.run(Entrance.GUEST, "remote", "status").reply().text.contains("min left"));
        t.run(Entrance.GUEST, "remote", "close");
        Reply open = t.run(Entrance.GUEST, "remote", "open", "dev").reply();
        assertEquals(Exit.OK, open.exit, open.text);
        assertTrue(open.text.contains("until closed"), open.text);
        assertTrue(t.remoteDid.contains("start dev 0"), "분을 주지 않으면 한도 없음: " + t.remoteDid);
        assertTrue(t.run(Entrance.GUEST, "remote", "status").reply().text.contains("no time limit"));
        t.run(Entrance.GUEST, "remote", "close");
        assertEquals(Exit.OK, t.run(Entrance.GUEST, "remote", "open", "dev", "--minutes", "5").reply().exit);
        assertTrue(t.remoteDid.contains("start dev 300"), "--minutes 를 줄 때만 한도: " + t.remoteDid);
    }

    @Test void 통로_밖의_것이_설정된_Host_는_묻기_전에_거절한다() {
        t.developer = true;
        t.phone.allow = true;
        t.remoteResolves = null;
        Reply r = t.run(Entrance.GUEST, "remote", "open", "dev").reply();
        assertTrue(r.error && r.text.contains("remoteforward"), r.text);
        assertTrue(t.phone.asked.isEmpty());
        assertTrue(t.remoteDid.isEmpty());
    }

    @Test void 폰의_파일과_기록을_다루는_명령은_통로로_부를_수_없다() {
        t.developer = true;
        t.phone.allow = true;
        String[][] phoneOnly = {{"settings", "export", "~/.ssh/config"}, {"settings", "import", "~/x.json"},
                {"backup", "import", "~/b.tar"}, {"backup", "export"}, {"backup", "check"},
                {"log", "read", "app"}, {"log", "export"}, {"remote", "open", "other"},
                {"stream", "pair", "192.0.2.5"}, {"stream", "address", "add", "192.0.2.5"}};
        for (String[] argv : phoneOnly) {
            Reply r = t.run(Entrance.REMOTE, argv).reply();
            assertEquals(Exit.NOT_FROM_SERVER, r.exit, String.join(" ", argv) + " → " + r.text);
            assertTrue(r.text.contains("can’t be run from a server"), r.text);
            assertTrue(t.run(Entrance.GUEST, argv).reply().exit != Exit.NOT_FROM_SERVER, "우분투에서는 된다: " + String.join(" ", argv));
        }
        t.phone.asked.clear();
        t.run(Entrance.REMOTE, "settings", "export", "~/x");
        assertTrue(t.phone.asked.isEmpty(), "묻지도 않는다");
    }

    @Test void 통로가_닫힌_뒤에_온_부름은_돌지_않는다() {
        t.developer = true;
        t.stored.put("mouseSpeed", 2f);
        t.remoteLive = false;   // 줄을 서는 동안 시간 한도·닫기로 닫혔다고 친다 (몸통 바로 전에 본다)
        Reply r = t.run(Entrance.REMOTE, "settings", "set", "mouseSpeed", "3").reply();
        assertTrue(r.error && r.text.contains("tunnel closed"), r.text);
        assertEquals(2f, t.stored.get("mouseSpeed"), "그대로");
    }

    @Test void 서버에서_온_알림은_앞에_서버_이름이_붙는다() {
        assertEquals(Exit.OK, t.run(Entrance.REMOTE, "notify", "빌드 끝").reply().exit);
        assertTrue(t.shown.get(0).startsWith("서버 dev: 빌드 끝|"), t.shown.toString());
        t.run(Entrance.GUEST, "notify", "그냥");
        assertTrue(t.shown.get(1).startsWith("그냥|"), t.shown.toString());
    }

    @Test void 서버는_알림의_그림을_내용으로만_보내고_경로는_열리지_않는다() {
        assertEquals(Exit.OK, t.run(Entrance.REMOTE, "notify", "빌드 끝", "--icon", io.github.gjaku1031.pocketop.notify.PictureTest.png(64, 64)).reply().exit);
        assertEquals(Exit.USAGE, t.run(Entrance.REMOTE, "notify", "빌드 끝", "--icon", "/etc/hostname").reply().exit);
        assertEquals(1, t.shown.size(), t.shown.toString());
    }

    @Test void 서버는_알림에_누르면_돌_명령을_달_수_없다() {
        t.developer = true;
        assertEquals(Exit.NOT_FROM_SERVER, t.run(Entrance.REMOTE, "notify", "빌드 끝", "--tap", "true").reply().exit);
        assertEquals(Exit.NOT_FROM_SERVER, t.run(Entrance.REMOTE, "notify", "빌드 끝", "tap=true").reply().exit);
        assertTrue(t.shown.isEmpty(), t.shown.toString());
        assertEquals(Exit.OK, t.run(Entrance.GUEST, "notify", "빌드 끝", "--tap", "ssh dev focus 3").reply().exit);
        assertEquals("빌드 끝||null|ssh dev focus 3", t.shown.get(0));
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
        assertEquals(Exit.NOT_FROM_SERVER, r.exit, r.text);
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

    @Test void 통로의_부름도_같은_등급이고_폰_허용이_필요한_것은_묻지_않고_거절한다() {
        assertEquals(Exit.DEVELOPER_OFF, t.run(Entrance.REMOTE, "settings", "set", "mouseSpeed", "2").reply().exit);
        t.developer = true;
        t.phone.allow = true;
        assertEquals(Exit.OK, t.run(Entrance.REMOTE, "settings", "set", "mouseSpeed", "2").reply().exit);
        for (String[] argv : new String[][]{{"settings", "reset-all"}, {"update", "install"}, {"ubuntu", "replace"}, {"camera", "on"}, {"ubuntu", "desktop", "remove"}}) {
            Reply r = t.run(Entrance.REMOTE, argv).reply();
            assertEquals(Exit.NOT_FROM_SERVER, r.exit, String.join(" ", argv) + " → " + r.text);
        }
        assertEquals(Exit.NOT_A_COMMAND, t.run(Entrance.REMOTE, "developer", "on").reply().exit);
        assertTrue(t.phone.asked.isEmpty(), "폰에 창을 띄우지 않는다: " + t.phone.asked);
    }

    @Test void 서버에서는_켜려면_허용이_필요한_열쇠와_위험한_열쇠를_바꾸지_못한다() {
        t.developer = true;
        t.phone.allow = true;
        t.stored.put("shellInput", "off");
        for (String[] kv : new String[][]{{"shellInput", "on"}, {"shellInput", "off"}, {"updateChannel", "dev"}, {"autoStart", "on"},
                {"language", "en"}, {"pacesetter", "off"}, {"monitorHz", "60"}, {"cameraFacing", "off"}, {"micDevice", "mute"}}) {
            Reply r = t.run(Entrance.REMOTE, "settings", "set", kv[0], kv[1]).reply();
            assertEquals(Exit.NOT_FROM_SERVER, r.exit, kv[0] + " → " + r.text);
            assertTrue(r.text.contains(kv[0]) && r.text.contains("can’t be changed from a server"), r.text);
            assertEquals(Exit.NOT_FROM_SERVER, t.run(Entrance.REMOTE, "settings", "reset", kv[0]).reply().exit, kv[0]);
        }
        assertEquals(Exit.NOT_A_COMMAND, t.run(Entrance.REMOTE, "settings", "set", "wirelessDebugging", "on").reply().exit, "명령으로 안 되는 열쇠는 그 안내 그대로");
        assertTrue(t.phone.asked.isEmpty(), t.phone.asked.toString());
        assertEquals("off", t.stored.get("shellInput"));
        assertEquals(Exit.OK, t.run(Entrance.REMOTE, "settings", "set", "hangulToggle", "off").reply().exit, "입력 열쇠는 된다");
        assertEquals(Exit.OK, t.run(Entrance.GUEST, "settings", "set", "autoStart", "on").reply().exit, "우분투에서는 그대로");
    }

    @Test void 통로로_온_부름은_비밀값_창도_띄우지_않는다() throws Exception {
        char[] got = Commands.phoneIo(t.phone, Entrance.REMOTE, "dev", p -> { }).secret("업데이트 토큰", "GitHub 토큰");
        assertEquals(null, got);
        assertTrue(t.phone.asked.isEmpty(), t.phone.asked.toString());
    }
}
