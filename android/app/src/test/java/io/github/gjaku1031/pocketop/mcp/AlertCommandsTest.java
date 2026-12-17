package io.github.gjaku1031.pocketop.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 확장의 알림 대상 명령의 답 글 (ADR-0063) */
class AlertCommandsTest {
    final List<String> edits = new ArrayList<>();
    final Fakes.FakePhone phone = new Fakes.FakePhone();
    /** 확장의 대상: 켜짐은 +, 꺼짐은 - */
    final List<AlertCommands.Targets.Ext> extensions = new ArrayList<>();
    AlertCommands.Targets.Change change;
    final AlertCommands.Targets targets = new AlertCommands.Targets() {
        @Override public List<Ext> list() { return extensions; }
        @Override public Change set(String ext, String target, boolean off) { edits.add((off ? "+" : "-") + ext + " " + target); return change; }
    };
    final Commands plain = new Commands();
    {
        AlertCommands.add(plain, targets);
    }

    Reply run(Commands cs, String line) {
        Commands.Parsed p = cs.parse(line);
        return cs.run(new Call(p.command, p.args, Commands.phoneIo(phone, t -> { })));
    }

    // ================= 확장의 대상 (ADR-0063) =================
    @Test void 확장의_대상을_어디서나_보고_끄고_켠다() throws Exception {
        extensions.add(new AlertCommands.Targets.Ext("ssh", "서버 연결", false, List.of(new AlertCommands.Targets.Item("dev 워커", false), new AlertCommands.Targets.Item("dev 도우미", true))));
        extensions.add(new AlertCommands.Targets.Ext("example.a", "A", true, List.of()));
        for (Commands c : List.of(plain)) {
            String l = run(c, "alerts list").text;
            assertTrue(l.contains("ssh (서버 연결)\n  dev 워커: 알림 옴\n  dev 도우미: 꺼짐\nexample.a (A)\n  이 확장의 알림은 모두 꺼져 있습니다"), l);
            assertTrue(l.contains("확장이 스스로 거르는 알림은 여기에 보이지 않습니다"), l);
            edits.clear();
            change = new AlertCommands.Targets.Change(true, true, false);
            Reply r = call(c, "alerts_mute", "dev 워커");
            assertFalse(r.error);
            assertEquals("ssh: ‘dev 워커’ 알림 꺼짐", r.text);
            r = call(c, "alerts_unmute", "dev 워커");
            assertTrue(r.text.startsWith("ssh: ‘dev 워커’ 알림 켜짐. 확장이 스스로 거르는"), r.text);
            assertEquals(List.of("+ssh dev 워커", "-ssh dev 워커"), edits);
            change = new AlertCommands.Targets.Change(true, false, false);
            assertTrue(call(c, "alerts_mute", "dev 워카").text.contains("온 적이 없습니다"));
            change = new AlertCommands.Targets.Change(false, true, true);
            r = call(c, "alerts_unmute", "x");
            assertTrue(r.error, "통째로 꺼져 있으면 켜졌다고 하지 않는다");
            assertTrue(r.text.contains("꺼져 있지 않음") && r.text.contains("모두 꺼져"), r.text);
            edits.clear();
            assertTrue(call(c, "alerts_mute", " ").error);
            assertTrue(edits.isEmpty());
        }
        assertTrue(phone.asked.isEmpty());
    }

    private Reply call(Commands cs, String name, String target) throws Exception {
        for (Command c : cs.all()) if (c.name.equals(name))
            return cs.run(new Call(c, new org.json.JSONObject().put("extension", "ssh").put("target", target), Commands.phoneIo(phone, t -> { })));
        throw new AssertionError(name);
    }

    /** 도구의 설명만 읽고 쓸 수 있어야 한다: 앱의 herdr 와 함께 없어진 머신·패인 말이 남지 않는다 (#187) */
    @Test void 설명에_모르는_낱말이_없다() {
        for (Command c : plain.all()) for (String word : List.of("herdr", "패인", "머신", "machine", "pane", "alert-mute"))
            assertFalse((c.title + c.description() + c.inputSchema()).contains(word), c.name + ": " + word);
        assertEquals(List.of("extension", "target"), plain.all().stream().filter(c -> c.name.equals("alerts_mute")).findFirst().orElseThrow().params().stream().map(p -> p.name).toList());
    }
}
