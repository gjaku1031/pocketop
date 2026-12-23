package io.github.gjaku1031.pocketop.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.shellworker.WorkerDoor;
import io.github.gjaku1031.pocketop.shellworker.WorkerVerb;
import io.github.gjaku1031.pocketop.text.Texts;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 보고의 화면 기록 묶음: 상주가 없거나 늦어도 보고는 만들어진다 */
class DisplayRecordTest {
    private static String none(int why) { return Texts.get(R.string.report_display_none, Texts.get(why)); }

    private static List<String> report(Report.Section s) { return Report.of("p", List.of(s), new Redactor(List.of())).lines(); }

    @Test void 상주가_없으면_까닭_한_줄() {
        Report.Section s = DisplayRecord.collect(List.of("12-22 10:30:00 뽑힘", "  풀기 전: 강제 남음"), r -> new WorkerDoor.Reply(false, 0, "", "포트 파일 없음"), 1_000);
        assertEquals(List.of("p", "", "== " + Texts.get(R.string.report_display) + " ==", none(R.string.report_display_no_worker), "-- " + Texts.get(R.string.report_display_unplugs) + " --",
                "12-22 10:30:00 뽑힘", "  풀기 전: 강제 남음"), report(s), "뽑을 때의 기록은 상주가 없어도 남는다");
    }

    @Test void 답이_늦으면_시한에_끊는다() {
        long t0 = System.nanoTime();
        Report.Section s = DisplayRecord.collect(List.of(), r -> {
            try { Thread.sleep(5_000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return new WorkerDoor.Reply(true, 0, "", null);
        }, 100);
        assertTrue(System.nanoTime() - t0 < 3_000_000_000L);
        assertEquals(none(R.string.report_display_late), s.note());
    }

    @Test void 바쁘거나_횟수를_넘었거나_던져도_까닭을_적는다() {
        assertEquals(none(R.string.report_display_late), DisplayRecord.collect(List.of(), r -> new WorkerDoor.Reply(true, 0, "", WorkerDoor.BUSY), 1_000).note());
        assertEquals(none(R.string.report_display_old_worker), DisplayRecord.collect(List.of(), r -> new WorkerDoor.Reply(true, 0, "", "bad"), 1_000).note());
        assertEquals(none(R.string.report_display_limit), DisplayRecord.collect(List.of(), r -> new WorkerDoor.Reply(true, 0, "", WorkerDoor.LIMIT), 1_000).note());
        assertEquals(none(R.string.report_display_late), DisplayRecord.collect(List.of(), r -> { throw new IllegalStateException(); }, 1_000).note());
    }

    @Test void 모은_것을_제목마다_적고_읽지_못한_것은_그렇게_적는다() {
        Report.Section s = DisplayRecord.collect(List.of(), r -> r.verb() == WorkerVerb.DISPLAY_LOG
                ? new WorkerDoor.Reply(true, 0, "@system\n12-22 10:20:30.123  1  1 I SDM: num_configs = 11\n@race\n12-22 10:20:31.000 이김\n", null)
                : new WorkerDoor.Reply(true, 0, "Display 4616378849748030981\n    connectionType=External\n    displayModes=\n"
                        + "        {id=0, hwcId=0, resolution=2560x1440, vsyncRate=59.95 Hz, dpi=1.00x1.00, group=1}\n", null), 1_000);
        List<String> l = report(s);
        assertEquals(null, s.note());
        assertTrue(l.contains("12-22 10:20:30.123  1  1 I SDM: num_configs = 11") && l.contains("12-22 10:20:31.000 이김"), l.toString());
        assertTrue(l.contains("id=0 hwcId=0 2560x1440 59.95Hz group=1"), l.toString());
        assertEquals(Texts.get(R.string.report_display_unread), l.get(l.indexOf("-- " + Texts.get(R.string.report_display_race_before) + " --") + 1));
    }
}
