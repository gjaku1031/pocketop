package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.settings.PocketopSettings;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

/** "명령 없음" 넷은 어떤 입구로도, 설정 키로 돌아서도 되지 않는다 (ADR-0070) */
class NotCommandsTest {
    static final Entrance[] OUTSIDE = {Entrance.GUEST, Entrance.ADB, Entrance.REMOTE};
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
            assertTrue(r.reply().text.contains("Settings > Updates and about > Developer options"), r.reply().text);   // 터미널 글은 영어
            assertEquals(Exit.NOT_A_COMMAND, direct("developer_on", e, new JSONObject()).exit, "선언 이름으로 바로 불러도: " + e);
        }
        assertTrue(t.devSwitch.isEmpty(), t.devSwitch.toString());
        assertTrue(t.phone.asked.isEmpty(), "폰에 묻지도 않는다");
        assertEquals(Exit.OK, direct("developer_on", Entrance.SCREEN, new JSONObject()).exit, "화면은 된다");
    }

    @Test void 무선_디버깅_쓰기는_명령으로_값과_상관없이_바뀌지_않는다() throws Exception {
        // 리뷰 B2: 설정 값은 켬(기본)인데 안드로이드에서 꺼 둔 상태에서 "같은 값" 쓰기가 실제 스위치를 켜던 길.
        // 저장된 값끼리 견주지 않고 열쇠째 막는다. adb 입구(PocketopActivity 는 exported 라 폰의 다른 앱도 보낸다)도 같은 문이다
        for (Object before : new Object[]{null, "on", "off"}) {
            if (before == null) t.stored.remove(PocketopSettings.WIRELESS_USE); else t.stored.put(PocketopSettings.WIRELESS_USE, before);
            t.touched.clear();
            for (Entrance e : OUTSIDE) {
                assertEquals(Exit.NOT_A_COMMAND, t.run(e, "wireless", "on").reply().exit, e.name());
                for (String v : new String[]{"on", "off", "ON"}) {
                    Reply r = t.run(e, "settings", "set", "wirelessDebugging", v).reply();
                    assertEquals(Exit.NOT_A_COMMAND, r.exit, e + " " + before + "→" + v);
                    assertTrue(r.text.contains("Settings > Connections and permissions > Wireless debugging"), r.text);
                }
                assertEquals(Exit.NOT_A_COMMAND, t.run(e, "settings", "reset", "wirelessDebugging").reply().exit, e + " " + before);
                assertEquals(Exit.NOT_A_COMMAND, direct("settings_set", e, new JSONObject().put("key", "wirelessDebugging").put("value", "on")).exit, e.name());
                assertEquals(Exit.NOT_A_COMMAND, direct("settings_reset", e, new JSONObject().put("key", "wirelessDebugging")).exit, e.name());
                Reply all = t.run(e, "settings", "reset-all").reply();
                if (e == Entrance.REMOTE) { assertEquals(Exit.NOT_FROM_SERVER, all.exit, all.text); continue; }   // 폰 허용 명령은 서버에서 안 된다
                assertEquals(Exit.OK, all.exit, all.text);
                if (before != null) assertTrue(all.text.contains(ExchangeTest.en(R.string.set_reset_kept_locked).replace("%1$s", "wirelessDebugging")), all.text);
            }
            assertEquals(before, t.stored.get(PocketopSettings.WIRELESS_USE));
            assertFalse(t.touched.stream().anyMatch(x -> x.endsWith(" " + PocketopSettings.WIRELESS_USE)), "저장소와 적용(안드로이드 스위치)에 닿지 않는다: " + t.touched);
        }
        // 폰 화면에서는 바꾼다
        assertEquals(Exit.OK, direct("settings_set", Entrance.SCREEN, new JSONObject().put("key", "wirelessDebugging").put("value", "on")).exit);
        assertEquals("on", t.stored.get(PocketopSettings.WIRELESS_USE));
        assertTrue(t.touched.contains("applied " + PocketopSettings.WIRELESS_USE));
    }

    @Test void 명령으로_바뀌지_않는_열쇠는_명령_없음의_설정_열쇠와_같다() {
        // 명령이 없는 일을 설정 열쇠로 더하면 CommandLocked 에도 넣어야 set·reset·reset-all·가져오기·백업 복원이 모두 막는다
        java.util.Set<String> fromNotCommands = new java.util.HashSet<>();
        for (NotCommands.Item i : NotCommands.ALL) if (i.setting() != null) fromNotCommands.add(i.setting());
        assertEquals(io.github.gjaku1031.pocketop.settings.CommandLocked.POCKETOP, fromNotCommands);
        for (String k : fromNotCommands) {
            assertTrue(io.github.gjaku1031.pocketop.settings.CommandLocked.locked("pocketop", k), k);
            assertEquals(k, NotCommands.forSetting(k).setting());
        }
        // 설정 명령으로 다룰 수 있는 열쇠면 화면 밖에서는 6
        for (String k : io.github.gjaku1031.pocketop.command.SettingsCommands.keys())
            if (io.github.gjaku1031.pocketop.settings.CommandLocked.locked("pocketop", k))
                for (Entrance e : OUTSIDE) assertEquals(Exit.NOT_A_COMMAND, t.run(e, "settings", "reset", k).reply().exit, k);
        // 비밀값(업데이트 토큰)의 저장소는 설정 파일에도 백업에도 들지 않는다
        assertFalse(io.github.gjaku1031.pocketop.settings.SettingsFile.STORES.contains("pocketop-update"));
        assertFalse(io.github.gjaku1031.pocketop.backup.BackupPrefs.included("pocketop-update"));
    }

    @Test void 마이크_소리를_꺼내는_명령은_없다() {
        for (Entrance e : OUTSIDE) assertEquals(Exit.NOT_A_COMMAND, t.run(e, "mic", "record", "5").reply().exit, e.name());
        for (Command c : t.commands.all()) {
            String n = c.name.toLowerCase(java.util.Locale.ROOT);
            // 마이크 명령은 켜고 끄기와 켜짐·쓰는 중 보기뿐이다 (ADR-0070 결정 5): 소리를 꺼내는 이름은 없다
            assertFalse(n.contains("record") || n.startsWith("mic_") && !java.util.Set.of("mic_status", "mic_on", "mic_off").contains(n), c.name);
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
        for (NotCommands.Item i : NotCommands.ALL) assertTrue(help.contains(io.github.gjaku1031.pocketop.text.Texts.inTerminal(i::what)), i.what());
        assertFalse(help.contains("developer on"), help);
        assertNull(NotCommands.match(java.util.List.of("developer", "off")));
    }
}
