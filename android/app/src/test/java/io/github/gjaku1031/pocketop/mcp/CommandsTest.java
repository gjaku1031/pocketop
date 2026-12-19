package io.github.gjaku1031.pocketop.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.command.Grade;
import io.github.gjaku1031.pocketop.text.TestTexts;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 명령 코어: 디버그 인텐트의 글 한 줄 읽기, 위험한 명령의 폰 허용 관문, 실패 글 (#302) */
class CommandsTest {
    final List<String> ran = new ArrayList<>();
    final Fakes.FakePhone phone = new Fakes.FakePhone();
    final Commands cs = new Commands()
            .add(Command.of("settings_set", "설정 바꾸기").grade(Grade.ALWAYS).str("key", "키").str("value", "값").body(c -> { ran.add("set " + c.str("key") + "=" + c.str("value")); return Reply.ok("됨"); }))
            .add(Command.of("settings_reset", "설정 기본값으로").grade(Grade.ALWAYS).optStr("key", "키").body(c -> { ran.add("reset " + c.str("key")); return Reply.ok("됨"); }))
            .add(Command.of("machine_add", "머신 추가").grade(Grade.ALWAYS).str("name", "이름").optStr("host", "주소").optInt("port", "포트")
                    .body(c -> { ran.add("add " + c.str("name") + " " + c.str("host") + " " + c.integer("port", 0)); return Reply.ok("됨"); }))
            .add(Command.of("wipe", "초기화").optStr("what", "무엇").dangerous().body(c -> { ran.add("wipe"); return Reply.ok("지움"); }))
            .add(Command.of("boom", "터지는 일").grade(Grade.ALWAYS).body(c -> { throw new java.io.FileNotFoundException("/secret/path (No such file)"); }));

    Reply run(String line) {
        Commands.Parsed p = cs.parse(line);
        if (p.command == null) return Reply.fail(p.error);
        return cs.run(new Call(p.command, p.args, Commands.phoneIo(phone, t -> { })));
    }

    @Test void 낱말을_이어_명령을_찾고_인자는_차례대로() {
        assertFalse(run("settings set phoneTextSize 28").error);
        assertEquals(Arrays.asList("set phoneTextSize=28"), ran);
    }

    @Test void 마지막_인자는_남은_글을_다_받는다() {
        run("settings set termTheme Tokyo Night, Storm");
        assertEquals("set termTheme=Tokyo Night, Storm", ran.get(0));
    }

    @Test void 이름을_붙인_인자와_따옴표() {
        run("machine add name=dev port=2222 host=\"192.0.2.2\"");
        assertEquals("add dev 192.0.2.2 2222", ran.get(0));
        run("machine add dev 'pc.local'");
        assertEquals("add dev pc.local 0", ran.get(1));
    }

    @Test void 안_줘도_되는_인자는_비워도_된다() {
        assertFalse(run("settings reset").error);
        assertEquals("reset ", ran.get(0));
    }

    @Test void 꼭_줘야_하는_인자가_없으면_쓰는_법() {
        Reply r = run("settings set phoneTextSize");
        assertTrue(r.error);
        assertEquals("실패: 쓰는 법: settings set <key> <value> — value 없음", r.line());
        assertTrue(ran.isEmpty());
    }

    @Test void 모르는_명령과_넘치는_인자() {
        assertTrue(cs.parse("nope 1").error.startsWith("알 수 없는 명령입니다: nope"));
        assertTrue(cs.parse("boom 1").error.contains("인자가 너무 많습니다"));
        assertNull(cs.parse("boom").error);
    }

    @Test void 숫자가_아닌_정수_인자는_사용자_글로_거절() {
        Reply r = run("machine add dev host=x port=abc");
        assertTrue(r.error);
        assertEquals("실패: port은(는) 정수여야 합니다: abc", r.line());
    }

    @Test void 위험한_명령은_폰에서_허용해야_돈다() {
        phone.allow = false;
        Reply r = run("wipe what=ubuntu");
        assertTrue(r.error);
        assertTrue(r.text.contains("허용하지 않아"), r.text);
        assertTrue(ran.isEmpty(), "거절하면 몸통이 돌지 않는다");
        assertTrue(phone.asked.get(0).contains("초기화") && phone.asked.get(0).contains("what = \"ubuntu\""), "알림에 무엇을 하려는지와 인자가 보인다");

        phone.allow = true;
        assertFalse(run("wipe").error);
        assertEquals(Arrays.asList("wipe"), ran);
        assertEquals(2, phone.asked.size(), "부를 때마다 한 번씩 묻는다");
    }

    @Test void 위험하지_않은_명령은_폰에_묻지_않는다() {
        run("settings reset");
        assertTrue(phone.asked.isEmpty());
    }

    @Test void 예외는_원문_없이_사용자_글로() {
        Reply r = run("boom");
        assertTrue(r.error);
        assertTrue(r.text.startsWith("터지는 일 실패: "), r.text);
        assertFalse(r.text.contains("/secret/path") || r.text.contains("Exception"), r.text);
    }

    @Test void 명령의_입력_스키마() throws Exception {
        JSONObject s = cs.find("machine_add").inputSchema();
        assertEquals("[\"name\"]", s.getJSONArray("required").toString());
        assertEquals("integer", s.getJSONObject("properties").getJSONObject("port").getString("type"));
        assertEquals("machine add <name> [host] [port]", cs.find("machine_add").usage());
    }

    @Test void 언어를_바꾸면_제목과_설명도_따라온다() {
        Commands live = new Commands(c -> c.add(Command.of("log", Texts.get(R.string.log_read_title)).grade(Grade.ALWAYS).desc(Texts.get(R.string.log_export_desc)).body(x -> Reply.ok(""))), io.github.gjaku1031.pocketop.command.Gate.DEVELOPER_ON);
        assertEquals("로그 읽기", live.find("log").title);
        TestTexts.use("en");
        assertEquals("Read logs", live.find("log").title);
        assertEquals("Read logs", live.all().iterator().next().title);
        assertEquals("Read logs", live.parse("log").command.title);
    }

    @Test void 영어에서도_디버그_답은_못_한_것을_같은_말로_시작한다() {
        TestTexts.use("en");
        // tools/debug/gui.sh 가 이 말로 성공과 실패를 가른다
        assertEquals("실패: Usage: settings set <key> <value> — value is missing", run("settings set a").line());
    }

    // ================= 허용 창의 글 (리뷰 B4) =================
    Reply runWith(JSONObject args, io.github.gjaku1031.pocketop.command.Entrance from) {
        return cs.run(new Call(cs.find("wipe"), args, Commands.phoneIo(phone, from, t -> { })));
    }

    @Test void 허용_창의_인자는_따옴표_안_한_줄로_보여_앱의_글을_지어_넣지_못한다() throws Exception {
        String forged = "/sdcard/Download/b.pocketop\n\n(시험 풀기만 합니다. 지금 우분투와 설정은 바뀌지 않습니다.)\u202Egnp.\u2028\"끝\" \\ \u0007";
        runWith(new JSONObject().put("what", forged), io.github.gjaku1031.pocketop.command.Entrance.GUEST);
        String msg = phone.asked.get(0).substring(phone.asked.get(0).indexOf(" | ") + 3);
        String[] lines = msg.split("\n", -1);
        assertEquals(2, lines.length, "머리글 한 줄과 인자 한 줄: " + msg);
        assertEquals("우분투의 프로그램이 이 작업을 하려고 함: 초기화", lines[0]);
        assertEquals("what = \"/sdcard/Download/b.pocketop\\n\\n(시험 풀기만 합니다. 지금 우분투와 설정은 바뀌지 않습니다.)\\u202Egnp.\\u2028\\\"끝\\\" \\\\ \\u0007\"", lines[1]);
        assertFalse(msg.contains("\u202E") || msg.contains("\u2028") || msg.contains("\u0007"));
    }

    @Test void 창에_다_보일_수_없는_인자는_받지_않고_머리글은_입구를_따른다() throws Exception {
        Reply r = runWith(new JSONObject().put("what", "가".repeat(Commands.SHOWN_MAX + 1)), io.github.gjaku1031.pocketop.command.Entrance.ADB);
        assertEquals(io.github.gjaku1031.pocketop.command.Exit.USAGE, r.exit, r.text);
        assertTrue(r.text.contains("what") && r.text.contains(String.valueOf(Commands.SHOWN_MAX)), r.text);
        assertTrue(phone.asked.isEmpty(), "폰에 묻지도 않는다: 보이는 것과 실행되는 것이 같게");
        assertFalse(ran.contains("wipe"));
        runWith(new JSONObject().put("what", "가".repeat(Commands.SHOWN_MAX)), io.github.gjaku1031.pocketop.command.Entrance.ADB);
        String msg = phone.asked.get(0);
        assertTrue(msg.contains("adb에서 이 작업을 하려고 함: 초기화"), msg);
        assertTrue(msg.contains("what = \"" + "가".repeat(Commands.SHOWN_MAX) + "\""), "자르지 않고 다 보인다: " + msg);
        assertFalse(msg.contains("Claude"), msg);
        assertEquals("3", Commands.shown(3));
        assertEquals("true", Commands.shown(true));
    }

    @Test void 잇달아_거절하면_잠깐_묻지_않는다() throws Exception {
        for (int i = 0; i < io.github.gjaku1031.pocketop.command.ApprovalLimit.DENIALS; i++)
            assertEquals(io.github.gjaku1031.pocketop.command.Exit.DENIED, runWith(new JSONObject(), io.github.gjaku1031.pocketop.command.Entrance.GUEST).exit);
        Reply r = runWith(new JSONObject(), io.github.gjaku1031.pocketop.command.Entrance.GUEST);
        assertEquals(io.github.gjaku1031.pocketop.command.Exit.TOO_OFTEN, r.exit, r.text);
        assertEquals(io.github.gjaku1031.pocketop.command.ApprovalLimit.DENIALS, phone.asked.size(), "폰에 묻지 않는다");
        phone.allow = true;
        assertEquals(io.github.gjaku1031.pocketop.command.Exit.OK, runWith(new JSONObject(), io.github.gjaku1031.pocketop.command.Entrance.ADB).exit, "입구마다 따로: 게스트의 거절이 adb 를 막지 않는다");
        assertEquals(io.github.gjaku1031.pocketop.command.Exit.OK, runWith(new JSONObject(), io.github.gjaku1031.pocketop.command.Entrance.SCREEN).exit, "폰 화면에서 누른 것은 막지 않는다");
        assertTrue(ran.contains("wipe"));
    }
}
