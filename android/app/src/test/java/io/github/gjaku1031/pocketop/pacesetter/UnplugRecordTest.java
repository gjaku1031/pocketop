package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.shellworker.WorkerDoor;
import io.github.gjaku1031.pocketop.shellworker.WorkerRequest;
import io.github.gjaku1031.pocketop.shellworker.WorkerVerb;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 뽑을 때 SF 에 강제 기준 화면이 남았는지의 기록 */
class UnplugRecordTest {
    private String stored = "";
    private final UnplugRecord.Store store = new UnplugRecord.Store() {
        @Override public String get() { return stored; }
        @Override public void put(String text) { stored = text; }
    };

    private final List<String> order = new ArrayList<>();
    private String forced = SfDumpTest.MONITOR;

    private final PacesetterFlow flow = new PacesetterFlow(null, new PacesetterFlow.Resident() {
        @Override public boolean alive() { return true; }
        @Override public WorkerDoor.Reply call(WorkerRequest r) {
            order.add(r.verb().wire() + (stored.isEmpty() ? "" : " (저장한 뒤)"));
            if (r.verb() == WorkerVerb.RESET) { forced = "nullopt"; return new WorkerDoor.Reply(true, 0, "resetForcedPacesetter: Operation successful!\n", null); }
            return new WorkerDoor.Reply(true, 0, SfDumpTest.scheduler(SfDumpTest.PHONE, forced), null);
        }
    });

    private UnplugRecord unplugged(PacesetterStatus was) { return new UnplugRecord(store, System.currentTimeMillis(), was, false); }

    @Test void 풀기_전과_푼_뒤와_몇_초_뒤를_적고_푸는_순서는_그대로다() {
        UnplugRecord r = unplugged(PacesetterStatus.APPLIED);
        assertEquals(PacesetterStatus.OFF, flow.release(r).status());
        assertEquals(List.of("scheduler", "reset", "scheduler"), order, "읽기도 저장도 풀기 앞에 더하지 않는다");
        r.save();
        flow.peek(r.later());
        r.save();
        List<String> l = UnplugRecord.lines(stored);
        assertEquals(4, l.size(), stored);
        assertTrue(l.get(0).endsWith("뽑힘 (기준 화면 APPLIED)"), stored);
        assertTrue(l.get(1).matches("  풀기 전 \\(뽑힌 뒤 \\d+ms, 읽기 \\d+ms\\): 강제 남음 " + SfDumpTest.MONITOR + ", 기준 " + SfDumpTest.PHONE + " → SF 가 지우지 않았다"), stored);
        assertEquals("  푼 뒤: 강제 없음, 기준 " + SfDumpTest.PHONE, l.get(2));
        assertTrue(l.get(3).matches("  뽑힌 뒤 \\d+ms: 강제 없음, .*"), stored);
    }

    @Test void SF_가_스스로_지웠으면_풀지_않고_그렇게_적는다() {
        forced = "nullopt";
        UnplugRecord r = unplugged(PacesetterStatus.APPLIED);
        flow.release(r);
        r.save();
        assertEquals(List.of("scheduler"), order);
        assertTrue(stored.endsWith("SF 가 스스로 지웠다"), stored);
    }

    @Test void 걸려_있지_않았으면_결론을_적지_않는다() {
        forced = "nullopt";
        UnplugRecord r = unplugged(PacesetterStatus.FAILED);
        flow.release(r);
        r.save();
        assertFalse(stored.contains("→"), stored);
    }

    @Test void 몇_초_뒤의_읽기는_상주가_없으면_셸에_붙지_않고_건너뛴다() {
        // 셸 길(첫 인자)이 null 이라 붙으려 하면 던진다
        PacesetterFlow none = new PacesetterFlow(null, new PacesetterFlow.Resident() {
            @Override public boolean alive() { return false; }
            @Override public WorkerDoor.Reply call(WorkerRequest r) { return new WorkerDoor.Reply(false, 0, "", "없음"); }
        });
        UnplugRecord r = unplugged(PacesetterStatus.APPLIED);
        assertFalse(none.peek(r.later()));
    }

    @Test void 최근_세_번만_남긴다() {
        for (int n = 0; n < 5; n++) {
            UnplugRecord r = unplugged(PacesetterStatus.APPLIED);
            r.unseen("까닭 " + n);
            r.save();
            r.save();
        }
        assertEquals(List.of("  강제 지정을 보지 못함: 까닭 2", "  강제 지정을 보지 못함: 까닭 3", "  강제 지정을 보지 못함: 까닭 4"),
                UnplugRecord.lines(stored).stream().filter(l -> l.startsWith("  ")).toList());
        assertEquals(6, UnplugRecord.lines(stored).size());
    }
}
