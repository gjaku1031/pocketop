package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/** 폰에서 rootfs 를 푸는 tar 리더 (#230): 앱 데이터 폴더에 맞춘 규칙과, 깨진·나쁜 tar 를 받지 않는지 */
class TarExtractTest {
    @TempDir Path tmp;

    private File root() { return tmp.resolve("root").toFile(); }
    private String read(String rel) throws IOException { return new String(Files.readAllBytes(root().toPath().resolve(rel)), StandardCharsets.UTF_8); }
    private String link(String rel) throws IOException { return Files.readSymbolicLink(root().toPath().resolve(rel)).toString(); }

    @Test void 파일과_폴더를_권한과_함께_푼다() throws IOException {
        TarExtract.Result r = TarExtract.extract(new TarBuilder().dir("./usr/", 0755).dir("./usr/bin/", 0755)
                .file("./usr/bin/tool", 0755, "#!/bin/sh\n").file("./etc/conf", 0644, "a=1\n").stream(), root(), false, null, null);
        assertEquals("#!/bin/sh\n", read("usr/bin/tool"));
        assertTrue(new File(root(), "usr/bin/tool").canExecute());
        assertFalse(new File(root(), "etc/conf").canExecute());
        assertEquals(1_700_000_000_000L, new File(root(), "etc/conf").lastModified(), "수정 시각을 지킨다 (캐시·pyc 가 원본 시각을 본다)");
        assertEquals(4, r.written, "usr, usr/bin, tool, conf (tar 에 항목이 없는 etc 는 만들기만 하고 세지 않는다)");
    }

    @Test void 쓰기_권한이_없는_폴더로_와도_안에_쓸_수_있게_둔다() throws IOException {
        TarExtract.extract(new TarBuilder().dir("./proc/", 0555).file("./proc/x", 0444, "1").stream(), root(), false, null, null);
        assertTrue(new File(root(), "proc").canWrite());
    }

    @Test void 절대_심링크는_rootfs_안_상대_경로로_바꾼다() throws IOException {
        TarExtract.extract(new TarBuilder().dir("./usr/bin/", 0755).file("./usr/bin/mawk", 0755, "x")
                .dir("./etc/alternatives/", 0755).symlink("./etc/alternatives/awk", "/usr/bin/mawk").stream(), root(), false, null, null);
        assertEquals("../../usr/bin/mawk", link("etc/alternatives/awk"));
        assertEquals("x", read("etc/alternatives/awk"), "폴더 이름이 바뀌어도 따라가는 링크");
    }

    @Test void 호스트를_봐야_하는_심링크와_상대_심링크는_그대로_둔다() throws IOException {
        TarExtract.extract(new TarBuilder().dir("./etc/", 0755).symlink("./etc/mtab", "/proc/mounts")
                .symlink("./bin", "usr/bin").stream(), root(), false, null, null);
        assertEquals("/proc/mounts", link("etc/mtab"));
        assertEquals("usr/bin", link("bin"));
    }

    @Test void 하드링크는_대상을_가리키는_상대_심링크가_된다() throws IOException {
        // Android 앱은 하드링크를 만들 수 없다 (SELinux)
        TarExtract.extract(new TarBuilder().dir("./usr/bin/", 0755).file("./usr/bin/perl", 0755, "perl")
                .hardlink("./usr/bin/perl5.40.1", "usr/bin/perl").dir("./usr/lib/x/", 0755).hardlink("./usr/lib/x/p", "usr/bin/perl").stream(), root(), false, null, null);
        assertEquals("perl", link("usr/bin/perl5.40.1"));
        assertEquals("../../bin/perl", link("usr/lib/x/p"));
        assertEquals("perl", read("usr/lib/x/p"));
    }

    @Test void 장치_파일은_건너뛴다() throws IOException {
        TarExtract.Result r = TarExtract.extract(new TarBuilder().dir("./dev/", 0755).device("./dev/null").file("./a", 0644, "a").stream(), root(), false, null, null);
        assertFalse(new File(root(), "dev/null").exists());
        assertEquals(1, r.skipped);
        assertEquals("a", read("a"), "건너뛴 뒤의 항목도 제대로 읽는다");
    }

