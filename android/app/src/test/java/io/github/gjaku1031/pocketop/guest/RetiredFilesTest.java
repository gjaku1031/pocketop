package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** 앱이 이제 놓지 않는 게스트 파일 치우기 (#191): 우리가 놓은 그대로인 것만 지운다 */
class RetiredFilesTest {
    @TempDir Path tmp;
    private static final String OURS = "#!/bin/sh\n# 지킴이\n", OURS_OLD = "#!/bin/sh\n# 예전 지킴이\n", AUTOSTART = "[Desktop Entry]\nExec=x\n";
    private static final String LIST = "# 설명\n\n"
            + hash(OURS) + " usr/local/lib/pocketop/keeper\n"
            + hash(OURS_OLD) + " usr/local/lib/pocketop/keeper\n"
            + hash(OURS) + " usr/share/kwin/scripts/k/contents/main.js\n"
            + "usr/share/kwin/scripts/k/contents/\n"
            + "usr/share/kwin/scripts/k/\n"
            + hash(AUTOSTART) + " ~/.config/autostart/k.desktop\n";

    private File root() { return tmp.toFile(); }

    private void put(String rel, String content) throws IOException {
        Files.createDirectories(tmp.resolve(rel).getParent());
        Files.write(tmp.resolve(rel), content.getBytes(StandardCharsets.UTF_8));
    }

    private boolean has(String rel) { return Files.exists(tmp.resolve(rel), java.nio.file.LinkOption.NOFOLLOW_LINKS); }

    private static String hash(String s) { return RetiredFiles.sha256(s.getBytes(StandardCharsets.UTF_8)); }

    private RetiredFiles.Outcome sweep(String list) throws IOException {
        return RetiredFiles.sweep(p -> {
            if (!p.equals(RetiredFiles.LIST)) throw new java.io.FileNotFoundException(p);
            return new ByteArrayInputStream(list.getBytes(StandardCharsets.UTF_8));
        }, root());
    }

    private void oldGuest() throws IOException {
        put("usr/local/lib/pocketop/keeper", OURS_OLD);
        put("usr/share/kwin/scripts/k/contents/main.js", OURS);
        put("home/ubuntu/.config/autostart/k.desktop", AUTOSTART);
        put("home/ubuntu/.config/autostart/mine.desktop", AUTOSTART);
    }

    @Test void 우리가_놓은_그대로인_것과_비게_된_폴더를_지운다() throws IOException {
        oldGuest();
        RetiredFiles.Outcome o = sweep(LIST);
        assertEquals(List.of("usr/local/lib/pocketop/keeper", "usr/share/kwin/scripts/k/contents/main.js", "home/ubuntu/.config/autostart/k.desktop",
                "usr/share/kwin/scripts/k/contents/", "usr/share/kwin/scripts/k/"), o.removed());
        assertEquals(List.of(), o.kept());
        assertTrue(has("usr/share/kwin/scripts"), "목록에 없는 폴더는 비어도 둔다");
        assertTrue(has("usr/local/lib/pocketop"));
        assertTrue(has("home/ubuntu/.config/autostart/mine.desktop"), "내용이 같아도 목록에 없는 이름은 둔다");
        assertEquals(new RetiredFiles.Outcome(List.of(), List.of()), sweep(LIST), "다시 돌면 할 일이 없다");
    }

    @Test void 사람이_고친_파일과_그_폴더는_남긴다() throws IOException {
        oldGuest();
        put("usr/local/lib/pocketop/keeper", OURS + "# 내가 더한 줄\n");
        put("usr/share/kwin/scripts/k/contents/mine.js", "내 것");
        RetiredFiles.Outcome o = sweep(LIST);
        assertEquals(List.of("usr/local/lib/pocketop/keeper"), o.kept());
        assertEquals(List.of("usr/share/kwin/scripts/k/contents/main.js", "home/ubuntu/.config/autostart/k.desktop"), o.removed());
        assertEquals(OURS + "# 내가 더한 줄\n", new String(Files.readAllBytes(tmp.resolve("usr/local/lib/pocketop/keeper")), StandardCharsets.UTF_8));
        assertTrue(has("usr/share/kwin/scripts/k/contents/mine.js"));
    }

    @Test void 확장이_기록에_가진_파일은_남긴다() throws IOException {
        oldGuest();
        put("home/ubuntu/.local/state/pocketop/engine/records/term.json",
                "{\"id\": \"term\", \"files\": {\"/usr/local/lib/pocketop/keeper\": {\"mode\": \"own\"}}}");
        RetiredFiles.Outcome o = sweep(LIST);
        assertEquals(List.of("usr/local/lib/pocketop/keeper"), o.kept());
        assertTrue(has("usr/local/lib/pocketop/keeper"));
        assertFalse(has("home/ubuntu/.config/autostart/k.desktop"));
    }

    @Test void 확장의_기록을_읽지_못하면_아무것도_지우지_않는다() throws IOException {
        oldGuest();
        put("home/ubuntu/.local/state/pocketop/engine/records/half.json", "{\"id\": ");
        RetiredFiles.Outcome o = sweep(LIST);
        assertEquals(3, o.kept().size());
        assertTrue(has("usr/local/lib/pocketop/keeper"));
        assertTrue(has("home/ubuntu/.config/autostart/k.desktop"));
    }

    @Test void 링크는_따라가지도_지우지도_않는다() throws IOException {
        put("elsewhere/keeper", OURS);
        put("elsewhere/k.desktop", AUTOSTART);
        Files.createDirectories(tmp.resolve("usr/local/lib/pocketop"));
        Files.createSymbolicLink(tmp.resolve("usr/local/lib/pocketop/keeper"), tmp.resolve("elsewhere/keeper"));
        Files.createDirectories(tmp.resolve("home/ubuntu/.config"));
        Files.createSymbolicLink(tmp.resolve("home/ubuntu/.config/autostart"), tmp.resolve("elsewhere"));
        RetiredFiles.Outcome o = sweep(LIST);
        assertEquals(List.of(), o.removed());
        assertEquals(List.of("usr/local/lib/pocketop/keeper", "home/ubuntu/.config/autostart/k.desktop"), o.kept());
        assertTrue(has("elsewhere/keeper"));
        assertTrue(has("elsewhere/k.desktop"));
        assertTrue(Files.isSymbolicLink(tmp.resolve("usr/local/lib/pocketop/keeper")));
    }

    @Test void 틀린_목록이면_아무것도_지우지_않는다() throws IOException {
        oldGuest();
        for (String bad : List.of("abc usr/x\n", hash(OURS) + " ../x\n", hash(OURS) + " usr/x/\n", hash(OURS) + " \n", "usr/x\n")) {
            assertThrows(IOException.class, () -> sweep(LIST + bad), bad);
        }
        assertTrue(has("usr/local/lib/pocketop/keeper"));
        assertThrows(IOException.class, () -> RetiredFiles.sweep(p -> { throw new java.io.FileNotFoundException(p); }, root()), "목록이 안 든 APK");
    }

    @Test void 같은_내용일_때만_지우는_것을_따로_쓸_수_있다() throws IOException {
        put("usr/local/bin/herdr", "ours");
        assertFalse(RetiredFiles.dropIfSame(root(), "usr/local/bin/herdr", "theirs".getBytes(StandardCharsets.UTF_8)));
        assertTrue(has("usr/local/bin/herdr"));
        assertFalse(RetiredFiles.dropIfSame(root(), "usr/local/bin/none", "ours".getBytes(StandardCharsets.UTF_8)));
        assertTrue(RetiredFiles.dropIfSame(root(), "usr/local/bin/herdr", "ours".getBytes(StandardCharsets.UTF_8)));
        assertFalse(has("usr/local/bin/herdr"));
    }

    /** 저장소의 목록: 읽히고, 지금 앱이 놓는 파일은 적혀 있지 않다 (적혀 있으면 놓자마자 지운다) */
    @Test void 저장소의_목록에는_지금_놓는_파일이_없다() throws IOException {
        File repo = new File("../.."), rootfs = new File(repo, "guest/rootfs");
        RetiredFiles.Retired list = RetiredFiles.read(p -> new FileInputStream(new File(repo, "guest/assets/" + p)));
        assertFalse(list.files().isEmpty());
        Set<String> placed = new TreeSet<>(GuestScripts.WRITTEN);
        placed.add(GuestFiles.OWNED);
        for (List<GuestScripts.Script> table : List.of(GuestScripts.BASE, GuestScripts.HERDR, GuestScripts.DESKTOP))
            for (GuestScripts.Script g : table) placed.add(g.at());
        for (String name : GuestScripts.FONT_FILES) placed.add(GuestScripts.FONTS + "/" + name);
        List<String> all = new ArrayList<>(list.files().keySet());
        all.addAll(list.dirs());
        for (String path : all) {
            assertFalse(placed.contains(path), path);
            assertFalse(new File(rootfs, path).exists(), "guest/rootfs 에 있다: " + path);
            // 손질의 폴더(막대 위젯) 아래에 있던 옛 이름의 파일도 적는다 (#201): 그 이름의 파일을 놓지 않는 것은 위의 rootfs 검사가 본다
            assertFalse(TweakedHome.only(path) && !path.endsWith("/") && new File(rootfs, path).exists(), "손질을 쓰는 우분투에 놓는다: " + path);
        }
    }
}
