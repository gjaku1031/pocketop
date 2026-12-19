package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.mcp.Call;
import io.github.gjaku1031.pocketop.mcp.Command;
import io.github.gjaku1031.pocketop.mcp.Commands;
import io.github.gjaku1031.pocketop.mcp.Reply;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 등급 넷을 입구마다 강제한다: 등급마다 막히는 것과 지나는 것 (ADR-0070) */
class GateTest {
    boolean developer;
    final FakePhone phone = new FakePhone();
    final List<String> ran = new ArrayList<>();
    final Commands cs = new Commands(null, new Gate(from -> developer))
            .add(Command.of("look", "보기").grade(Grade.ALWAYS).body(c -> { ran.add("look"); return Reply.ok("봄"); }))
            .add(Command.of("change", "바꾸기").grade(Grade.DEVELOPER).body(c -> { ran.add("change"); return Reply.ok("바꿈"); }))
            .add(Command.of("wipe", "지우기").grade(Grade.PHONE).body(c -> { ran.add("wipe"); return Reply.ok("지움"); }))
            .add(Command.of("developer_on", "개발자 옵션 켜기").grade(Grade.SCREEN).dangerous().body(c -> { ran.add("developer on"); return Reply.ok("켬"); }))
            .add(Command.of("old_tool", "옛 도구").legacyMcp().body(c -> { ran.add("old"); return Reply.ok("옛것"); }));

    Reply run(String name, Entrance from) {
        return cs.run(new Call(cs.find(name), new JSONObject(), Commands.phoneIo(phone, from, t -> { })));
    }

    @Test void 늘_등급은_개발자_옵션_없이_어느_입구에서나() {
        for (Entrance e : Entrance.values()) assertEquals(Exit.OK, run("look", e).exit, e.name());
    }

    @Test void 개발자_옵션_등급은_켜져야_돈다() {
        for (Entrance e : new Entrance[]{Entrance.GUEST, Entrance.ADB, Entrance.MCP}) {
            Reply r = run("change", e);
            assertEquals(Exit.DEVELOPER_OFF, r.exit, e.name());
            assertTrue(r.text.contains("개발자 옵션"), r.text);
        }
        assertTrue(ran.isEmpty(), ran.toString());
        developer = true;
        for (Entrance e : new Entrance[]{Entrance.GUEST, Entrance.ADB, Entrance.MCP}) assertEquals(Exit.OK, run("change", e).exit, e.name());
    }

    @Test void 설정_화면은_등급을_보지_않는다() {
        assertEquals(Exit.OK, run("change", Entrance.SCREEN).exit);
        phone.allow = true;
        assertEquals(Exit.OK, run("developer_on", Entrance.SCREEN).exit);
        assertEquals(List.of("change", "developer on"), ran);
    }

    @Test void 폰_허용_등급은_개발자_옵션_뒤에_폰에서_묻는다() {
        assertEquals(Exit.DEVELOPER_OFF, run("wipe", Entrance.GUEST).exit);
        assertTrue(phone.asked.isEmpty(), "개발자 옵션이 꺼져 있으면 폰에 묻지도 않는다");
        developer = true;
        assertEquals(Exit.DENIED, run("wipe", Entrance.GUEST).exit);
        assertEquals(1, phone.asked.size());
        phone.allow = true;
        assertEquals(Exit.OK, run("wipe", Entrance.ADB).exit);
        assertEquals(List.of("wipe"), ran);
    }

    @Test void 화면에서만_되는_명령은_개발자_옵션을_켜도_화면_밖에서_막힌다() {
        developer = true;
        phone.allow = true;
        for (Entrance e : new Entrance[]{Entrance.GUEST, Entrance.ADB, Entrance.MCP}) assertEquals(Exit.NOT_A_COMMAND, run("developer_on", e).exit, e.name());
        assertTrue(ran.isEmpty());
        assertTrue(phone.asked.isEmpty(), "폰에 묻지 않는다: 허용 한 번으로 열리면 안 되는 관문이다");
    }

    @Test void MCP_에만_남은_명령은_명령줄과_adb_에서_모르는_명령이다() {
        developer = true;
        assertEquals(Exit.OK, run("old_tool", Entrance.MCP).exit);
        assertEquals(Exit.USAGE, run("old_tool", Entrance.GUEST).exit);
        assertEquals(Exit.USAGE, run("old_tool", Entrance.ADB).exit);
    }

    @Test void 등급을_적지_않은_선언은_넣을_때_막힌다() {
        Commands empty = new Commands();
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> empty.add(Command.of("x", "엑스").body(c -> Reply.ok(""))));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> empty.add(Command.of("y", "와이").grade(Grade.DEVELOPER).dangerous().body(c -> Reply.ok(""))),
                "위험한 명령은 폰 허용 등급이어야 한다");
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> empty.add(Command.of("wireless_on", "무선 디버깅 켜기").grade(Grade.DEVELOPER).body(c -> Reply.ok(""))),
                "명령으로 두지 않는 일은 화면 등급으로만");
    }
}