    @Test void 긴_이름을_읽는다_GNU_와_pax() throws IOException {
        String gnu = "usr/share/" + "g".repeat(120) + "/file", pax = "usr/share/" + "p".repeat(130) + "/file";
        TarExtract.extract(new TarBuilder().gnuLongName(gnu).file("잘린이름", 0644, "gnu")
                .pax("path", pax).file("잘린이름2", 0644, "pax").file("./next", 0644, "next").stream(), root(), false, null, null);
        assertEquals("gnu", read(gnu));
        assertEquals("pax", read(pax));
        assertEquals("next", read("next"), "확장 헤더는 바로 다음 항목에만 적용된다");
    }

    @Test void 이미_있는_파일은_keepExisting_이면_덮지_않는다() throws IOException {
        Files.createDirectories(root().toPath().resolve("etc"));
        Files.write(root().toPath().resolve("etc/passwd"), "mine\n".getBytes(StandardCharsets.UTF_8));
        byte[] tar = new TarBuilder().dir("./etc/", 0755).file("./etc/passwd", 0644, "pack\n").file("./etc/new", 0644, "new\n").bytes();
        TarExtract.Result r = TarExtract.extract(new ByteArrayInputStream(tar), root(), true, null, null);
        assertEquals("mine\n", read("etc/passwd"));
        assertEquals("new\n", read("etc/new"));
        assertEquals(1, r.kept);
        TarExtract.extract(new ByteArrayInputStream(tar), root(), false, null, null);
        assertEquals("pack\n", read("etc/passwd"), "keepExisting 이 아니면 덮는다");
    }

    @Test void 규칙으로_빼거나_다른_곳에_푼다() throws IOException {
        TarExtract.Rule rule = (path, dir) -> path.startsWith("skip/") || path.equals("skip") ? null : path.equals("var/status") ? "aside/status" : path;
        TarExtract.Result r = TarExtract.extract(new TarBuilder().dir("./skip/", 0755).file("./skip/a", 0644, "big".repeat(400))
                .dir("./var/", 0755).file("./var/status", 0644, "s").file("./keep", 0644, "k").stream(), root(), false, rule, null);
        assertFalse(new File(root(), "skip").exists());
        assertFalse(new File(root(), "var/status").exists());
        assertEquals("s", read("aside/status"));
        assertEquals("k", read("keep"), "뺀 파일의 내용을 건너뛰고 다음 항목을 읽는다");
        assertEquals(2, r.skipped);
    }

    @Test void 폴더_자리의_심링크는_따라가서_그_안에_푼다() throws IOException {
        // usr-merge: lib -> usr/lib 인 rootfs 에 ./lib/x 가 든 tar
        TarExtract.extract(new TarBuilder().dir("./usr/lib/", 0755).symlink("./lib", "usr/lib").dir("./lib/", 0755).file("./lib/x", 0644, "x").stream(), root(), false, null, null);
        assertTrue(Files.isSymbolicLink(root().toPath().resolve("lib")));
        assertEquals("x", read("usr/lib/x"));
    }

    @Test void 위로_올라가는_이름과_밖으로_새는_심링크를_거부한다() throws IOException {
        assertThrows(IOException.class, () -> TarExtract.extract(new TarBuilder().file("../evil", 0644, "x").stream(), root(), false, null, null));
        assertFalse(Files.exists(tmp.resolve("evil")));
        File outside = tmp.resolve("outside").toFile();
        assertTrue(outside.mkdirs());
        assertThrows(IOException.class, () -> TarExtract.extract(new TarBuilder().symlink("./leak", "../outside").file("./leak/evil", 0644, "x").stream(), root(), false, null, null));
        assertEquals(0, outside.list().length);
        for (String at : new String[] {"./leak2/a/b/c", "./leak2/a/b/"}) {   // 막기 전에 밖에 폴더부터 만들지 않는다 (PR #118 리뷰)
            TarBuilder tar = new TarBuilder().symlink("./leak2", "../outside");
            assertThrows(IOException.class, () -> TarExtract.extract((at.endsWith("/") ? tar.dir(at, 0755) : tar.file(at, 0644, "x")).stream(), root(), false, null, null));
            assertEquals(0, outside.list().length, at);
        }
        assertThrows(IOException.class, () -> TarExtract.extract(new TarBuilder().symlink("./none", "../not-there").file("./none/a/x", 0644, "x").stream(), root(), false, null, null));
        assertFalse(Files.exists(tmp.resolve("not-there")), "끝이 없는 심링크 너머도");
    }

