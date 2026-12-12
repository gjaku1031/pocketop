package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.guest.TarBuilder;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/** 묶음 검사와 해시: 검사 도구의 --selftest 가 보는 것과 같은 것을 앱에서도 (규격 2장) */
class BundleTest {
    private static final Bundle.Images NO_IMAGES = f -> null;
    @TempDir Path dir;

    private void write(String rel, byte[] content, boolean executable) throws IOException {
        Path f = dir.resolve(rel);
        Files.createDirectories(f.getParent());
        Files.write(f, content);
        assertTrue(f.toFile().setExecutable(executable));
    }

    private static byte[] text(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    private static byte[] png(int w, int h) {
        return ByteBuffer.allocate(24).putLong(0x89504E470D0A1A0AL).putInt(13).putInt(0x49484452).putInt(w).putInt(h).array();
    }

    /** 예제 tiles 가 가리키는 파일을 모두 갖춘 묶음 */
    private Manifest tiles() throws IOException {
        write("extension.json", Examples.bytes("examples/tiles/extension.json"), false);
        write("install.sh", text("#!/bin/sh\n"), true);
        write("bin/hello-note", text("#!/bin/sh\n"), true);
        write("icons/term.png", png(64, 64), false);
        return Examples.manifest(Examples.one("tiles"));
    }

    private List<String> wrong(Manifest m) throws IOException { return Bundle.open(dir.toFile()).check(m, NO_IMAGES).stream().map(Problem::at).toList(); }
    private void refused() { assertEquals("bundle", assertThrows(BadManifestException.class, () -> Bundle.open(dir.toFile())).problems.get(0).rule()); }

    @Test void 해시는_규격의_정의대로다() throws Exception {
        tiles();
        StringBuilder all = new StringBuilder();
        for (String line : List.of("x bin/hello-note", "- extension.json", "- icons/term.png", "x install.sh"))
            all.append(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(dir.resolve(line.substring(2)))))).append(' ').append(line).append('\n');
        String want = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text(all.toString())));
        assertEquals(want, Bundle.open(dir.toFile()).digest());
        assertTrue(dir.resolve("install.sh").toFile().setExecutable(false));
        assertNotEquals(want, Bundle.open(dir.toFile()).digest(), "실행 권한도 해시에 든다");
        assertTrue(dir.resolve("install.sh").toFile().setExecutable(true));
        assertEquals(want, Bundle.open(dir.toFile()).digest());
        write("icons/term.png", png(64, 65), false);
        assertNotEquals(want, Bundle.open(dir.toFile()).digest());
    }

    /** 같은 계정의 다른 프로그램이 사이에 바꿔치기해도, 사람에게 보이는 manifest 는 해시에 든 그것이다 */
    @Test void 연_뒤에_바뀐_manifest_는_보이지도_해시에_들지도_않는다() throws IOException {
        tiles();
        Bundle b = Bundle.open(dir.toFile());
        String digest = b.digest();
        write("extension.json", text("{}"), false);
        assertArrayEquals(Examples.bytes("examples/tiles/extension.json"), b.manifest());
        assertEquals(digest, b.digest());
        assertNotEquals(digest, Bundle.open(dir.toFile()).digest());
    }

    @Test void 가리키는_파일이_있고_스크립트는_실행할_수_있어야_한다() throws IOException {
        Manifest m = tiles();
        assertEquals(List.of(), wrong(m));
        for (String f : List.of("install.sh", "bin/hello-note")) assertTrue(dir.resolve(f).toFile().setExecutable(false));
        assertEquals(List.of("/install", "/commands/0"), wrong(m));
        for (String f : List.of("install.sh", "bin/hello-note", "icons/term.png")) Files.delete(dir.resolve(f));
        assertEquals(List.of("/install", "/commands/0", "/tiles/2/icon"), wrong(m));
    }

    @Test void 큰_그림과_그림이_아닌_것을_거절한다() throws IOException {
        Manifest m = tiles();
        write("icons/term.png", png(Bundle.MAX_ICON, Bundle.MAX_ICON), false);
        assertEquals(List.of(), wrong(m));
        for (byte[] bad : List.of(png(Bundle.MAX_ICON, Bundle.MAX_ICON + 1), png(-1, 10), png(0, 10), text("\u0089PNG"), new byte[0], text("<svg xmlns='http://www.w3.org/2000/svg'/>"))) {
            write("icons/term.png", bad, false);
            assertEquals(List.of("/tiles/2/icon"), wrong(m), Arrays.toString(bad));
        }
    }

    @Test void 배경과_설정의_후보도_본다() throws IOException {
        Map<String, Object> json = Examples.one("wallpaper");
        Examples.set(json, "/settings/0/choices/-", Examples.object("image", "pictures/big.jpg"));
        Examples.set(json, "/settings/0/choices/-", Examples.object("image", "assets/missing.jpg"));
        write("extension.json", text("{}"), false);
        write("pictures/plain.png", png(Bundle.MAX_IMAGE, 100), false);
        write("pictures/big.jpg", text("jpg"), false);
        Bundle b = Bundle.open(dir.toFile());
        Manifest m = Examples.manifest(json);
        assertEquals(List.of("/settings/0/choices/4/image"), b.check(m, f -> new int[] {8192, 8192}).stream().map(Problem::at).toList());
        assertEquals(List.of("/settings/0/choices/3/image", "/settings/0/choices/4/image"), b.check(m, f -> new int[] {8193, 1}).stream().map(Problem::at).toList());
        assertEquals(List.of("/settings/0/choices/3/image", "/settings/0/choices/4/image"), b.check(m, NO_IMAGES).stream().map(Problem::at).toList());
    }

    @Test void 링크와_못_쓰는_이름과_자산_자리를_거절한다() throws IOException {
        tiles();
        for (String link : List.of("link", "icons/link")) {
            for (String to : List.of("/etc/passwd", "extension.json", ".")) {
                Files.createSymbolicLink(dir.resolve(link), Path.of(to));
                refused();
                Files.delete(dir.resolve(link));
            }
        }
        for (String name : List.of("a b", "a\nb", "a:b", "icons/a'b")) {
            write(name, text(""), false);
            refused();
            Files.delete(dir.resolve(name));
        }
        Files.createDirectory(dir.resolve("assets"));
        refused();
        Files.delete(dir.resolve("assets"));
        write("icons/assets", text(""), false);
        Bundle.open(dir.toFile());
        Files.delete(dir.resolve("extension.json"));
        refused();
    }

    @Test void 개수와_크기의_상한() throws IOException {
        tiles();
        for (int i = 4; i < Bundle.MAX_FILES; i++) write("many/" + i, new byte[0], false);
        Bundle.open(dir.toFile());
        write("many/more", new byte[0], false);
        refused();
        Files.delete(dir.resolve("many/more"));
        Files.delete(dir.resolve("many/4"));
        write("big", new byte[(int) Bundle.MAX_BYTES], false);
        refused();
    }

    /** extensions/examples 의 확장은 우분투만 깔린 폰에 그대로 깔린다 (규격 9장). 판은 처음 공개하는 판 */
    @Test void 깔_수_있는_예제_확장은_모두_통과한다() throws Exception {
        File[] examples = new File("../../extensions/examples").listFiles(File::isDirectory);
        assertTrue(examples != null && examples.length > 0);
        FitTest.Phone phone = new FitTest.Phone();
        phone.version = "0.1.0";
        phone.ubuntu = Fit.Ubuntu.BASE;
        for (File example : examples) {
            Bundle b = Bundle.open(example);
            Object json = StrictJson.parse(b.manifest());
            assertNull(Fit.head(Examples.reader().head(json), phone), example.getName());
            Manifest m = Examples.reader().full(json);
            assertEquals(List.of(), b.check(m, NO_IMAGES), example.getName());
            assertNull(Fit.rest(m, Origin.FILE, phone), example.getName());
        }
    }

    // ================= 압축 =================
    private static InputStream gz(byte[] tar) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (GZIPOutputStream z = new GZIPOutputStream(b)) { z.write(tar); }
        return new ByteArrayInputStream(b.toByteArray());
    }

    @Test void 맨_위나_폴더_하나에_든_묶음을_푼다() throws IOException {
        File flat = dir.resolve("flat").toFile(), nested = dir.resolve("nested").toFile();
        assertEquals(flat, BundleArchive.unpack(gz(new TarBuilder().file("extension.json", 0644, "{}").file("bin/a", 0755, "").bytes()), flat));
        assertTrue(new File(flat, "bin/a").canExecute());
        File got = BundleArchive.unpack(gz(new TarBuilder().dir("hello-1.0/", 0755).file("hello-1.0/extension.json", 0644, "{}").bytes()), nested);
        assertEquals(new File(nested, "hello-1.0"), got);
        assertEquals("{}", new String(Bundle.open(got).manifest(), StandardCharsets.UTF_8));
    }

    @Test void 밖으로_나가거나_링크가_든_압축은_받지_않는다() throws IOException {
        assertThrows(IOException.class, () -> BundleArchive.unpack(gz(new TarBuilder().file("../evil", 0644, "x").bytes()), dir.resolve("a").toFile()));
        assertFalse(Files.exists(dir.resolve("evil")));
        File linked = BundleArchive.unpack(gz(new TarBuilder().file("extension.json", 0644, "{}").symlink("bin", "/etc").bytes()), dir.resolve("b").toFile());
        assertThrows(BadManifestException.class, () -> Bundle.open(linked));
        File hard = BundleArchive.unpack(gz(new TarBuilder().file("extension.json", 0644, "{}").hardlink("copy", "extension.json").bytes()), dir.resolve("c").toFile());
        assertThrows(BadManifestException.class, () -> Bundle.open(hard));
    }

    @Test void 작게_압축된_큰_파일은_다_풀기_전에_멈춘다() throws IOException {
        InputStream bomb = gz(new TarBuilder().file("extension.json", 0644, "{}").file("zeros", 0644, "\0".repeat((int) BundleArchive.MAX_TAR + 1)).bytes());
        assertTrue(bomb.available() < 100_000);
        assertThrows(BadManifestException.class, () -> BundleArchive.unpack(bomb, dir.resolve("bomb").toFile()));
    }
}
