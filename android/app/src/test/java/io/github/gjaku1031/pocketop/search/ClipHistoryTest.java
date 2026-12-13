package io.github.gjaku1031.pocketop.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 클립보드 기록 (#160): 켠 동안의 새 복사만, 정한 개수와 시간까지, 비밀은 빼고 */
class ClipHistoryTest {
    private long now;
    private Runnable alarm;
    private long alarmAt;
    private final ClipHistory h = new ClipHistory(() -> now, new ClipHistory.Alarm() {
        @Override public void in(long ms, Runnable r) { alarm = r; alarmAt = now + ms; }
        @Override public void cancel() { alarm = null; }
    });

    private List<String> texts() { return h.list().stream().map(ClipHistory.Clip::text).toList(); }

    @Test void 꺼져_있으면_담지_않고_끄면_바로_비운다() {
        h.copied("a", false);
        assertEquals(List.of(), texts());
        h.turn(true);
        h.copied("b", false);
        assertEquals(List.of("b"), texts());
        h.turn(false);
        h.turn(true);
        assertEquals(List.of(), texts());
        assertNull(alarm);
    }

    @Test void 새것이_앞이고_같은_글은_한_번이며_서른_개까지다() {
        h.turn(true);
        for (int i = 0; i < 35; i++) h.copied("글" + i, false);
        h.copied("글20", false);
        assertEquals(30, h.size());
        assertEquals("글20", texts().get(0));
        assertEquals(1, texts().stream().filter("글20"::equals).count());
        assertFalse(texts().contains("글4"));
    }

    @Test void 한_시간이_지나면_보지_않아도_지운다() {
        h.turn(true);
        h.copied("먼저", false);
        now = 1000;
        h.copied("나중", false);
        now = alarmAt;
        assertEquals(ClipHistory.KEEP_MS, now);
        alarm.run();
        assertEquals("ClipHistory[1개]", h.toString());
        now = alarmAt;
        alarm.run();
        assertEquals("ClipHistory[0개]", h.toString());
        assertNull(alarm);
    }

    @Test void 비밀은_담지_않고_표시를_잃고_돌아온_같은_글도_담지_않는다() {
        h.turn(true);
        h.copied("암호", false);
        h.copied("암호", true);
        assertEquals(List.of(), texts());
        h.copied("암호", false);
        assertEquals(List.of(), texts());
    }

    @Test void 빈_글과_너무_긴_글은_담지_않고_로그에는_길이만_나간다() {
        h.turn(true);
        h.copied(" \n", false);
        h.copied("a".repeat(ClipHistory.MAX_CHARS + 1), false);
        assertEquals(List.of(), texts());
        h.copied("내 글", false);
        assertFalse((h + " " + h.list()).contains("내 글"));
        h.clear();
        assertEquals(0, h.size());
    }
}
