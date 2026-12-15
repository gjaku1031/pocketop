package io.github.gjaku1031.pocketop.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.notice.Outcome;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** 저장소가 공개된 뒤 필요 없어진 토큰을 지울지 묻는 규칙 (pocketop #45) */
class TokenOfferTest {
    private final UpdaterTest.FakeSource source = new UpdaterTest.FakeSource();
    private final UpdaterTest.FakeRunner runner = new UpdaterTest.FakeRunner();
    private final List<PocketopRequest> asked = new ArrayList<>();
    private Consumer<Outcome> answer;
    private Updater updater;

    @BeforeEach void setUp() throws UpdateFailure {
        UpdaterTest.FakeInstaller installer = new UpdaterTest.FakeInstaller();
        installer.installed = new Installed(41, false);
        source.latest = UpdaterTest.release(41);
        updater = new Updater(source, installer, runner);
        new TokenOffer(updater, (r, a) -> { asked.add(r); answer = a; });
    }

    private void check() { updater.check(); runner.settle(); }

    @Test void 비공개면_묻지_않고_공개되면_한_번_묻는다() {
        check();
        assertEquals(0, asked.size());
        source.open = true;
        check();
        check();
        assertEquals(1, asked.size());
        assertEquals("업데이트 토큰이 더는 필요하지 않음", asked.get(0).title());
        assertTrue(asked.get(0).quiet());
    }

    @Test void 토큰이_없으면_묻지_않는다() {
        source.token = false;
        source.open = true;
        check();
        assertEquals(0, asked.size());
    }

    @Test void 지우기를_눌러야_지운다() {
        source.open = true;
        check();
        answer.accept(Outcome.DENIED);
        assertTrue(source.token);
        answer.accept(Outcome.ALLOWED);
        assertFalse(source.token);
    }
}
