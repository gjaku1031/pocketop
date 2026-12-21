package io.github.gjaku1031.pocketop.report;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.pacesetter.SfDump;
import io.github.gjaku1031.pocketop.shellworker.DisplayLog;
import io.github.gjaku1031.pocketop.shellworker.WorkerDoor;
import io.github.gjaku1031.pocketop.shellworker.WorkerRequest;
import io.github.gjaku1031.pocketop.shellworker.WorkerVerb;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

/**
 * 보고의 화면 기록 묶음: 모니터가 안 붙거나 60Hz 로 붙거나 깜빡일 때의 까닭은 앱 로그에 없고 시스템 로그에 있다. 일꾼 상주가 모은 것({@link DisplayLog})과
 * 모니터의 모드 표를 잇는다. 상주가 없거나 {@link #WAIT_MS} 안에 답하지 않으면 그 까닭 한 줄만 적는다: 보고는 늘 만들어진다.
 * 여기서 만든 묶음은 다른 묶음과 같이 {@link Report#of} 의 가리기를 지난다. 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
final class DisplayRecord {
    /** 상주의 답을 기다리는 시한. 상주가 다른 일(메모리 정리)을 하고 있으면 앱 안의 줄에서 더 기다릴 수 있어 여기서 끊는다 */
    static final long WAIT_MS = 10_000;

    /** 상주의 두 답. log 가 안 됐으면 displays 는 묻지 않는다(null) */
    private record Answers(WorkerDoor.Reply log, WorkerDoor.Reply displays) { }

    private DisplayRecord() { }

    /**
     * 모은다. 막히며 돈다 (뒷 스레드에서).
     *
     * @param unplugs 모니터를 뽑을 때의 기록. 앱의 것이라 상주가 없어도 적는다
     * @param worker 일꾼 상주에게 부탁 하나 (운영은 {@code ShellWorker#call})
     * @param waitMs 답을 기다리는 시한
     * @return 묶음 하나
     */
    static Report.Section collect(List<String> unplugs, Function<WorkerRequest, WorkerDoor.Reply> worker, long waitMs) {
        FutureTask<Answers> job = new FutureTask<>(() -> {
            WorkerDoor.Reply log = worker.apply(WorkerRequest.of(WorkerVerb.DISPLAY_LOG));
            return new Answers(log, log.ok() ? worker.apply(WorkerRequest.of(WorkerVerb.DISPLAYS)) : null);
        });
        Thread t = new Thread(job, "pocketop-disprec");
        t.setDaemon(true);
        t.start();
        Answers a = null;
        try {
            a = job.get(waitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            // 답이 없는 것과 같다: 아래에서 까닭을 적는다
        }
        List<String> lines = new ArrayList<>();
        String note = missing(a == null ? null : a.log);
        if (note == null) write(lines, a);
        part(lines, R.string.report_display_unplugs, unplugs);
        return new Report.Section(Texts.get(R.string.report_display), lines, true, note);
    }

    /** 상주의 기록이 없는 까닭 한 줄. 있으면 null */
    private static String missing(WorkerDoor.Reply r) {
        if (r != null && r.ok()) return null;
        int why = r == null || r.busy() ? R.string.report_display_late : !r.reached() ? R.string.report_display_no_worker
                : r.limited() ? R.string.report_display_limit : r.unknown() ? R.string.report_display_old_worker : R.string.report_display_late;
        return Texts.get(R.string.report_display_none, Texts.get(why));
    }

    private static void write(List<String> out, Answers a) {
        Map<DisplayLog.Part, List<String>> parts = DisplayLog.parse(a.log.out());
        part(out, R.string.report_display_system, parts.get(DisplayLog.Part.SYSTEM));
        part(out, R.string.report_display_race_before, parts.get(DisplayLog.Part.RACE_BEFORE));
        part(out, R.string.report_display_race, parts.get(DisplayLog.Part.RACE));
        part(out, R.string.report_display_worker_before, parts.get(DisplayLog.Part.WORKER_BEFORE));
        part(out, R.string.report_display_worker, parts.get(DisplayLog.Part.WORKER));
        String dump = a.displays.ok() && a.displays.exit() == 0 ? a.displays.out() : null;
        part(out, R.string.report_display_modes, dump == null ? null : modes(dump));
        part(out, R.string.report_display_power, dump == null ? null : SfDump.powers(dump));
        part(out, R.string.report_display_timing, parts.get(DisplayLog.Part.TIMING));
    }

    private static List<String> modes(String dump) {
        List<String> m = SfDump.externalModes(dump);
        return m == null ? List.of(Texts.get(R.string.report_display_unplugged)) : m;
    }

    /** @param lines 읽지 못했으면 null: 비어 있는 것과 가른다 */
    private static void part(List<String> out, int title, List<String> lines) {
        out.add("-- " + Texts.get(title) + " --");
        if (lines == null) out.add(Texts.get(R.string.report_display_unread));
        else if (lines.isEmpty()) out.add(Texts.get(R.string.report_nothing));
        else out.addAll(lines);
    }
}
