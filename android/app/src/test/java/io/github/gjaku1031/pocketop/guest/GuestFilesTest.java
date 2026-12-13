package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** APK 의 게스트 파일을 rootfs 에 맞추기 (#230): 다른 것만 바꾸고, 훅은 돌려 본 뒤에만 바꾼다 */
class GuestFilesTest {
    @TempDir Path tmp;
    private final Map<String, String> assets = new HashMap<>();
    private final GuestFiles.Source source = path -> {
        String s = assets.get(path);
        if (s == null) throw new FileNotFoundException(path);
        return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8));
    };

    private File root() { return tmp.toFile(); }
    private String read(String rel) throws IOException { return new String(Files.readAllBytes(tmp.resolve(rel)), StandardCharsets.UTF_8); }
    private void put(String rel, String content) throws IOException {
        Files.createDirectories(tmp.resolve(rel).getParent());
        Files.write(tmp.resolve(rel), content.getBytes(StandardCharsets.UTF_8));
    }

    private void apk(String hook) {
        assets.put("rootfs.index", "755 usr/local/sbin/deck-guest-setup\n644 etc/apt/apt.conf.d/50deck\n755 " + LinuxRuntime.HOOK + "\n");
        assets.put("rootfs/usr/local/sbin/deck-guest-setup", "#!/bin/bash\n");
        assets.put("rootfs/etc/apt/apt.conf.d/50deck", "APT::Sandbox::User \"root\";\n");
        assets.put("rootfs/" + LinuxRuntime.HOOK, hook);
    }

    @Test void 게스트_안의_링크는_따라가지_않고_최상단까지의_링크는_괜찮다() throws IOException {
        put("guest/opt/a.png", "그림");
        put("app/secret", "앱의 것");
        Files.createSymbolicLink(tmp.resolve("guest/opt/link.png"), tmp.resolve("app/secret"));
        Files.createSymbolicLink(tmp.resolve("guest/dir"), tmp.resolve("app"));
        Files.createSymbolicLink(tmp.resolve("data"), tmp.resolve("guest"));
        for (String root : List.of("guest", "data")) {
            File r = new File(root(), root);
            assertEquals(new File(r, "opt/a.png"), GuestFiles.unlinked(r, "/opt/a.png"));
            for (String bad : List.of("/opt/link.png", "/dir/secret", "/../app/secret")) assertThrows(IOException.class, () -> GuestFiles.unlinked(r, bad), bad);
        }
    }

    @Test void 없는_파일을_권한과_함께_넣는다() throws IOException {
        apk("hook-1");
        List<String> changed = GuestFiles.sync(source, root(), null);
        assertEquals(3, changed.size());
        assertTrue(new File(root(), "usr/local/sbin/deck-guest-setup").canExecute());
        assertFalse(new File(root(), "etc/apt/apt.conf.d/50deck").canExecute());
        assertEquals("hook-1", read(LinuxRuntime.HOOK));
    }

    @Test void 같은_파일은_건드리지_않고_다른_파일만_바꾼다() throws IOException {
        apk("hook-1");
        GuestFiles.sync(source, root(), null);
        put("etc/apt/apt.conf.d/50deck", "사용자가 고침\n");
        assertEquals(Collections.singletonList("etc/apt/apt.conf.d/50deck"), GuestFiles.sync(source, root(), staged -> true));
        assertEquals("APT::Sandbox::User \"root\";\n", read("etc/apt/apt.conf.d/50deck"));
        assertEquals(Collections.emptyList(), GuestFiles.sync(source, root(), staged -> true), "다시 맞추면 바꿀 것이 없다");
        assertEquals(0, Arrays.stream(new File(root(), "etc/apt/apt.conf.d").list()).filter(n -> n.contains("deck-new")).count(), "임시 파일이 남지 않는다");
    }

    @Test void 새_훅은_돌려_보고_될_때만_바꾼다() throws IOException {
        apk("hook-1");
        GuestFiles.sync(source, root(), null);
        apk("hook-2");
        String[] tested = new String[1];
        assertEquals(Collections.emptyList(), GuestFiles.sync(source, root(), staged -> {
            try {
                tested[0] = new String(Files.readAllBytes(staged.toPath()), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new AssertionError(e);
            }
            return false;
        }));
        assertEquals("hook-2", tested[0], "시험은 새 훅 파일로 한다");
        assertEquals("hook-1", read(LinuxRuntime.HOOK), "안 도는 훅으로 바꾸면 게스트 전체가 죽는다: 옛것을 둔다");
        assertEquals(Collections.singletonList(LinuxRuntime.HOOK), GuestFiles.sync(source, root(), staged -> true));
        assertEquals("hook-2", read(LinuxRuntime.HOOK));
    }

    @Test void 훅이_없던_rootfs_에는_시험_없이_넣는다() throws IOException {
        apk("hook-1");
        // 새로 설치하는 중: 돌려 볼 게스트가 아직 없다
        assertEquals(3, GuestFiles.sync(source, root(), staged -> { throw new AssertionError("시험하면 안 된다"); }).size());
    }

    @Test void 목록이_없거나_밖을_가리키면_실패한다() {
        assertThrows(IOException.class, () -> GuestFiles.sync(source, root(), null), "게스트 파일이 안 든 APK");
        assets.put("rootfs.index", "644 ../../outside\n");
        assets.put("rootfs/../../outside", "x");
        assertThrows(IOException.class, () -> GuestFiles.sync(source, root(), null));
    }

    /** 확장이 선언하지 못하는 경로 (규격 6장): 목록의 파일에 더해 앱이 따로 넣는 것까지 */
    @Test void 앱의_파일_목록에_앱이_넣는_것이_모두_있다() throws IOException {
        apk("hook-1");
        GuestFiles.writeOwned(source, root(), true);
        List<String> owned = Arrays.asList(read("usr/local/share/deck/guest-files.list").split("\n"));
        for (String path : List.of("/usr/local/sbin/deck-guest-setup", "/" + LinuxRuntime.HOOK, "/usr/local/bin/deck-open", "/usr/local/bin/deck-desktop",
                "/usr/local/share/deck/fonts/Pretendard-Bold.otf", "/usr/local/bin/herdr", "/etc/passwd", "/etc/deck/pulse.pa", "/usr/local/share/deck/guest-files.list"))
            assertTrue(owned.contains(path), path);
        assertTrue(owned.stream().allMatch(p -> p.startsWith("/") && !p.startsWith("//")), owned.toString());
        assertFalse(new File(root(), "usr/local/share/deck/guest-files.list.new").exists());
    }

    @Test void herdr_를_쓰지_않던_우분투에서는_그_자리가_확장의_것이다() throws IOException {
        apk("hook-1");
        GuestFiles.writeOwned(source, root(), false);
        String owned = read("usr/local/share/deck/guest-files.list");
        assertFalse(owned.contains("herdr"), owned);
        assertTrue(owned.contains("/usr/local/lib/deck/timezone.sh"), "시간대는 누구에게나");
    }

    /** 표에 없는 파일을 넣으면 확장이 그 자리를 가로챌 수 있다: guest/assets/linux 의 것은 모두 표에 있어야 한다 */
    @Test void 묶는_게스트_프로그램은_모두_표에_있다() {
        List<String> table = new java.util.ArrayList<>();
        for (GuestScripts.Script g : GuestScripts.BASE) table.add(g.asset());
        for (GuestScripts.Script g : GuestScripts.DESKTOP) table.add(g.asset());
        for (GuestScripts.Script g : GuestScripts.HERDR) table.add(g.asset());
        for (String name : new File("../../guest/assets/linux").list())
            if (!name.equals("deck-machine-probe")) assertTrue(table.contains(name), name);   // 붙은 머신으로 보내는 것이라 게스트에 넣지 않는다
    }
}
