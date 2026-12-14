package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.catalog.Catalog;
import io.github.gjaku1031.pocketop.catalog.TestCatalog;
import io.github.gjaku1031.pocketop.notice.DeckRequest;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.TestNotices;
import io.github.gjaku1031.pocketop.notice.UnlockSkip;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** 앱의 머신 붙기를 확장으로 옮기기: 깔리기 전에는 거두지 않고, 권하는 것은 한 번 (#144) */
@Timeout(30)
class SshMoveTest {
    @TempDir Path dir;
    private final Notices notices = TestNotices.make();
    private final TestCatalog list = new TestCatalog();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private FakeExtensionPort phone;
    private Catalog catalog;
    private SshMove move;
    private boolean ours = true, answered, stuck;
    private int withdrawn;

    @BeforeEach void make() throws Exception {
        phone = new FakeExtensionPort(dir.resolve("phone").toFile());
        catalog = list.catalog(dir.resolve("lists").toFile(), List.of(list.key()), r -> FakeExtensionPort.archive(FakeExtensionPort.manifest("ssh", "1.0.0")).open(), () -> 1_000_000_000_000L);
        move = new SshMove(new SshMove.Port() {
            @Override public boolean ours() { return ours; }
            @Override public boolean answered() { return answered; }
            @Override public void keepAnswered() { answered = true; }
            @Override public CatalogOffers offer() {
                Catalog.View v = catalog.view();
                return v.official().isEmpty() ? null : new CatalogOffers(v, v.official().get(0), catalog::archive);
            }
            @Override public void withdraw() throws IOException {
                withdrawn++;
                if (stuck) throw new IOException("시험");
                ours = false;
            }
        }, new Extensions(phone, notices), notices, io);
    }

    @AfterEach void stop() { io.shutdownNow(); }

    private void look() throws Exception {
        move.look();
        io.submit(() -> { }).get(20, TimeUnit.SECONDS);
    }

    private void listed() throws Exception {
        list.official(FakeExtensionPort.manifest("ssh", "1.0.0"), "https://github.com/example/ssh", "", "a".repeat(40),
                FakeExtensionPort.digest(FakeExtensionPort.archive(FakeExtensionPort.manifest("ssh", "1.0.0"))));
        catalog.refresh();
    }

    private List<DeckRequest> asked() { return notices.waiting().stream().map(Notices.Waiting::request).toList(); }

    @Test void 목록에_없거나_새_우분투면_묻지_않는다() throws Exception {
        look();
        assertEquals(List.of(), asked());
        listed();
        ours = false;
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
        assertEquals(0, withdrawn);
    }

    @Test void 답이_아니면_다음에_다시_묻는다() throws Exception {
        listed();
        look();
        notices.withdraw("ssh-move");
        look();
        assertFalse(answered);
        assertEquals(1, asked().size());
    }

    @Test void 옮기기를_누르면_허용을_묻는다() throws Exception {
        listed();
        look();
        UnlockSkip skip = new UnlockSkip(true);
        notices.allow(notices.waiting().get(0).id(), TestNotices.locked(skip));
        DeckRequest r = TestNotices.first(notices).request();
        assertEquals(DeckRequest.Kind.APPROVE, r.kind());
        assertEquals(0, withdrawn, "깔리기 전에는 거두지 않는다");
        notices.deny(notices.waiting().get(0).id());
    }

    @Test void 깔린_뒤에만_거두고_못_거두면_다음에_한다() throws Exception {
        listed();
        look();
        phone.record(FakeExtensionPort.manifest("ssh", "1.0.0"), "official", "installing");
        look();
        assertEquals(0, withdrawn);
        phone.record(FakeExtensionPort.manifest("ssh", "1.0.0"), "official", "phone");
        look();
        assertEquals(0, withdrawn, "폰에만 있는 것은 우분투에서 돌지 않는다");
        phone.installed(FakeExtensionPort.manifest("ssh", "1.0.0"), "official");
        stuck = true;
        look();
        assertEquals(List.of(), asked(), "마켓에서 깔았으면 권하던 것을 거둔다");
        assertTrue(ours);
        stuck = false;
        look();
        look();
        assertEquals(2, withdrawn);
    }
}
