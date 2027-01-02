package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.settings.ServerLocked;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * 원격 통로(서버)의 입구는 기본 거부 + 허용 목록이다 (docs/REMOTE.md, {@link Command#fromServer}).
 * 새 명령은 표시를 달지 않는 한 서버에서 끝 8. 새 명령이 경로를 글 인자({@code str}/{@code optStr})로 받으면 여기서 걸린다: 경로는 {@link Command#path}/{@link Command#optPath} 로 선언한다.
 */
class FromServerTest {
    /** 경로나 밖의 주소를 받는 것처럼 보이는 인자 이름 (주소를 받으면 서버가 고른 곳으로 폰이 붙는다) */
    static final Pattern PATHLIKE = Pattern.compile("(?i).*(path|file|dir|folder|dest|out|font|theme|image|address|addr|host|url|server).*");

    @Test void 경로처럼_보이는_인자를_받는_명령은_서버에서_안_된다() {
        for (Command c : new TestCatalog().commands.all())
            for (Command.Param p : c.params()) {
                boolean looks = PATHLIKE.matcher(p.name).matches() || p.description.contains("경로") || p.description.contains("파일");   // 주소는 이름으로만 본다: 설명에 "주소" 가 있어도 목록에서 고르는 stream pc remove 는 밖에 붙지 않는다
                if (looks) assertFalse(c.isFromServer(), c.cli() + " 의 인자 " + p.name + " 는 경로나 주소로 보인다: 서버 허용 표시를 달지 않는다");
            }
    }

    @Test void 서버에서_되는_명령의_목록() {
        Set<String> got = new TreeSet<>();
        for (Command c : new TestCatalog().commands.all()) if (c.isFromServer()) got.add(c.cli());
        // 바꾸면 docs/REMOTE.md 의 허용 목록과 함께 (서버에서 무엇이 되는지를 사람이 정한다)
        assertEquals(new TreeSet<>(Set.of("audio status", "audio use", "audio volume", "camera off", "camera status", "capture status",
                "desktop open", "developer off", "help", "job list", "job stop", "mic off", "mic status", "monitor status", "notify",
                "pacesetter apply", "pacesetter status", "remote close", "remote status", "second-screen off", "second-screen status", "settings get", "settings list", "settings reset",
                "settings set", "side", "status", "stream close", "stream open", "stream set", "stream status", "terminal close", "tile list",
                "ubuntu replace stop", "ubuntu status", "update status", "wine status")), got);
    }

    /** 새 설정은 둘 가운데 하나에 적어야 지나간다: 서버가 바꿔도 되는지를 사람이 정한다 (docs/REMOTE.md 의 열쇠 목록과 함께) */
    @Test void 서버에서_바꿀_수_있는_설정과_없는_설정의_목록() {
        Set<String> open = new TreeSet<>(), closed = new TreeSet<>();
        for (String k : SettingsCommands.keys()) (ServerLocked.locked(k) ? closed : open).add(k);
        assertEquals(new TreeSet<>(Set.of("phoneTextSize", "cursorScale", "mouseSpeed", "termFont", "hangulToggle", "keepAwake", "cameraOrientation", "phoneColor", "termTheme")), open);
        assertEquals(new TreeSet<>(Set.of("autoStart", "cameraFacing", "language", "micDevice", "monitorHz", "pacesetter", "phoneFiles", "phoneScreenOff",
                "shellInput", "updateChannel", "videoDecode", "videoEncode", "wirelessAutoOff", "wirelessDebugging")), closed);
    }

    @Test void 서버는_영상_해독을_바꾸지도_되돌리지도_못한다() {
        TestCatalog t = new TestCatalog();
        t.developer = true;
        for (String[] argv : new String[][]{{"settings", "set", "videoDecode", "on"}, {"settings", "set", "videoDecode", "off"}, {"settings", "reset", "videoDecode"}})
            assertEquals(Exit.NOT_FROM_SERVER, t.run(Entrance.REMOTE, argv).reply().exit, String.join(" ", argv));
        assertTrue(t.touched.isEmpty(), t.touched.toString());
    }

    @Test void 문서의_거절_목록에_빠진_명령과_설정이_없다() throws java.io.IOException {
        String doc = java.nio.file.Files.readString(new java.io.File("../../docs/REMOTE.md").toPath());
        String refused = doc.substring(doc.indexOf("### 서버에서 안 되는 것과 까닭"), doc.indexOf("판단이 서지 않는 열쇠는"));
        for (Command c : new TestCatalog().commands.all())
            if (!c.isFromServer() && c.grade().onCommandLine()) assertTrue(refused.contains("`" + c.cli() + "`"), "docs/REMOTE.md 의 거절 표에 없음: " + c.cli());
        for (String k : SettingsCommands.keys())
            assertEquals(ServerLocked.locked(k), refused.contains("`" + k + "`"), "docs/REMOTE.md 의 열쇠 목록과 다름: " + k);
    }

    @Test void 표시가_없는_명령은_모두_서버에서_끝_8_이고_폰에_닿지_않는다() {
        TestCatalog t = new TestCatalog();
        t.developer = true;
        t.phone.allow = true;
        int refused = 0;
        for (Command c : t.commands.all()) {
            if (c.isFromServer()) continue;
            Reply r = t.run(Entrance.REMOTE, c.cli().split(" ")).reply();
            // 명령으로 안 되는 것(developer on 등)은 서버에서도 끝 6 으로 먼저 안내한다
            Exit want = c.grade() == null || !c.grade().onCommandLine() ? Exit.NOT_A_COMMAND : Exit.NOT_FROM_SERVER;
            assertEquals(want, r.exit, c.cli() + " → " + r.text);
            refused++;
        }
        assertTrue(refused > 40, "거절한 명령 " + refused);
        assertTrue(t.phone.asked.isEmpty(), "폰에 묻지 않는다: " + t.phone.asked);
        assertTrue(t.remoteDid.isEmpty(), t.remoteDid.toString());
    }

    @Test void 폰_허용이나_경로_인자가_있는_명령에는_서버_허용_표시를_달_수_없다() {
        assertThrows(IllegalStateException.class, () -> Command.of("x_a", "a").fromServer().dangerous());
        assertThrows(IllegalStateException.class, () -> Command.of("x_b", "b").dangerous().fromServer());
        assertThrows(IllegalStateException.class, () -> Command.of("x_c", "c").grade(Grade.PHONE).fromServer());
        assertThrows(IllegalStateException.class, () -> Command.of("x_e", "e").fromServer().path("path", "읽을 파일"));
        assertThrows(IllegalStateException.class, () -> Command.of("x_f", "f").optPath("path", "읽을 파일").fromServer());
        for (Command c : new TestCatalog().commands.all())
            if (c.isFromServer()) assertFalse(c.isDangerous() || c.takesPath(), c.cli());
    }

    @Test void 통로에서만_거절하고_다른_입구는_그대로() {
        Gate gate = Gate.DEVELOPER_ON;
        Command c = Command.of("x_read", "읽기").grade(Grade.DEVELOPER);
        assertEquals(Exit.NOT_FROM_SERVER, gate.refuse(c, Entrance.REMOTE).exit, "표시가 없으면 서버 거부");
        for (Entrance e : new Entrance[]{Entrance.GUEST, Entrance.ADB, Entrance.SCREEN}) assertEquals(null, gate.refuse(c, e), e.name());
        assertEquals(null, gate.refuse(Command.of("x_ok", "읽기").grade(Grade.DEVELOPER).fromServer(), Entrance.REMOTE));
    }
}
