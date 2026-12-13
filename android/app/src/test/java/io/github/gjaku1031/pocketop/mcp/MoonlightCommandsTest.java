package io.github.gjaku1031.pocketop.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 게임 스트리밍을 끄면 (#41) 명령은 목록에 남되 켜는 법만 답한다: 무엇이 왜 안 되는지 Claude 가 말할 수 있다 */
class MoonlightCommandsTest {
    private boolean on;
    private final List<String> called = new ArrayList<>();

    private final MoonlightCommands.Port port = (MoonlightCommands.Port) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{MoonlightCommands.Port.class}, (p, m, a) -> {
        if (m.getName().equals("on")) return on;
        called.add(m.getName());
        Class<?> r = m.getReturnType();
        return r == String.class ? "집PC" : r == boolean.class ? (Object) false : r == Map.class ? Map.of() : null;
    });

    private Reply run(Commands cs, String name) throws Exception {
        return cs.run(new Call(cs.find(name), new JSONObject().put("key", "fps").put("pc", "집PC").put("address", "192.0.2.10").put("action", "list"),
                Commands.phoneIo(new Fakes.FakePhone(), s -> { })));
    }

    @Test void 꺼져_있으면_모든_명령이_켜는_법만_답하고_스트림에_닿지_않는다() throws Exception {
        Commands cs = new Commands();
        MoonlightCommands.add(cs, port);
        assertEquals(6, cs.all().size());
        for (Command c : cs.all()) {
            Reply r = run(cs, c.name);
            assertTrue(r.error && r.text.contains("게임 스트리밍이 꺼져 있어요"), c.name + ": " + r.text);
        }
        assertEquals(List.of(), called);
        on = true;
        assertFalse(run(cs, "moonlight_status").error);
    }
}
