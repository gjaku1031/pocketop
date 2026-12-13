package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.gjaku1031.pocketop.catalog.Repository;
import io.github.gjaku1031.pocketop.catalog.TestCatalog;
import io.github.gjaku1031.pocketop.guest.TarBuilder;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** 주소로 더한 저장소에서 확장 찾기 (결정 92): 색인(tools/ci/ext-index.py)과 같은 폴더를 본다 */
class RepositoryLookTest {
    private static final Repository ALICE = Repository.of("https://github.com/Alice/tools");

    @TempDir Path dir;
    private final TarBuilder tar = new TarBuilder();

    private RepositoryLookTest bundle(String folder, String id) {
        tar.file("alice-tools-fffffff/" + folder + "extension.json", 0644, new JSONObject(FakeExtensionPort.manifest(id, "1.0.0")).toString());
        return this;
    }

    private RepositoryLook look() throws IOException {
        Path work = dir.resolve("a/b/c/look");
        try {
            return RepositoryLook.at(new TestCatalog().catalog(dir.resolve("lists").toFile(), List.of(), r -> FakeExtensionPort.archive(tar).open(), () -> 1), ALICE, work.toFile(), () -> false);
        } finally {
            assertFalse(Files.exists(work), "풀어 본 것은 남기지 않는다");
        }
    }

    @Test void 세_단계_안의_묶음을_모두_찾고_묶음_안의_것은_보지_않는다() throws Exception {
        bundle("ext/deep/note/", "alice.deep").bundle("one/", "alice.one").bundle("one/examples/", "alice.inner").bundle("a/b/c/d/", "alice.far").bundle("one-more/", "alice.more");
        tar.file("alice-tools-fffffff/one/not-extension.json", 0644, "{}");
        RepositoryLook r = look();
        assertEquals(List.of("one", "one-more", "ext/deep/note"), r.entries().stream().map(e -> e.path).toList());
        assertEquals(List.of("alice.one", "alice.more", "alice.deep"), r.entries().stream().map(e -> e.id).toList());
        assertEquals(List.of(), r.notes());
    }

    @Test void 맨_위가_묶음이면_그것_하나다() throws Exception {
        bundle("", "alice.top").bundle("examples/", "alice.example");
        assertEquals(List.of("alice.top"), look().entries().stream().map(e -> e.id).toList());
    }

    /** 폴더 이름도 남이 쓴 글이다 */
    @Test void 쓸_수_없는_묶음만_까닭과_함께_뺀다() throws Exception {
        bundle("good/", "alice.good").bundle("same/", "alice.good").bundle("fake/", "ssh").bundle("other/", "bob.note");
        tar.file("alice-tools-fffffff/broken/extension.json", 0644, "{").file("alice-tools-fffffff/list/extension.json", 0644, "[]").file("alice-tools-fffffff/link/extension.json", 0644, "{}").symlink("alice-tools-fffffff/link/x", "/etc/passwd");
        bundle("bad name/", "alice.bad");
        RepositoryLook r = look();
        assertEquals(List.of("alice.good"), r.entries().stream().map(e -> e.id).toList());
        assertEquals(List.of(UntrustedText.word("bad name") + ": 확장 규격에 맞지 않아요", "broken: 확장 규격에 맞지 않아요", "fake: id 가 alice. 으로 시작해야 해요", "link: 확장 규격에 맞지 않아요",
                "list: 확장 규격에 맞지 않아요", "other: id 가 alice. 으로 시작해야 해요", "same: 확장 규격에 맞지 않아요"), r.notes());
    }

    @Test void 너무_많으면_보지_않은_수를_말한다() throws Exception {
        for (int i = 10; i < 33; i++) bundle("e" + i + "/", "alice.e" + i);
        RepositoryLook r = look();
        assertEquals(20, r.entries().size());
        assertEquals(List.of("한 저장소에서 확장은 20개까지만 봐요. 3개는 보지 않았어요"), r.notes());
    }

    @Test void 그만두면_멈춘다() {
        bundle("", "alice.top");
        TestCatalog list = new TestCatalog();
        assertThrows(BundleArchive.Stopped.class, () -> RepositoryLook.at(list.catalog(dir.resolve("lists").toFile(), List.of(), r -> FakeExtensionPort.archive(tar).open(), () -> 1), ALICE, dir.resolve("a/b/c/look").toFile(), () -> true));
        assertFalse(Files.exists(dir.resolve("a/b/c/look")));
    }
}
