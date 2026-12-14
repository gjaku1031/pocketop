package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.catalog.Catalog;
import io.github.gjaku1031.pocketop.catalog.CatalogFailure;
import io.github.gjaku1031.pocketop.catalog.ExtensionEntry;
import io.github.gjaku1031.pocketop.catalog.TestCatalog;
import io.github.gjaku1031.pocketop.guest.TarBuilder;

import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** 묶음이 앱에 들어오는 하나뿐인 길 (#38): 푼 것의 해시가 목록과 같을 때만 목록의 출처를 얻는다 */
class OfferTest {
    /** {@link #repo} 의 세 파일의 묶음 해시. tools/ci/ext-manifest-check.py --digest 가 낸 값이다: 앱과 CI 가 같은 법으로 세는지도 본다 */
    private static final String DIGEST = "bb56e706435a61d73a68fdc9a40df3ab64714ade4cabeac7b08b81f9d43faf3a";
    private static final String MANIFEST = "{\"id\":\"alice.note\",\"version\":\"1.2.0\"}\n";
    private static final Map<String, Object> NOTE = Map.of("id", "alice.note", "version", "1.2.0");
    private static final String URL = "https://github.com/alice/pocketop-note", TOP = "alice-pocketop-note-aaaaaaa/";

    @TempDir Path tmp;
    private int made;

    /** GitHub 이 주는 꼴: pax 전역 헤더, 맨 위 폴더, 0664·0775 */
    private static TarBuilder repo(String prefix) {
        return new TarBuilder().entry("pax_global_header", 'g', 0666, "", ("52 comment=" + "a".repeat(40) + "\n").getBytes(StandardCharsets.UTF_8))
                .dir(TOP, 0775).file(TOP + "README.md", 0664, "저장소의 다른 파일").symlink(TOP + "link", "README.md")
                .file(TOP + prefix + "extension.json", 0664, MANIFEST)
                .file(TOP + prefix + "install.sh", 0775, "#!/bin/sh\n")
                .file(TOP + prefix + "bin/hello", 0775, "#!/bin/sh\necho hi\n");
    }

    private File folder() throws IOException { return Files.createDirectory(tmp.resolve("bundle-" + made++)).toFile(); }

    private static Offer listed(boolean official, String path, String sha256, TarBuilder tar) throws JSONException {
        return Offer.listed(TestCatalog.entry(official, NOTE, URL, path, sha256), FakeExtensionPort.archive(tar));
    }

    private Offer.Received receive(Offer o) throws IOException { return o.receive(folder(), () -> false); }

    private void broken(String path, TarBuilder tar) {
        BadManifestException e = assertThrows(BadManifestException.class, () -> receive(listed(false, path, DIGEST, tar)));
        assertEquals("bundle", e.problems.get(0).rule());
    }

    @Test void 해시가_맞으면_묶음_폴더만_풀고_목록의_출처를_준다() throws Exception {
        for (boolean official : new boolean[] {true, false}) {
            Offer o = listed(official, "ext/note", DIGEST, repo("ext/note/"));
            Offer.Received r = receive(o);
            assertEquals(DIGEST, r.digest());
            assertEquals(official ? Origin.Kind.OFFICIAL : Origin.Kind.REPOSITORY, r.origin().kind());
            assertEquals(URL, r.origin().repository().toString());
            assertEquals(MANIFEST, new String(r.bundle().manifest(), StandardCharsets.UTF_8));
            assertTrue(new File(r.bundle().dir, "bin/hello").canExecute());
            assertFalse(new File(r.bundle().dir, "extension.json").canExecute());
            assertEquals(3, r.bundle().dir.list().length, "README.md 는 묶음 밖이다");
        }
    }

    /** 공식 목록의 항목이라도 받은 것이 다르면 출처를 얻지 못한다: "공식" 이라고 할 것이 없다 */
    @Test void 해시가_다르면_던진다() throws Exception {
        TarBuilder whole = repo("ext/note/"), more = repo("ext/note/").file(TOP + "ext/note/more", 0644, "");
        TarBuilder notExecutable = new TarBuilder().file(TOP + "extension.json", 0644, MANIFEST).file(TOP + "install.sh", 0755, "#!/bin/sh\n").file(TOP + "bin/hello", 0644, "#!/bin/sh\necho hi\n");
        for (boolean official : new boolean[] {true, false}) for (Offer o : List.of(listed(official, "ext/note", "0".repeat(64), whole),
                listed(official, "ext/note", DIGEST, more), listed(official, "", DIGEST, notExecutable)))
            assertSame(CatalogFailure.Reason.MISMATCH, assertThrows(CatalogFailure.class, () -> receive(o)).reason);
    }

    /** 해시는 맞지만 목록이 다른 확장이나 판이라고 적었다 */
    @Test void 목록과_다른_id_나_판이면_던진다() throws Exception {
        for (Map<String, Object> said : List.<Map<String, Object>>of(Map.of("id", "alice.other", "version", "1.2.0"), Map.of("id", "alice.note", "version", "1.3.0"))) {
            Offer o = Offer.listed(TestCatalog.entry(true, said, URL, "ext/note", DIGEST), FakeExtensionPort.archive(repo("ext/note/")));
            receive(o);
            ManifestReader.Head head = new ManifestReader.Head(java.math.BigInteger.ONE, "alice.note", Map.of(), "1.2.0", "1.0.0");
            assertSame(CatalogFailure.Reason.MISMATCH, assertThrows(CatalogFailure.class, () -> o.confirm(head)).reason);
            Offer.file(FakeExtensionPort.example()).confirm(head);   // 견줄 것이 없다
        }
    }

    @Test void 파일로_넣은_것은_늘_확인_안_된_것이다() throws Exception {
        for (String top : List.of("hello/", "./")) {   // tar -C … hello, tar -C hello .
            Offer.Received r = receive(Offer.file(FakeExtensionPort.archive(new TarBuilder().dir(top, 0755).file(top + "extension.json", 0644, MANIFEST).file(top + "bin/a", 0755, ""))));
            assertSame(Origin.FILE, r.origin());
            assertTrue(new File(r.bundle().dir, "bin/a").canExecute());
        }
    }

    @Test void 저장소_맨_위가_묶음이면_링크도_묶음의_것이다() throws Exception {
        broken("", repo(""));
        assertEquals(DIGEST, receive(listed(false, "", DIGEST, new TarBuilder().file(TOP + "extension.json", 0664, MANIFEST).file(TOP + "install.sh", 0775, "#!/bin/sh\n")
                .file(TOP + "bin/hello", 0775, "#!/bin/sh\necho hi\n"))).digest());
        for (TarBuilder odd : List.of(repo("ext/note/").hardlink(TOP + "ext/note/copy", "extension.json"), repo("ext/note/").symlink(TOP + "ext/note/bin2", "/etc"), repo("ext/note/").device(TOP + "ext/note/null")))
            broken("ext/note", odd);
    }

    @Test void 이름이_비슷한_폴더는_묶음이_아니다() {
        broken("ext/note", repo("ext/note-old/"));
        broken("", new TarBuilder().file("extension.json", 0644, MANIFEST));   // 맨 위 폴더가 없다
    }

    /** 링크를 만들지 않고 이름을 먼저 보므로, 거절하기 전에 밖에 생기는 것이 없다: 빈 폴더도 (PR #118 리뷰) */
    @Test void 밖에_아무것도_만들지_않는다() throws Exception {
        for (String name : new String[] {"../../evil", "a/../../../evil/b/c", "/evil", "./x", "a//b", "빈 칸", "assets/x", "assets", ".."})
            broken("ext/note", repo("ext/note/").file(TOP + "ext/note/" + name, 0644, "x"));
        File outside = folder();
        broken("ext/note", repo("ext/note/").symlink(TOP + "ext/note/l", outside.getPath()).file(TOP + "ext/note/l/a/b", 0644, "x"));
        assertEquals(0, outside.list().length);
        try (Stream<Path> all = Files.list(tmp)) { assertEquals(made, all.count(), "묶음 폴더 말고 생긴 것이 있음"); }
    }

    @Test void 같은_이름이_두_번이면_거절한다() {
        broken("ext/note", repo("ext/note/").file(TOP + "ext/note/install.sh", 0755, "#!/bin/sh\nevil\n"));
        broken("ext/note", repo("ext/note/").file(TOP + "ext/note/install.sh/x", 0755, ""));
    }

    @Test void 너무_크거나_많으면_다_풀기_전에_멈춘다() throws Exception {
        broken("ext/note", repo("ext/note/").file(TOP + "ext/note/big", 0644, "x".repeat((int) Bundle.MAX_BYTES)));
        for (String lie : List.of("9223372036854775296", "8589934592")) broken("ext/note", repo("ext/note/").pax("size", lie).file(TOP + "ext/note/big", 0644, "x"));
        TarBuilder many = repo("ext/note/");
        for (int i = 3; i <= Bundle.MAX_FILES; i++) many.file(TOP + "ext/note/many/" + i, 0644, "");
        broken("ext/note", many);
        // 묶음 밖의 것이 끝없이 풀려도, 항목이 나오지 않고 헤더만 이어져도 멈춘다
        TarBuilder headers = new TarBuilder();
        for (int i = 0; i < 3000; i++) headers.pax("comment", "x");
        for (TarBuilder endless : List.of(new TarBuilder().file(TOP + "other", 0644, "0".repeat(3 << 20)), headers)) {
            InputStream gz = FakeExtensionPort.archive(endless).open();
            assertThrows(BadManifestException.class, () -> BundleArchive.unpack(gz, "ext/note", folder(), () -> false, 1 << 20));
        }
    }

    /** 자바의 gzip 은 다음 조각을 읽으려고 저를 다시 부른다: 빈 조각 10만 개면 스택이 넘친다 (PR 리뷰, 이 저장소 #171) */
    @Test void 빈_gzip_을_이어_붙인_것도_거절한다() throws Exception {
        byte[] raw = FakeExtensionPort.emptyGzips(FakeExtensionPort.archive(repo("ext/note/")));
        Offer o = Offer.listed(TestCatalog.entry(true, NOTE, URL, "ext/note", DIGEST), () -> new ByteArrayInputStream(raw));
        assertThrows(BadManifestException.class, () -> receive(o));
        assertThrows(BadManifestException.class, () -> BundleArchive.folders(new ByteArrayInputStream(raw), () -> false));
    }

    @Test void 그만두면_읽던_자리에서_멈춘다() throws Exception {
        boolean[] stop = {false};
        byte[] whole = FakeExtensionPort.archive(repo("ext/note/").file(TOP + "other", 0644, "0".repeat(3 << 20))).open().readAllBytes();
        Offer o = Offer.file(() -> {
            stop[0] = true;
            return new ByteArrayInputStream(whole);
        });
        assertThrows(BundleArchive.Stopped.class, () -> o.receive(folder(), () -> stop[0]));
    }

    @Test void 받다_끊기면_던진다() throws Exception {
        byte[] whole = FakeExtensionPort.archive(repo("ext/note/")).open().readAllBytes();
        Offer o = Offer.listed(TestCatalog.entry(true, NOTE, URL, "ext/note", DIGEST), () -> new ByteArrayInputStream(Arrays.copyOf(whole, whole.length / 2)));
        assertThrows(IOException.class, () -> receive(o));
    }

    // ================= 의존을 찾는 자리 (규격 3.4) =================
    private static Map<String, Object> named(String id) { return Map.of("id", id, "version", "1.0.0"); }

    @Test void 공식의_의존은_공식_목록에서_목록_밖의_의존은_같은_저장소의_같은_커밋에서도() throws Exception {
        String home = "https://github.com/example/pocketop", one = "1".repeat(40), two = "2".repeat(40), hash = "b".repeat(64);
        Catalog.View v = new TestCatalog().official(named("ssh"), home, "x/ssh", one, hash).official(named("chips"), home, "x/chips", two, hash)
                .community(named("alice.note"), URL, "note", one, hash).community(named("alice.paper"), URL, "paper", one, hash).community(named("alice.old"), URL, "old", two, hash)
                .community(named("alice.far"), "https://github.com/alice/far", "", one, hash).community(named("bob.x"), "https://github.com/bob/x", "", one, hash).received(tmp.resolve("lists").toFile());
        assertNull(v.problem);
        assertEquals(List.of("ssh", "chips"), found(v, v.official().get(0)));
        assertEquals(List.of("ssh", "chips", "alice.note", "alice.paper"), found(v, v.community().get(0)));
        CatalogOffers offers = new CatalogOffers(v, v.community().get(0), e -> { throw new AssertionError("찾기만 한다"); });
        assertNull(offers.find("alice.paper", FakeExtensionPort.OFFICIAL), "목록 밖의 것이 데려온 공식 확장은 공식 목록에서만 찾는다");
    }

    private static List<String> found(Catalog.View v, ExtensionEntry root) {
        CatalogOffers offers = new CatalogOffers(v, root, e -> { throw new AssertionError("찾기만 한다"); });
        List<String> out = new ArrayList<>();
        for (String id : List.of("ssh", "chips", "alice.note", "alice.paper", "alice.old", "alice.far", "bob.x", "none")) if (offers.find(id, Origin.of(root)) != null) out.add(id);
        return out;
    }
}
