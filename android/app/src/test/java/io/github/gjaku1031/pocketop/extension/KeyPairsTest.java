package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** 단축키와 앱의 짝 (규격 3.8 의 keys, #160) */
class KeyPairsTest {
    @Test void 읽고_고치고_그대로_적는다() {
        KeyPairs p = KeyPairs.of("Alt+1=browser\nAlt+,=settings");
        assertEquals("Alt+1=org.kde.kate\nAlt+,=settings", p.with("Alt+1", "org.kde.kate").text());
        assertEquals("Alt+1=browser\nAlt+,=settings\nAlt+==files", p.with("Alt+=", "files").text());
        assertEquals("files", KeyPairs.of("Alt+==files").find("Alt+=").app());
        assertEquals("F9=browser\nAlt+,=settings", p.moved("Alt+1", "F9").text());
        assertEquals("", p.without("Alt+1").without("Alt+,").text());
        assertEquals(List.of(), KeyPairs.of("").all());
    }

    @Test void 꼴이_아니면_읽지_않는다() {
        for (String bad : List.of("Alt+1", "Alt+1=", "=files", "a=files", "Shift+A=files", "alt+1=files", "Meta+Ctrl+A=files", "Alt+1=a b", "Alt+1=$(id)", "Alt+1=-x",
                "Alt+1=files\n", "Alt+1=files\nAlt+1=browser", "Alt+é=files", "Alt+\\=files")) assertNull(KeyPairs.of(bad), bad);
        String many = IntStream.rangeClosed(0, 16).mapToObj(i -> "Alt+" + (char) ('A' + i) + "=files").collect(Collectors.joining("\n"));
        assertNull(KeyPairs.of(many));
        assertTrue(KeyPairs.of(many.substring(0, many.lastIndexOf('\n'))).full());
    }

    @Test void 적은_키를_한_꼴로() {
        assertEquals("Ctrl+Alt+PageUp", KeyPairs.key("alt+ctrl+pgup"));
        assertEquals("F5", KeyPairs.key("f5"));
        for (String bad : List.of("a", "Alt", "Shift+1", "Alt+\\", "Alt+é", "")) assertNull(KeyPairs.key(bad), bad);
    }

    @Test void 스키마와_앱이_같은_값을_받는다() {
        Map<String, Object> json = Examples.one("tiles");
        for (String v : List.of("", "Alt+N=org.kde.kate\nF9=terminal", "Ctrl+Shift+Alt+Meta+Delete=a_b@c+d-e", "Alt+==x", "Alt+]=x", "Alt+`=x", "F12=x")) {
            assertTrue(KeyPairs.of(v) != null, v);
            assertEquals(v, ExtensionSetting.of(Examples.manifest(Examples.set(json, "/settings/1/default", v)), "예제").get(1).def(), v);
        }
        for (String v : List.of("Alt+1=", "Alt+1=a b", "Alt+\\=x", "Alt+1=x\n", "F13=x", "A=x", "Alt+1=x\nAlt+1=y")) {
            assertNull(KeyPairs.of(v), v);
            assertThrows(BadManifestException.class, () -> Examples.reader().full(Examples.set(json, "/settings/1/default", v)), v);
        }
    }
}
