package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** 확장의 설정 항목과 값 (#40, 규격 3.8) */
class ExtensionSettingTest {
    private static List<ExtensionSetting> settings(Map<String, Object> json) { return ExtensionSetting.of(Examples.manifest(json), "예제"); }

    /** 종류마다 하나씩 */
    private static List<ExtensionSetting> all() {
        Map<String, Object> json = Examples.one("tiles");
        json.put("settings", List.of(
                Map.of("id", "dock", "type", "toggle", "label", Map.of("en", "Dock"), "default", true, "group", "look", "apply", List.of("dock")),
                Map.of("id", "shell", "type", "choice", "label", Map.of("en", "Shell"), "default", "bash", "choices",
                        List.of(Map.of("value", "bash", "label", Map.of("en", "Bash")), Map.of("value", "zsh", "label", Map.of("en", "Zsh")))),
                Map.of("id", "height", "type", "number", "label", Map.of("en", "Height"), "default", 30L, "min", 20L, "max", 45L, "step", 10L),
                Map.of("id", "prefix", "type", "text", "label", Map.of("en", "Prefix"), "default", "", "maxLength", 5L),
                Map.of("id", "now", "type", "action", "label", Map.of("en", "Now"), "run", List.of("now")),
                Map.of("id", "card", "type", "builtin", "builtin", "tailscale-guide")));
        return settings(json);
    }

    private static ExtensionSetting one(String id) { return all().stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow(); }

    @Test void 예제의_항목을_읽는다() {
        for (Map<String, Object> json : Examples.all().values()) settings(json);
        ExtensionSetting dock = one("dock");
        assertEquals(ExtensionSetting.Group.LOOK, dock.group());
        assertTrue(dock.command());
        assertNull(one("shell").group());
        assertFalse(one("shell").command());
        assertEquals("Zsh", one("shell").shown("zsh").replaceAll("[⁨⁩]", ""));
        assertEquals("card", one("card").label(), "앱의 카드에는 label 이 없다");
    }

    @Test void 항목이_받을_수_있는_글만_값이_된다() {
        assertEquals(true, one("dock").parse("true"));
        for (String bad : List.of("on", "TRUE", "")) assertNull(one("dock").parse(bad), bad);
        assertEquals("zsh", one("shell").parse("zsh"));
        assertNull(one("shell").parse("fish"));
        assertEquals(40L, one("height").parse("40"));
        for (String bad : List.of("10", "45", "50", "35", "040", "4e1", "", "99999999999999999999")) assertNull(one("height").parse(bad), bad);
        assertEquals("한글 다섯", one("prefix").parse("한글 다섯"));
        for (String bad : List.of("여섯 글자임", "a\nb")) assertNull(one("prefix").parse(bad), bad);
        assertNull(one("now").parse("true"), "값이 없는 항목");
    }

    @Test void 한_칸씩_옮겨도_범위_안의_칸에만_선다() {
        ExtensionSetting h = one("height");
        assertEquals(40, h.step(30, 1));
        assertEquals(40, h.step(40, 1), "45 는 칸이 아니다");
        assertEquals(20, h.step(20, -1));
        assertTrue(h.valid(h.step(40, 1)));
    }

    @Test void 값은_파일_하나에_있고_확장이_고친_것은_다시_본다(@TempDir File home) throws Exception {
        SettingStore store = new SettingStore(home);
        List<ExtensionSetting> items = all();
        assertEquals(Map.of("dock", true, "shell", "bash", "height", 30L, "prefix", ""), store.read("a.b", items), "파일이 없으면 기본값");
        store.write("a.b", items, "height", 40L);
        Path f = home.toPath().resolve(".config/pocketop/ext/a.b/settings.json");
        JSONObject written = new JSONObject(Files.readString(f));
        assertEquals(40, written.getInt("height"));
        assertEquals("bash", written.getString("shell"), "고르지 않은 것도 기본값으로 적혀 있다");
        assertFalse(written.has("now"));
        Files.writeString(f, "{\"dock\":\"yes\",\"shell\":\"zsh\",\"height\":7,\"prefix\":[1],\"gone\":1}", StandardCharsets.UTF_8);
        assertEquals(Map.of("dock", true, "shell", "zsh", "height", 30L, "prefix", ""), store.read("a.b", items));
        store.fill("a.b", items);
        assertFalse(new JSONObject(Files.readString(f)).has("gone"), "없어진 항목의 값은 버린다");
        Files.writeString(f, "{반쯤", StandardCharsets.UTF_8);
        assertEquals("bash", store.read("a.b", items).get("shell"));
    }

    @Test void 파일의_이름이_링크여도_링크_너머에_쓰지_않는다(@TempDir File home) throws Exception {
        Path dir = home.toPath().resolve(".config/pocketop/ext/a.b"), other = home.toPath().resolve("other");
        Files.createDirectories(dir);
        Files.writeString(other, "남의 것");
        Files.createSymbolicLink(dir.resolve("settings.json"), other);
        new SettingStore(home).write("a.b", all(), "dock", false);
        assertEquals("남의 것", Files.readString(other));
        assertEquals(false, new SettingStore(home).read("a.b", all()).get("dock"));
        try (var left = Files.list(dir)) { assertEquals(1, left.count(), "쓰다 만 파일을 남기지 않는다"); }
    }
}
