package io.github.gjaku1031.pocketop.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.guest.TarBuilder;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.zip.GZIPOutputStream;

/** 묶음 받기 (#37): 묶음 해시가 목록과 다르면 남기지 않는다 */
class BundleFetchTest {
    /** 아래 세 파일의 묶음 해시. tools/ci/ext-manifest-check.py --digest 가 낸 값이다: 앱과 CI 가 같은 법으로 세는지도 본다 */
    private static final String DIGEST = "bb56e706435a61d73a68fdc9a40df3ab64714ade4cabeac7b08b81f9d43faf3a";
    private static final String MANIFEST = "{\"id\":\"alice.note\",\"version\":\"1.2.0\"}\n";
    private static final String TOP = "alice-pocketop-note-aaaaaaa/";

    @TempDir Path tmp;
    private byte[] archive;

    private BundleFetch fetch() {
        return new BundleFetch(new CatalogSource() {
            @Override public String head() { throw new AssertionError(); }
            @Override public byte[] file(String commit, String name) { throw new AssertionError(); }
            @Override public InputStream archive(Repository r, String commit) { return new ByteArrayInputStream(archive); }
        }, root());
    }

    private File root() { return tmp.resolve("bundles").toFile(); }

    private static ExtensionEntry entry(String path, String sha256) throws JSONException {
        return ExtensionEntry.parse(new JSONObject().put("id", "alice.note").put("version", "1.2.0").put("repository", "https://github.com/alice/pocketop-note")
                .put("path", path).put("commit", "a".repeat(40)).put("sha256", sha256).put("tag", "v1.2.0").put("manifest", new JSONObject(MANIFEST)), false);
    }

    /** GitHub 이 주는 꼴: pax 전역 헤더, 맨 위 폴더, 0664·0775 */
    private static TarBuilder repo(String prefix) {
        return new TarBuilder().entry("pax_global_header", 'g', 0666, "", ("52 comment=" + "a".repeat(40) + "\n").getBytes(StandardCharsets.UTF_8))
                .dir(TOP, 0775).file(TOP + "README.md", 0664, "저장소의 다른 파일").symlink(TOP + "link", "README.md")
                .file(TOP + prefix + "extension.json", 0664, MANIFEST)
                .file(TOP + prefix + "install.sh", 0775, "#!/bin/sh\n")
                .file(TOP + prefix + "bin/hello", 0775, "#!/bin/sh\necho hi\n");
    }

    private static byte[] gz(byte[] b) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream z = new GZIPOutputStream(out)) { z.write(b); }
        return out.toByteArray();
    }

    private void refused(CatalogFailure.Reason want, String path, String sha256) {
        CatalogFailure e = assertThrows(CatalogFailure.class, () -> fetch().fetch(entry(path, sha256)));
        assertEquals(want, e.reason, () -> String.valueOf(e.getCause()));
        String[] left = root().list();
        assertTrue(left == null || left.length == 0, "남은 것: " + Arrays.toString(left));
    }

    @Test void 해시가_맞으면_묶음_폴더만_푼다() throws Exception {
        archive = gz(repo("ext/note/").bytes());
        BundleFetch f = fetch();
        BundleFetch.Bundle b = f.fetch(entry("ext/note", DIGEST));
        assertEquals("alice.note", b.manifest.getString("id"));
        assertEquals(MANIFEST, Files.readString(b.dir.toPath().resolve("extension.json")));
        assertTrue(Files.isExecutable(b.dir.toPath().resolve("bin/hello")));
        assertFalse(Files.isExecutable(b.dir.toPath().resolve("extension.json")));
        assertEquals(3, b.dir.list().length);   // README.md 는 묶음 밖이다
        f.discard(b);
        assertFalse(b.dir.exists());
    }

    @Test void 다시_받으면_그_사이_바뀐_폴더를_버린다() throws Exception {
        archive = gz(repo("ext/note/").bytes());
        BundleFetch f = fetch();
        File dir = f.fetch(entry("ext/note", DIGEST)).dir;
        Files.writeString(dir.toPath().resolve("extra"), "끼어든 파일");
        assertFalse(new File(f.fetch(entry("ext/note", DIGEST)).dir, "extra").exists());
    }

    /** 완료 조건 2 */
    @Test void 해시가_다르면_거부하고_지운다() throws Exception {
        archive = gz(repo("ext/note/").bytes());
        refused(CatalogFailure.Reason.DIGEST, "ext/note", "0".repeat(64));
        archive = gz(repo("ext/note/").file(TOP + "ext/note/more", 0644, "").bytes());   // 파일이 늘었다
        refused(CatalogFailure.Reason.DIGEST, "ext/note", DIGEST);
        archive = gz(new TarBuilder().file(TOP + "extension.json", 0644, MANIFEST).file(TOP + "install.sh", 0755, "#!/bin/sh\n")
                .file(TOP + "bin/hello", 0644, "#!/bin/sh\necho hi\n").bytes());   // 실행 권한만 다르다
        refused(CatalogFailure.Reason.DIGEST, "", DIGEST);
    }

    @Test void 저장소_맨_위가_묶음이면_링크도_묶음의_것이다() throws Exception {
        archive = gz(repo("").bytes());
        refused(CatalogFailure.Reason.BUNDLE, "", DIGEST);
        archive = gz(new TarBuilder().file(TOP + "extension.json", 0664, MANIFEST).file(TOP + "install.sh", 0775, "#!/bin/sh\n")
                .file(TOP + "bin/hello", 0775, "#!/bin/sh\necho hi\n").bytes());
        assertEquals("alice.note", fetch().fetch(entry("", DIGEST)).entry.id);
    }

    @Test void 이름이_비슷한_폴더는_묶음이_아니다() throws Exception {
        archive = gz(repo("ext/note-old/").bytes());
        refused(CatalogFailure.Reason.BUNDLE, "ext/note", DIGEST);
    }

    @Test void 폴더_밖으로_나가는_이름과_assets_를_거부한다() throws Exception {
        for (String name : new String[]{"../../evil", "a/../../../evil", "./x", "a//b", "빈 칸", "assets/x", "assets"}) {
            archive = gz(repo("ext/note/").file(TOP + "ext/note/" + name, 0644, "x").bytes());
            refused(CatalogFailure.Reason.BUNDLE, "ext/note", DIGEST);
        }
        assertFalse(tmp.resolve("evil").toFile().exists());
    }

    @Test void 너무_큰_묶음을_거부한다() throws Exception {
        archive = gz(repo("ext/note/").file(TOP + "ext/note/big", 0644, "x".repeat(8 << 20)).bytes());
        refused(CatalogFailure.Reason.BUNDLE, "ext/note", DIGEST);
    }

    @Test void 받다_끊기면_남기지_않는다() throws Exception {
        byte[] whole = gz(repo("ext/note/").bytes());
        archive = Arrays.copyOf(whole, whole.length / 2);
        assertThrows(IOException.class, () -> fetch().fetch(entry("ext/note", DIGEST)));
        assertEquals(0, root().list().length);
    }
}
