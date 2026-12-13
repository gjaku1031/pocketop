package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/** 깔린 확장의 이름 */
class InstalledTest {
    @TempDir File root;

    private void write(String path, String text) throws IOException {
        File f = new File(root, path);
        assertTrue(f.getParentFile().isDirectory() || f.getParentFile().mkdirs());
        Files.writeString(f.toPath(), text);
    }

    private String name(String id, String language) { return Installed.name(root, new File(root, "home/ubuntu"), id, language); }

    @Test void 기록이_있는_것만_기기_언어로() throws IOException {
        write("home/ubuntu/.local/state/pocketop/engine/records/example.a.json", "{\"id\": \"example.a\", \"state\": \"installed\", \"dir\": \"/opt/pocketop/ext/example.a/1.0.0\"}");
        assertEquals("example.a", name("example.a", "ko"), "설치 폴더가 아직 없다");
        write("opt/pocketop/ext/example.a/1.0.0/extension.json", "{\"name\": {\"en\": \"Alpha\", \"ko\": \"알파\"}}");
        assertEquals("알파", name("example.a", "ko"));
        assertEquals("Alpha", name("example.a", "fr"));
        assertNull(name("example.b", "ko"));
    }

    /** 깔린 뒤에 확장이 제 manifest 를 고친 것 */
    @Test void 설치_때_거절했을_이름이면_id_로() throws IOException {
        write("home/ubuntu/.local/state/pocketop/engine/records/example.a.json", "{\"id\": \"example.a\", \"state\": \"installed\", \"dir\": \"/opt/pocketop/ext/example.a/1.0.0\"}");
        String longest = "😀".repeat(Installed.NAME);
        for (String[] c : new String[][] {{"\"" + longest + "\"", longest}, {"\"" + longest + "x\"", "example.a"}, {"\"a\\nb\"", "example.a"}, {"3", "example.a"}, {"{}", "example.a"}, {"null", "example.a"}}) {
            write("opt/pocketop/ext/example.a/1.0.0/extension.json", "{\"name\": {\"en\": \"Alpha\", \"ko\": " + c[0] + "}}");
            assertEquals(c[1], name("example.a", "ko"), c[0]);
        }
    }

    @Test void 다른_폴더를_가리키는_id_는_없는_것이다() throws IOException {
        write("home/ubuntu/x.json", "{\"id\": \"../../../../../x\", \"dir\": \"/\"}");
        for (String id : new String[] {"../../../../../x", "", "/", "A", "a/b", "a\nb"}) assertNull(name(id, "en"), id);
    }
}
