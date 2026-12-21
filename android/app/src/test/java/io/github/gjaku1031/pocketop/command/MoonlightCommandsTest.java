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
        return r == String.class ? "집PC" : r == boolean.class ? (Object) false : r == Map.class ? Map.of() : null;
    });

    private Reply run(Commands cs, String name) throws Exception {
        return cs.run(new Call(cs.find(name), new JSONObject().put("key", "fps").put("pc", "집PC").put("address", "192.0.2.10").put("action", "list"),
                Commands.phoneIo(new Fakes.FakePhone(), s -> { })));
    }

    @Test void 명령은_여섯이고_막는_것_없이_스트림에_닿는다() throws Exception {
        Commands cs = new Commands();
        MoonlightCommands.add(cs, port);
        assertEquals(6, cs.all().size());
        assertFalse(run(cs, "moonlight_status").error);
        assertFalse(called.isEmpty());
    }
}
