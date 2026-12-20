package io.github.gjaku1031.pocketop.shellworker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.memory.MemoryTrim;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/** 일꾼 상주가 하는 일: 정해 둔 인자 배열로만 띄우고, 셸 길과 같은 꼴로 낸다 */
class WorkerJobsTest {
    private final List<List<String>> ran = new ArrayList<>();
    private final List<Long> slept = new ArrayList<>();
    private int meminfoReads;
    private boolean quit;

    private final WorkerJobs.Phone phone = new WorkerJobs.Phone() {
        @Override public WorkerDoor.Done exec(List<String> argv) {
            ran.add(argv);
            if (argv.get(0).equals(WorkerJobs.AM)) return new WorkerDoor.Done(0, "");
            if (argv.contains("--gpuwork")) return new WorkerDoor.Done(0, "gpu header\n  0 10123 5 123 456\n  0 10999 5 1 1\n");
            if (argv.contains("thermalservice")) return new WorkerDoor.Done(0, "x\nCurrent temperatures from HAL:\n\tTemperature{mValue=41.0, mType=0, mName=AP, mStatus=0}\n");
            return new WorkerDoor.Done(0, "out of " + argv.get(0));
        }
        @Override public String read(String path) {
            if (path.equals("/proc/meminfo")) return "MemTotal: 12000000 kB\nMemAvailable: " + (meminfoReads++ == 0 ? 2000000 : 4000000) + " kB\n";
            if (path.equals("/proc/uptime")) return "1234.56 9999.00\n";
            if (path.equals("/proc/stat")) return "cpu  1 2 3 4 5 6 7\ncpu0 1 2 3\n";
            return null;
        }
        @Override public void sleep(long ms) { slept.add(ms); }
    };

    private final WorkerJobs jobs = new WorkerJobs(phone, "/data/app/x/base.apk", 10123, () -> quit = true);

    @Test void 기준_화면의_일은_정해_둔_인자로만() {
        jobs.run(WorkerRequest.of(WorkerVerb.DISPLAYS));
        jobs.run(WorkerRequest.of(WorkerVerb.SCHEDULER));
        jobs.run(WorkerRequest.force(4619827259835644672L));
        jobs.run(WorkerRequest.of(WorkerVerb.RESET));
        assertEquals(List.of(
                List.of("/system/bin/dumpsys", "-t", "5", "SurfaceFlinger", "--displays"),
                List.of("/system/bin/dumpsys", "-t", "5", "SurfaceFlinger", "--scheduler"),
                List.of("/system/bin/sfdo", "force-pacesetter", "4619827259835644672"),
                List.of("/system/bin/sfdo", "reset-forced-pacesetter")), ran);
    }

    @Test void 메모리_정리는_셸_길과_같은_출력() {
        WorkerDoor.Done d = jobs.run(WorkerRequest.of(WorkerVerb.TRIM));
        assertEquals(List.of(List.of("/system/bin/am", "kill-all")), ran);
        assertEquals(List.of(WorkerJobs.SETTLE_MS), slept);
        MemoryTrim.Result m = MemoryTrim.parse(d.out());
        assertEquals(2000000, m.beforeKb());
        assertEquals(4000000, m.afterKb());
    }

    @Test void 사용량은_앱_uid_의_줄만() {
        String out = jobs.run(WorkerRequest.of(WorkerVerb.USAGE)).out();
        assertTrue(out.startsWith("@up 1234.56\ncpu  1 2 3 4 5 6 7\n"), out);
        assertTrue(out.contains(" 10123 ") && !out.contains("10999"), out);
        assertTrue(out.contains("mName=AP"), out);
        assertTrue(out.endsWith("@end\n"), out);
    }

    @Test void 누구냐고_물으면_APK_경로() {
        assertEquals("/data/app/x/base.apk", jobs.run(WorkerRequest.of(WorkerVerb.WHO)).out());
        assertEquals(List.of(), ran);
    }

    @Test void 끝내라고_하면_끝낼_표시만() {
        jobs.run(WorkerRequest.of(WorkerVerb.QUIT));
        assertTrue(quit);
    }

    @Test void 사용량_묶음이_비어도_끝_표시는_있다() {
        assertEquals("@end\n", WorkerJobs.usageBlock(null, null, "", "", 1));
    }
}
