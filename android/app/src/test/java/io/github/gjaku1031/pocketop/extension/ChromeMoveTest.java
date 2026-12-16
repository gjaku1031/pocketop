package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.catalog.Catalog;
import io.github.gjaku1031.pocketop.catalog.TestCatalog;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.notice.TestNotices;
import io.github.gjaku1031.pocketop.notice.UnlockSkip;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** 앱이 깔던 Chrome 을 쓰던 사람에게 확장 chrome 을 한 번 권하기 (#187) */
@Timeout(30)
class ChromeMoveTest {
    @TempDir Path dir;
    private final Notices notices = TestNotices.make();
    private final TestCatalog list = new TestCatalog();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private FakeExtensionPort phone;
    private Catalog catalog;
    private ChromeMove move;
    private boolean there = true, answered;

    @BeforeEach void make() throws Exception {
        phone = new FakeExtensionPort(dir.resolve("phone").toFile());
        catalog = list.catalog(dir.resolve("lists").toFile(), List.of(list.key()), r -> FakeExtensionPort.archive(FakeExtensionPort.manifest("chrome", "1.0.0")).open(), () -> 1_000_000_000_000L);
        move = new ChromeMove(new ChromeMove.Port() {
            @Override public boolean chromeThere() { return there; }
            @Override public boolean answered() { return answered; }
            @Override public void keepAnswered() { answered = true; }
            @Override public CatalogOffers offer() {
                Catalog.View v = catalog.view();
                return v.official().isEmpty() ? null : new CatalogOffers(v, v.official().get(0), catalog::archive);
            }
        }, new Extensions(phone, notices), notices, io);
    }

    @AfterEach void stop() { io.shutdownNow(); }

    private void look() throws Exception {
        move.look();
        io.submit(() -> { }).get(20, TimeUnit.SECONDS);
    }

    private void listed() throws Exception {
        list.official(FakeExtensionPort.manifest("chrome", "1.0.0"), "https://github.com/example/chrome", "", "a".repeat(40),
                FakeExtensionPort.digest(FakeExtensionPort.archive(FakeExtensionPort.manifest("chrome", "1.0.0"))));
        catalog.refresh();
    }

    private List<PocketopRequest> asked() { return notices.waiting().stream().map(Notices.Waiting::request).toList(); }

    @Test void 목록에_없거나_Chrome_이_없으면_묻지_않는다() throws Exception {
        look();
        assertEquals(List.of(), asked());
        listed();
        there = false;
        look();
        assertEquals(List.of(), asked());
    }

    @Test void 한_번만_권하고_싫다면_그대로_둔다() throws Exception {
        listed();
        look();
        look();
        assertEquals(1, asked().size());
        assertTrue(asked().get(0).quiet(), "급하지 않다: 창으로 띄우지 않는다");
        notices.deny(notices.waiting().get(0).id());
        look();
        assertTrue(answered);
        assertEquals(List.of(), asked());
    }

    @Test void 답이_아니면_다음에_다시_묻는다() throws Exception {
        listed();
        look();
        notices.withdraw("chrome-move");
        look();
        assertFalse(answered);
        assertEquals(1, asked().size());
    }

    @Test void 깔기를_누르면_확장의_허용을_묻는다() throws Exception {
        listed();
        look();
        UnlockSkip skip = new UnlockSkip(true);
        notices.allow(notices.waiting().get(0).id(), TestNotices.locked(skip));
        PocketopRequest r = TestNotices.first(notices).request();
        assertEquals(PocketopRequest.Kind.APPROVE, r.kind(), "앱이 몰래 깔지 않는다: 확장의 동의를 거친다");
        notices.deny(notices.waiting().get(0).id());
    }

    @Test void 마켓에서_깔았으면_권하던_것을_거둔다() throws Exception {
        listed();
        look();
        phone.installed(FakeExtensionPort.manifest("chrome", "1.0.0"), "official");
        look();
        assertEquals(List.of(), asked());
        assertFalse(answered);
    }
}
