package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.content.ContentResolver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import io.github.gjaku1031.pocketop.failure.ShownFailure;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 복원이 우분투를 바꾸는 자리와, 백업을 쓰기 시작할 때의 마지막 백업 기록 (#17) */
class BackupSwapTest {
    @TempDir File files;

    private File put(String rel, String text) throws IOException {
        File f = new File(files, rel);
        Files.createDirectories(f.getParentFile().toPath());
        Files.writeString(f.toPath(), text);
        return f;
    }

    private String read(String rel) throws IOException { return Files.readString(new File(files, rel).toPath()); }

    @Test void 게스트가_끝난_것을_본_뒤에_바꾼다() throws IOException {
        put("linuxfs/etc/a", "지금");
        put("import/linuxfs/etc/a", "백업");
        List<File> asked = new ArrayList<>();
        ImportSwap.swap(files, new File(files, "import"), root -> {
            asked.add(root);
            assertEquals("지금", read("linuxfs/etc/a"), "아직 바꾸지 않았다");
        });
        assertEquals(List.of(new File(files, "linuxfs")), asked);
        assertEquals("백업", read("linuxfs/etc/a"));
        assertEquals("지금", read("linuxfs.old/etc/a"));
    }

    @Test void 게스트가_끝나지_않으면_아무것도_바꾸지_않는다() throws IOException {
        put("linuxfs/etc/a", "지금");
        put("import/linuxfs/etc/a", "백업");
        assertThrows(ShownFailure.class, () -> ImportSwap.swap(files, new File(files, "import"), root -> { throw new ShownFailure("남음"); }));
        assertEquals("지금", read("linuxfs/etc/a"));
        assertFalse(new File(files, "linuxfs.old").exists());
    }

    @Test void 우분투가_없으면_기다리지_않고_넣는다() throws IOException {
        put("import/linuxfs/etc/a", "백업");
        ImportSwap.swap(files, new File(files, "import"), root -> { throw new AssertionError(); });
        assertEquals("백업", read("linuxfs/etc/a"));
    }

    @Test void 끝나기_전에_끊기면_예전_우분투가_돌아온다() throws IOException {
        put("linuxfs/etc/a", "지금");
        put("import/linuxfs/etc/a", "백업");
        ImportSwap.swap(files, new File(files, "import"), root -> { });
        // 여기서 앱이 죽고 다시 떴다 (설정을 아직 다 넣지 못했다)
        assertTrue(ImportSwap.undo(files));
        assertEquals("지금", read("linuxfs/etc/a"));
        assertFalse(ImportSwap.undo(files), "두 번 해도 그대로");
        assertEquals("지금", read("linuxfs/etc/a"));
    }

    @Test void 이름을_바꾸는_사이에_끊겨도_돌아온다() throws IOException {
        put("linuxfs.old/etc/a", "지금");   // 예전 것을 치운 직후
        put("linuxfs.import-swap", "had");
        put("import/linuxfs/etc/a", "백업");
        assertTrue(ImportSwap.undo(files));
        assertEquals("지금", read("linuxfs/etc/a"));
        assertFalse(new File(files, "linuxfs.import-swap").exists());
    }

    @Test void 확장_장부를_바꾸는_사이에_끊겨도_우분투와_함께_돌아온다() throws IOException {
        put("linuxfs.old/etc/a", "지금");
        put("linuxfs/etc/a", "백업");
        put("extensions.old/extensions.json", "지금");   // 예전 장부를 치운 직후
        put("linuxfs.import-swap", "had");
        assertTrue(ImportSwap.undo(files));
        assertEquals("지금", read("linuxfs/etc/a"));
        assertEquals("지금", read("extensions/extensions.json"));
        assertFalse(new File(files, "extensions.old").exists());
    }

    @Test void 되돌리다_다시_끊겨도_이어서_돌아온다() throws IOException {
        put("linuxfs/etc/a", "지금");   // 우분투는 이미 돌아왔다
        put("extensions/extensions.json", "백업");
        put("extensions.old/extensions.json", "지금");
        put("linuxfs.import-swap", "had");
        ImportSwap.undo(files);
        assertEquals("지금", read("linuxfs/etc/a"));
        assertEquals("지금", read("extensions/extensions.json"));
    }

    @Test void 표시가_없던_판에서_끊긴_것도_돌아온다() throws IOException {
        put("linuxfs.old/etc/a", "지금");
        assertTrue(ImportSwap.undo(files));
        assertEquals("지금", read("linuxfs/etc/a"));
    }

    @Test void 표시만_남기고_끊겼으면_지금_것을_건드리지_않는다() throws IOException {
        put("linuxfs/etc/a", "지금");
        put("linuxfs.import-swap", "had");
        assertFalse(ImportSwap.undo(files));
        assertEquals("지금", read("linuxfs/etc/a"));
    }

    @Test void 끝난_가져오기는_되돌리지_않고_예전_것은_치운다() throws IOException {
        put("linuxfs/etc/a", "지금");
        put("import/linuxfs/etc/a", "백업");
        ImportSwap.swap(files, new File(files, "import"), root -> { });
        ImportSwap.commit(files);
        assertFalse(ImportSwap.undo(files));
        assertEquals("백업", read("linuxfs/etc/a"));
        for (File f : ImportSwap.sweep(files)) Trees.removeTree(f);
        assertEquals(java.util.Set.of("linuxfs", "extensions"), java.util.Set.of(files.list()));
    }

    @Test void 우분투가_없던_앱은_끊기면_없던_대로다() throws IOException {
        put("import/linuxfs/etc/a", "백업");
        ImportSwap.swap(files, new File(files, "import"), root -> { });
        assertTrue(ImportSwap.undo(files));
        assertFalse(new File(files, "linuxfs").exists());
    }

    @Test void 고른_파일에_쓰기_시작하면_마지막_백업_기록이_지워진다() {
        Map<String, Object> stored = new HashMap<>(Map.of("at", 1L, "uri", "content://old", "running", true));
        boolean[] opened = {false};
        Context c = new ContextWrapper(null) {
            @Override public SharedPreferences getSharedPreferences(String name, int mode) { return prefs(stored); }
            @Override public ContentResolver getContentResolver() {
                // 파일을 열면 비워진다: 기록은 그 전에 지워져 있어야 한다
                if (!opened[0]) assertEquals(Map.of("running", true), stored);
                opened[0] = true;
                throw new IllegalStateException("여는 중에 죽음");
            }
        };
        assertThrows(IllegalStateException.class, () -> Backup.exportTo(c, null, "비밀번호".toCharArray(), t -> { }));
        assertTrue(opened[0]);
        assertEquals(Map.of("running", true), stored);
    }

    private static SharedPreferences prefs(Map<String, Object> stored) {
        ClassLoader l = BackupSwapTest.class.getClassLoader();
        Object edit = Proxy.newProxyInstance(l, new Class<?>[]{SharedPreferences.Editor.class}, (self, m, a) -> {
            if (m.getName().equals("remove")) { stored.remove((String) a[0]); return self; }
            if (m.getName().equals("commit")) return true;
            throw new AssertionError(m.getName());   // apply 는 프로세스가 죽으면 남지 않는다
        });
        return (SharedPreferences) Proxy.newProxyInstance(l, new Class<?>[]{SharedPreferences.class}, (self, m, a) -> {
            if (m.getName().equals("edit")) return edit;
            throw new AssertionError(m.getName());
        });
    }
}
