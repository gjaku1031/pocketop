package io.github.gjaku1031.pocketop.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.TestNotices;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/** 쓰던 사람에게 크래시 자동 보고를 한 번 알리기 (#23) */
class CrashAskTest {
    @TempDir Path tmp;
    private final Notices notices = TestNotices.make();
    private boolean answered, guided;

    /** 앱을 켰거나 사람이 골랐다 */
    private List<String> look() throws IOException {
        new CrashAsk(tmp.resolve("crash/asked").toFile(), notices, new CrashAsk.Port() {
            @Override public boolean answered() { return answered; }
            @Override public boolean guided() { return guided; }
        }).look();
        assertTrue(notices.waiting().isEmpty(), "시스템 알림과 모달이 뜨지 않는다");
        return notices.past().stream().map(Notices.Past::title).toList();
    }

    @Test void 쓰던_사람의_알림_목록에_한_건만_넣고_지우면_다시_넣지_않는다() throws IOException {
        assertEquals(List.of("앱이 죽으면 자동으로 알릴까요?"), look());
        assertEquals(Notices.Opens.CRASH_REPORTS, notices.past().get(0).opens());
        assertEquals(1, look().size());
        notices.clearPast();
        assertEquals(List.of(), look());
    }

    @Test void 고르면_알림을_거두고_옛_백업으로_답이_사라져도_다시_넣지_않는다() throws IOException {
        look();
        answered = true;
        assertEquals(List.of(), look());
        answered = false;
        assertEquals(List.of(), look());
    }

    @Test void 가이드에서_답한_새_사용자에게는_넣지_않는다() throws IOException {
        guided = true;
        assertEquals(List.of(), look());
        answered = true;
        assertEquals(List.of(), look());
        guided = false;
        answered = false;   // 가이드의 우분투 단계에서 옛 백업을 복원했다
        assertEquals(List.of(), look());
    }
}
