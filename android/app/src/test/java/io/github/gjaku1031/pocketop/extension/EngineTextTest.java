package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.failure.FailureText;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 엔진의 이름이 사람의 글이 되는가. 이름은 엔진의 소스에서 읽는다: 엔진에 새 이름이 생기면 여기서 걸린다 */
class EngineTextTest {
    private static Set<String> codes(String call) throws IOException {
        String source = Files.readString(Path.of("../../guest/rootfs/usr/local/lib/pocketop/ext_engine.py"));
        Set<String> out = new TreeSet<>();
        Matcher m = Pattern.compile(call + "\\(((?:\"[a-z-]+\" if .*? else )*\"[a-z-]+\")").matcher(source);
        while (m.find()) for (Matcher c = Pattern.compile("\"([a-z-]+)\"").matcher(m.group(1).replaceAll(" if .*? else ", " ")); c.find(); ) out.add(c.group(1));
        return out;
    }

    private static JSONObject code(String code) throws JSONException {
        return new JSONObject().put("code", code).put("path", "/p").put("name", "n").put("packages", new JSONArray(List.of("pkg"))).put("exit", 3);
    }

    @Test void 거절과_실패의_까닭이_모두_있다() throws Exception {
        Set<String> all = codes("raise (?:Reject|Failed)");
        all.addAll(Set.of("cancelled", "no-space"));   // install 이 따로 정한다
        assertTrue(all.containsAll(Set.of("apt-failed", "own-exists", "script-timeout", "script-failed", "bundle-changed", "already-installed", "older-version", "needed-by")), all.toString());
        all.removeAll(Set.of("usage", "bad-name"));   // 앱의 잘못이라 사람이 할 일이 없다
        for (String c : all) assertTrue(!EngineText.reason(code(c)).equals(FailureText.Reason.OTHER.text()), c);
        assertEquals(FailureText.Reason.OTHER.text(), EngineText.reason(code("engine-error")));
    }

    @Test void 알림이_모두_있다() throws Exception {
        Set<String> all = codes("self\\.note");
        assertTrue(all.size() > 15, all.toString());
        all.remove("cleanup-failed");
        for (String c : all) assertEquals(1, EngineText.lines(new JSONObject().put("notes", new JSONArray(List.of(code(c))))).size(), c);
    }

    @Test void 선언_밖에_한_일과_남긴_것을_알린다() throws JSONException {
        JSONArray many = new JSONArray();
        for (int i = 1; i <= 7; i++) many.put("/usr/share/f" + i);
        JSONObject answer = new JSONObject()
                .put("recovered", new JSONArray(List.of(new JSONObject().put("id", "a.b").put("version", "1.0.0").put("now", "removed")
                        .put("kept", new JSONArray(List.of(new JSONObject().put("path", "~/.x").put("original", "~/y")))))))
                .put("result", new JSONObject().put("undeclaredFiles", many).put("undeclaredPackages", new JSONArray(List.of("vim")))
                        .put("notes", new JSONArray(List.of(new JSONObject().put("code", "undeclared-package").put("name", "vim")))));
        assertEquals(List.of("끊긴 제거를 마저 끝냈어요: a.b 1.0.0", "남긴 파일: ~/.x (설치 전의 것: ~/y)", "선언하지 않은 패키지: vim",
                "선언하지 않은 곳에 쓴 파일: /usr/share/f1, /usr/share/f2, /usr/share/f3, /usr/share/f4, /usr/share/f5 외 2개"), EngineText.lines(answer));
    }

    @Test void 확장이_고른_이름은_위장하지_못한다() throws JSONException {
        assertEquals("확장이 새로 만들 파일이 이미 있어요: \"/etc/a\\u{202e}b\"",
                EngineText.reason(new JSONObject().put("code", "own-exists").put("path", "/etc/a\u202eb")));
    }

    /** 이름은 엔진의 recover 가 쓰는 것 (ext_engine.py 의 recover 의 설명) */
    @Test void 끊긴_일은_어떻게_됐는지_가려_알린다() throws JSONException {
        Set<String> out = new TreeSet<>();
        for (String now : List.of("rolled-back", "kept", "installed", "updated", "removed", "unknown"))
            out.addAll(EngineText.lines(new JSONObject().put("recovered", new JSONArray(List.of(new JSONObject().put("id", "a.b").put("version", "1.0.0").put("now", now))))));
        assertEquals(6, out.size(), out.toString());
        assertTrue(out.contains("업데이트가 끊겨 전에 쓰던 판으로 되돌렸어요: a.b 1.0.0"), out.toString());
    }

    @Test void 옮겨_둔_파일이_있을_때만_언제까지_두는지_알린다() throws JSONException {
        JSONObject result = new JSONObject().put("replacedDays", 30).put("restored", new JSONArray(List.of(new JSONObject().put("path", "~/a"))));
        assertEquals(List.of(), EngineText.lines(new JSONObject().put("result", result)));
        result.put("restored", new JSONArray(List.of(new JSONObject().put("path", "~/a").put("replaced", "~/b"))));
        assertEquals(List.of("~/a 의 바뀐 내용은 ~/b 에 옮겨 두었어요", "옮겨 둔 파일은 30일 뒤에 지워요"), EngineText.lines(new JSONObject().put("result", result)));
    }
}
