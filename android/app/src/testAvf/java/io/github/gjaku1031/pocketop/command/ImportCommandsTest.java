package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;

import io.github.gjaku1031.pocketop.backup.ImportResults;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/** 꾸러미를 깔기 전의 허용 창: 들어갈 저장소를 모두 보이고, 뺀 것은 보이지도 들어가지도 않는다 */
class ImportCommandsTest {
    private static final String A = "https://a.example.com/x", B = "https://b.example.com/y";
    @TempDir File files;
    private final FakePhone phone = new FakePhone();

    @BeforeEach void plug() {
        Context c = new ContextWrapper(null) {
            @Override public File getFilesDir() { return files; }
        };
        ImportCommands.use(() -> new ImportResults(c));
    }

    @AfterEach void unplug() { ImportCommands.use(null); }

    private Reply run(String args) throws Exception {
        Commands cs = new Commands();
        ImportCommands.add(cs);
        return cs.run(new Call(cs.find("backup_packages"), new JSONObject(args), Commands.phoneIo(phone, t -> { })));
    }

    private void result(String sources) throws IOException {
        Files.writeString(files.toPath().resolve("import-result.json"), "{\"ubuntu\":true,\"packages\":[\"editor\",\"git\"],\"sources\":[" + sources + "]}");
    }

    @Test void 허용_창은_꾸러미와_저장소의_주소를_모두_보인다() throws Exception {
        result("{\"address\":\"" + A + "\"},{\"address\":\"" + B + " https://mirror.example.com/y\"}");
        assertTrue(run("{}").error);
        String asked = phone.messages.get(0);
        assertTrue(asked.contains("editor, git") && asked.contains(A) && asked.contains(B + " https://mirror.example.com/y") && asked.contains("관리자 권한"), asked);
        run("{\"skip\":\"" + B + "\"}");
        assertTrue(phone.messages.get(1).contains(A) && !phone.messages.get(1).contains(B), phone.messages.get(1));
        run("{\"skip\":\"" + A + " " + B + "\"}");
        assertFalse(phone.messages.get(2).contains("https://"), "저장소를 모두 빼면 저장소의 말도 없다");
    }

    @Test void 잘못_적은_주소는_묻기_전에_거절한다() throws Exception {
        result("{\"address\":\"" + A + "\"}");
        Reply r = run("{\"skip\":\"" + A + "/\"}");
        assertTrue(r.error && r.text.contains(A + "/"), r.text);
        assertEquals(0, phone.asked.size());
    }

    @Test void 깔_것이_없으면_묻지_않는다() throws Exception {
        assertTrue(run("{}").error);
        assertEquals(0, phone.asked.size());
    }
}
