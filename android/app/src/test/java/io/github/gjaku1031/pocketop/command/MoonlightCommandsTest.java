package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 게임 스트리밍은 늘 있는 앱 기능이다: 명령은 막는 것 없이 스트림에 닿는다 */
class MoonlightCommandsTest {
    private final List<String> called = new ArrayList<>();

    private final MoonlightCommands.Port port = (MoonlightCommands.Port) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{MoonlightCommands.Port.class}, (p, m, a) -> {
        called.add(m.getName());
        Class<?> r = m.getReturnType();
        if (m.getName().equals("choose") && !"집PC".equals(a[0])) return null;
        return r == String.class ? "집PC" : r == boolean.class ? (Object) false : r == Map.class ? Map.of() : null;
    });

    private Reply run(Commands cs, String name) throws Exception {
        return cs.run(new Call(cs.find(name), new JSONObject().put("key", "fps").put("pc", "집PC").put("address", "192.0.2.10").put("action", "list"),
                Commands.phoneIo(new Fakes.FakePhone(), s -> { })));
    }

    @Test void 명령은_일곱이고_막는_것_없이_스트림에_닿는다() throws Exception {
        Commands cs = new Commands();
        MoonlightCommands.add(cs, port);
        assertEquals(7, cs.all().size());
        assertFalse(run(cs, "moonlight_status").error);
        assertFalse(called.isEmpty());
    }

    @Test void PC_고르기는_고르기만_한다_모르는_PC_면_목록과_함께_안_된다() throws Exception {
        Commands cs = new Commands();
        MoonlightCommands.add(cs, port);
        Command select = cs.find("moonlight_pc_select");
        assertEquals("stream pc select", select.cli());
        assertEquals(Grade.DEVELOPER, select.grade());
        assertFalse(select.isFromServer(), "서버가 사람의 스트림을 끊지 못하게");
        assertFalse(run(cs, "moonlight_pc_select").error);
        assertEquals(List.of("choose"), called, "연결하는 길을 부르지 않는다");
        Reply no = cs.run(new Call(select, new JSONObject().put("pc", "없는PC"), Commands.phoneIo(new Fakes.FakePhone(), s -> { })));
        assertEquals(Exit.USAGE, no.exit, no.text);
    }
}