    /** 한 번 확인한 심링크를 같은 tar 가 다른 곳으로 바꿔도 그 너머에 쓰지 않는다 */
    @Test void 풀다가_바꿔_단_심링크로도_밖에_쓰지_못한다() throws IOException {
        Path outside = Files.createDirectories(tmp.resolve("outside"));
        assertThrows(IOException.class, () -> TarExtract.extract(new TarBuilder().dir("./in/", 0755).symlink("./l", "in").file("./l/a", 0644, "x")
                .symlink("./l", "../outside").file("./l/b", 0644, "x").stream(), root(), false, null, null));
        assertEquals("x", read("in/a"));
        assertEquals(0, outside.toFile().list().length);
    }

    @Test void 폴더의_권한과_시각은_만든_그_폴더에만_맞춘다() throws IOException {
        Path outside = Files.createDirectories(tmp.resolve("outside/sub"));
        java.nio.file.attribute.FileTime before = Files.getLastModifiedTime(outside);
        TarExtract.extract(new TarBuilder().dir("./in/", 0755).symlink("./l", "in").dir("./l/sub/", 0700).symlink("./l", "../outside").stream(), root(), false, null, null);
        assertTrue(Files.isDirectory(root().toPath().resolve("in/sub")));
        assertEquals(before, Files.getLastModifiedTime(outside));
    }

    @Test void 깨진_헤더와_잘린_tar_를_거부한다() {
        byte[] tar = new TarBuilder().file("./a", 0644, "hello").bytes();
        byte[] bad = tar.clone();
        bad[0] ^= 0x55;
        assertThrows(IOException.class, () -> TarExtract.extract(new ByteArrayInputStream(bad), root(), false, null, null), "체크섬");
        byte[] cut = java.util.Arrays.copyOf(tar, 512 + 3);
        assertThrows(IOException.class, () -> TarExtract.extract(new ByteArrayInputStream(cut), root(), false, null, null), "내용이 끊김");
        assertFalse(Files.exists(root().toPath().resolve("a"), LinkOption.NOFOLLOW_LINKS), "반쯤 쓴 파일이 제 이름으로 남지 않는다");
    }

    @Test void 끝_표시_없이_끝난_tar_는_잘린_것으로_본다() {
        // 게스트 zstd 가 항목 사이에서 죽으면 스트림은 헤더 경계에서 조용히 끝난다: 다 푼 것으로 보면 안 된다
        byte[] tar = new TarBuilder().file("./a", 0644, "hello").file("./b", 0644, "world").bytes();
        byte[] noEnd = java.util.Arrays.copyOf(tar, tar.length - 1024);
        assertThrows(IOException.class, () -> TarExtract.extract(new ByteArrayInputStream(noEnd), root(), false, null, null));
    }

    @Test void 데스크탑_팩_규칙은_상태_파일을_꺼내고_Valve_자산을_뺀다() {
        assertEquals("var/lib/pocketop/pack/status", DesktopPack.RULE.map("var/lib/dpkg/status", false));
        assertEquals("var/lib/pocketop/pack/passwd", DesktopPack.RULE.map("etc/passwd", false));
        assertEquals("var/lib/pocketop/pack/orig-status", DesktopPack.RULE.map("usr/share/droiddeck/desktop/originals/var/lib/dpkg/status", false));
        assertEquals(null, DesktopPack.RULE.map("usr/share/plasma/look-and-feel/com.valve.vapor.desktop", true));
        assertEquals(null, DesktopPack.RULE.map("usr/share/plasma/look-and-feel/com.valve.vapor.desktop/contents/defaults", false));
        assertEquals(null, DesktopPack.RULE.map("usr/share/color-schemes/Vapor.colors", false));
        assertEquals(null, DesktopPack.RULE.map("etc/xdg/kdeglobals", false));
        assertEquals("etc/xdg/kwinrc", DesktopPack.RULE.map("etc/xdg/kwinrc", false));
        assertEquals("usr/share/plasma/look-and-feel/org.kde.breezedark.desktop/metadata.json",
                DesktopPack.RULE.map("usr/share/plasma/look-and-feel/org.kde.breezedark.desktop/metadata.json", false));
    }
}
