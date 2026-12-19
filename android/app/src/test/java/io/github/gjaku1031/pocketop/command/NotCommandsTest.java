package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.mcp.Call;
import io.github.gjaku1031.pocketop.mcp.Command;
import io.github.gjaku1031.pocketop.mcp.Commands;
import io.github.gjaku1031.pocketop.mcp.Reply;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

/** "명령 없음" 넷은 어떤 입구로도, 설정 키로 돌아서도 되지 않는다 (ADR-0070) */
class NotCommandsTest {
    static final Entrance[] OUTSIDE = {Entrance.GUEST, Entrance.ADB, Entrance.MCP};
    final TestCatalog t = new TestCatalog();

    NotCommandsTest() {
        t.developer = true;   // 개발자 옵션을 켜고 폰에서 허용해도 안 된다
        t.phone.allow = true;
    }

    Reply direct(String name, Entrance from, JSONObject args) {
        Command c = t.commands.find(name);
        return t.commands.run(new Call(c, args, Commands.phoneIo(t.phone, from, x -> { })));
    }

    @Test void 개발자_옵션_켜기는_어느_입구로도_안_된다() throws Exception {
        for (Entrance e : OUTSIDE) {
            Exchange.Result r = t.run(e, "developer", "on");
            assertEquals(Exit.NOT_A_COMMAND, r.reply().exit, e.name());
            assertTrue(r.reply().text.contains("설정 > 업데이트와 정보 > 개발자 옵션"), r.reply().text);
            assertEquals(Exit.NOT_A_COMMAND, direct("developer_on", e, new JSONObject()).exit, "MCP 이름으로 바로 불러도: " + e);
        }
        assertTrue(t.devSwitch.isEmpty(), t.devSwitch.toString());
        assertTrue(t.phone.asked.isEmpty(), "폰에 묻지도 않는다");
        assertEquals(Exit.OK, direct("developer_on", Entrance.SCREEN, new JSONObject()).exit, "화면은 된다");
    }

    @Test void 무선_디버깅_켜기는_명령으로도_설정_키로도_안_된다() throws Exception {
        t.stored.put(PocketopSettings.WIRELESS_USE, "off");
        for (Entrance e : OUTSIDE) {
            assertEquals(Exit.NOT_A_COMMAND, t.run(e, "wireless", "on").reply().exit, e.name());
            assertEquals(Exit.NOT_A_COMMAND, t.run(e, "settings", "set", "wirelessDebugging", "on").reply().exit, e.name());
            assertEquals(Exit.NOT_A_COMMAND, t.run(e, "settings", "reset", "wirelessDebugging").reply().exit, "기본값이 켬이다: " + e);
            Reply all = t.run(e, "settings", "reset-all").reply();
            assertEquals(Exit.OK, all.exit, all.text);
            assertTrue(all.text.contains("무선 디버깅(wirelessDebugging)은 그대로 둠"), all.text);
            assertEquals(Exit.NOT_A_COMMAND, direct("settings_set", e, new JSONObject().put("key", "wirelessDebugging").put("value", "on")).exit, e.name());
            assertEquals("off", t.stored.get(PocketopSettings.WIRELESS_USE), e.name());
        }
        // 끄기는 명령으로 된다, 켜기는 화면에서
        t.stored.remove(PocketopSettings.WIRELESS_USE);
        assertEquals(Exit.OK, t.run(Entrance.GUEST, "settings", "set", "wirelessDebugging", "off").reply().exit);
        assertEquals("off", t.stored.get(PocketopSettings.WIRELESS_USE));
        assertEquals(Exit.OK, direct("settings_set", Entrance.SCREEN, new JSONObject().put("key", "wirelessDebugging").put("value", "on")).exit);
        assertEquals("on", t.stored.get(PocketopSettings.WIRELESS_USE));
    }

    @Test void 마이크_소리를_꺼내는_명령은_없다() {
        for (Entrance e : OUTSIDE) assertEquals(Exit.NOT_A_COMMAND, t.run(e, "mic", "record", "5").reply().exit, e.name());
        for (Command c : t.commands.all()) {
            String n = c.name.toLowerCase(java.util.Locale.ROOT);
            assertFalse(n.contains("record") || n.contains("mic_"), c.name);
        }
    }

    @Test void 비밀값을_받는_인자는_없다() {
        for (Command c : t.commands.all())
            for (Command.Param p : c.params()) {
                String n = p.name.toLowerCase(java.util.Locale.ROOT);
                assertFalse(n.contains("token") || n.contains("password") || n.contains("secret"), c.name + " 의 " + p.name);
            }
    }

    @Test void 도움말에_화면에서만_하는_일이_보이고_그_명령은_목록에_없다() {
        String help = t.run(Entrance.GUEST, "help").reply().text;
        for (NotCommands.Item i : NotCommands.ALL) assertTrue(help.contains(i.what()), i.what());
        assertFalse(help.contains("developer on"), help);
        assertNull(NotCommands.match(java.util.List.of("developer", "off")));
    }
}
