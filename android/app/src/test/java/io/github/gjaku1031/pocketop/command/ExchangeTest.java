package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 게스트 명령의 주고받기: 줄 단위 JSON, 끝 코드 (docs/COMMANDS.md "끝 코드"·"답의 꼴") */
class ExchangeTest {
    final TestCatalog t = new TestCatalog();
    final List<JSONObject> lines = new ArrayList<>();

    JSONObject handle(String request) throws Exception {
        lines.clear();
        t.exchange(Entrance.GUEST).handle(request, json -> {
            try { lines.add(new JSONObject(json)); } catch (org.json.JSONException e) { throw new AssertionError(json, e); }
        });
        return lines.get(lines.size() - 1);
    }

    JSONObject argv(String... words) throws Exception { return handle(new JSONObject().put("argv", new org.json.JSONArray(List.of(words))).toString()); }

    @Test void 늘_등급은_개발자_옵션_없이_끝_0() throws Exception {
        JSONObject end = argv("settings", "get", "mouseSpeed");
        assertTrue(end.getBoolean("ok"), end.toString());
        assertEquals(0, end.getInt("exit"));
        assertEquals("settings get", end.getString("command"));
        assertTrue(end.getString("text").startsWith("mouseSpeed = "), end.toString());
        assertEquals(0, argv("status").getInt("exit"));
    }

    @Test void 끝_코드() throws Exception {
        assertEquals(2, argv("nope").getInt("exit"), "모르는 명령");
        assertEquals(2, argv("settings", "get").getInt("exit"), "빠진 인자");
        assertEquals(3, argv("settings", "set", "mouseSpeed", "2").getInt("exit"), "개발자 옵션 꺼짐 (값을 보기 전에 문에서 막는다)");
        assertEquals(3, argv("log", "read", "app").getInt("exit"), "로그 읽기도 개발자 옵션");
        t.developer = true;
        assertEquals(0, argv("settings", "set", "mouseSpeed", "2").getInt("exit"));
        assertEquals(2, argv("settings", "set", "mouseSpeed", "999").getInt("exit"), "범위 밖 값");
        assertEquals(4, argv("settings", "reset-all").getInt("exit"), "폰에서 거절");
        assertEquals(6, argv("developer", "on").getInt("exit"), "명령 없음");
        assertEquals(2, handle("{\"argv\": 3}").getInt("exit"), "꼴이 틀린 요청");
        assertEquals(2, handle("not json").getInt("exit"));
    }

    @Test void 폰_허용을_기다리는_동안_진행_줄을_보낸다() throws Exception {
        t.developer = true;
        t.phone.allow = true;
        JSONObject end = argv("settings", "reset-all");
        assertEquals(0, end.getInt("exit"), end.toString());
        assertTrue(lines.size() >= 2 && lines.get(0).has("progress"), lines.toString());
        assertFalse(lines.get(0).has("exit"));
    }

    @Test void 이름으로_주는_인자와_남은_낱말() throws Exception {
        JSONObject end = argv("notify", "빌드", "끝났음", "모두", "통과", "--group", "ci");
        assertEquals(0, end.getInt("exit"), end.toString());
        assertEquals(List.of("빌드|끝났음 모두 통과|ci"), t.shown);
        assertEquals(0, argv("notify", "--group=ci", "제목만").getInt("exit"));
        assertEquals("제목만||ci", t.shown.get(1));
    }

    @Test void 알림의_그림은_내용으로만_받고_아니면_끝_2_로_알리지_않는다() throws Exception {
        String png = io.github.gjaku1031.pocketop.notify.PictureTest.png(64, 64);
        assertEquals(0, argv("notify", "빌드", "--icon", png).getInt("exit"));
        assertEquals(List.of("빌드||null|그림"), t.shown);
        JSONObject no = argv("notify", "빌드", "--icon", "/srv/a.png");
        assertEquals(2, no.getInt("exit"));
        assertTrue(no.getString("text").contains("PNG") && no.getString("text").contains("64 KB"), no.toString());
        assertEquals(1, t.shown.size());
    }

    @Test void 도움말은_등급마다_선언에서_나온다() throws Exception {
        String help = argv("help").getString("text");
        // 터미널 글은 영어만 (결정 128): 폰의 언어가 한국어여도 도움말은 영어 벌
        assertTrue(help.contains(en(R.string.help_developer_off)), "[1] " + help);
        assertFalse(java.util.regex.Pattern.compile("[가-힣]").matcher(help).find(), "터미널에 한글이 없다: " + help);
        int always = help.indexOf("\n" + en(Grade.ALWAYS) + "\n"), dev = help.indexOf("\n" + en(Grade.DEVELOPER) + "\n"), phone = help.indexOf("\n" + en(Grade.PHONE) + "\n");
        assertTrue(always > 0 && dev > always && phone > dev, "[2] " + help);
        assertTrue(help.contains("\n" + en(Grade.SCREEN) + "\n"), "[3] " + help);
        assertTrue(help.indexOf("notify <title>") > always && help.indexOf("notify <title>") < dev, "[4] " + help);
        assertTrue(help.indexOf("settings set <key> <value>") > dev && help.indexOf("settings set <key> <value>") < phone, "[5] " + help);
        assertTrue(help.indexOf("ubuntu desktop remove") > phone && help.indexOf("ubuntu replace stop") < phone, "[6] " + help);
        assertFalse(help.contains("extension list") || help.contains("alerts"), "없앤 명령이 남지 않았다");
        String one = argv("help", "settings", "set").getString("text");
        assertTrue(one.startsWith("settings set <key> <value>") && one.contains(en(Grade.DEVELOPER)), one);
        assertEquals(2, argv("help", "nope").getInt("exit"));
    }

    @Test void 알림이_쏟아지면_끝_7() throws Exception {
        for (int i = 0; i < 30; i++) { JSONObject e = argv("notify", "일 " + i); assertEquals(0, e.getInt("exit"), e.toString()); }
        JSONObject no = argv("notify", "넘침");
        assertEquals(7, no.getInt("exit"));
        assertTrue(no.getString("text").contains("60 s"), no.toString());
        t.now += 61_000;   // 창이 지난 뒤
        t.notifyOn = false;
        JSONObject off = argv("notify", "꺼짐");
        assertEquals(0, off.getInt("exit"), "사람이 꺼 둔 것은 실패가 아니다");
    }

    /** @return 그 글의 영어 벌 (터미널 글) */
    static String en(int id) { return io.github.gjaku1031.pocketop.text.Texts.inTerminal(() -> io.github.gjaku1031.pocketop.text.Texts.get(id)); }

    /** @return 그 등급 이름의 영어 벌 */
    static String en(Grade g) { return io.github.gjaku1031.pocketop.text.Texts.inTerminal(g::label); }
}
