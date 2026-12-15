package io.github.gjaku1031.pocketop.mcp;

import static org.junit.jupiter.api.Assertions.*;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 개발자 옵션 안의 '서버의 에이전트가 Pocketop 쓰기' (#210) */
class DeveloperCommandsTest {
    private boolean developer, agents, allow;
    private final List<String> asked = new ArrayList<>();
    private final Commands cs = new Commands();
    private final Call.Io io = new Call.Io() {
        @Override public void progress(String text) { }
        @Override public boolean cancelled() { return false; }
        @Override public boolean confirm(String title, String message) { return approveOnPhone(title, message); }
        @Override public boolean approveOnPhone(String title, String message) { asked.add(message); return allow; }
        @Override public char[] secret(String title, String hint) { return null; }
    };

    DeveloperCommandsTest() {
        DeveloperCommands.add(cs, new DeveloperCommands.Port() {
            @Override public void set(boolean on) { developer = on; }
            @Override public boolean on() { return developer; }
            @Override public void serverAgents(boolean on) { agents = on; }
        });
    }

    private Reply run(String name) { return cs.run(new Call(cs.find(name), new JSONObject(), io)); }

    @Test void 켜기는_개발자_옵션_안에서_경고를_보이고_폰의_허용을_받는다() {
        assertTrue(run("server_agents_on").error, "개발자 옵션이 꺼져 있다");
        assertTrue(asked.isEmpty());
        developer = true;
        assertTrue(run("server_agents_on").error);
        assertFalse(agents);
        assertEquals(1, asked.size());
        assertTrue(asked.get(0).contains(Texts.get(R.string.server_agents_warn)), asked.get(0));
        allow = true;
        assertFalse(run("server_agents_on").error);
        assertTrue(agents);
    }

    @Test void 끄기는_묻지_않는다() {
        agents = true;
        assertFalse(run("server_agents_off").error);
        assertFalse(agents);
        assertTrue(asked.isEmpty());
    }
}
