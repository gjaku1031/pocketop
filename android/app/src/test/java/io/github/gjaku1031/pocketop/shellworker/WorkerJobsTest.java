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
            if (argv.get(0).equals(WorkerOutputs.SERVICE)) return new WorkerDoor.Done(0, serviceCheck + "\n");
            if (!childOuts.isEmpty() && (argv.get(0).equals(WorkerOutputs.SETTINGS) || argv.get(0).equals(WorkerOutputs.DEVICE_CONFIG)))
                return new WorkerDoor.Done(0, childOuts.remove(0));
            return new WorkerDoor.Done(0, "out of " + argv.get(0));
        }
        @Override public WorkerDoor.Done lines(List<String> argv, long ms, java.util.function.UnaryOperator<String> line, int max) { throw new AssertionError(argv); }
        @Override public String read(String path) {
            if (path.equals("/proc/meminfo")) return "MemTotal: 12000000 kB\nMemAvailable: " + (meminfoReads++ == 0 ? 2000000 : 4000000) + " kB\n";
            if (path.equals("/proc/uptime")) return uptime + " 9999.00\n";
            if (path.equals(WorkerVerb.GPU_BUSY)) return " 37%\n";
            if (path.equals("/proc/stat")) return "cpu  1 2 3 4 5 6 7\ncpu0 1 2 3\n";
            return null;
        }
        @Override public boolean exists(String path) { return path.equals(WorkerJobs.SFDO) && sfdo; }
        @Override public void sleep(long ms) { slept.add(ms); }
    };
    private boolean sfdo = true;
    private String uptime = "1234.56";
    private String serviceCheck = "Service vendor.qti.hardware.display.config.IDisplayConfig/default: found";
    private final List<String> childOuts = new ArrayList<>();

    private final WorkerJobs jobs = new WorkerJobs(phone, "/data/app/x/base.apk", "io.example.app", 10123, 34, () -> quit = true, null, null);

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
        assertTrue(out.startsWith("@up 1234.56\ncpu  1 2 3 4 5 6 7\n@gpu 37%\n"), out);
        assertTrue(out.contains(" 10123 ") && !out.contains("10999"), out);
        assertTrue(out.contains("mName=AP"), out);
        assertTrue(out.endsWith("@end\n"), out);
    }

    @Test void 사용량을_자주_물어도_dumpsys_는_10초에_한_번() {
        for (String up : List.of("100.00", "102.00", "109.90", "110.00")) {
            uptime = up;
            jobs.run(WorkerRequest.of(WorkerVerb.USAGE));
        }
        assertEquals(4, ran.size(), "두 번 가운데 둘씩: " + ran);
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
        assertEquals("@end\n", WorkerJobs.usageBlock(null, null, null, "", "", 1));
    }

    // ================= 꽂는 순간의 셸 일 (door-narrow 2) =================
    @Test void 설정_권한은_띄울_때_받은_패키지에만_고정_권한으로() {
        jobs.run(WorkerRequest.of(WorkerVerb.GRANT_SECURE));
        assertEquals(List.of(List.of("/system/bin/pm", "grant", "io.example.app", "android.permission.WRITE_SECURE_SETTINGS")), ran);
    }

    @Test void 가상_머신의_권한은_둘만_차례로() {
        jobs.run(WorkerRequest.of(WorkerVerb.GRANT_VM));
        assertEquals(List.of(List.of("/system/bin/pm", "grant", "io.example.app", "android.permission.MANAGE_VIRTUAL_MACHINE"),
                List.of("/system/bin/pm", "grant", "io.example.app", "android.permission.USE_CUSTOM_VIRTUAL_MACHINE")), ran);
        assertEquals(null, WorkerRequest.parse("grant-vm io.other.app"), "패키지 이름은 문으로 받지 않는다");
    }

    @Test void 앱의_메모리_한도는_읽기만_한다() {
        jobs.run(WorkerRequest.of(WorkerVerb.MEMORY_LIMITER));
        assertEquals(List.of(List.of("/system/bin/am", "memory-limiter", "status")), ran);
    }

    @Test void 능력표는_셸_길과_같은_꼴() {
        assertEquals("pocketop-capability sfdo=yes\npocketop-capability hal=yes\n", jobs.run(WorkerRequest.of(WorkerVerb.CAPABILITY)).out());
        assertEquals(List.of(List.of("/system/bin/service", "check", WorkerOutputs.HAL)), ran);
        sfdo = false;
        serviceCheck = "Service vendor.qti.hardware.display.config.IDisplayConfig/default: not found";
        assertEquals("pocketop-capability sfdo=no\npocketop-capability hal=no\n", jobs.run(WorkerRequest.of(WorkerVerb.CAPABILITY)).out());
        serviceCheck = "service: permission denied";
        assertEquals("pocketop-capability sfdo=no\n", jobs.run(WorkerRequest.of(WorkerVerb.CAPABILITY)).out(), "모르면 hal 줄을 내지 않는다: 앱은 다음에 다시 묻는다");
    }

    @Test void 자식_프로세스_한도는_판에_따라_고정_명령을_차례로() {
        childOuts.add("");
        childOuts.add("false");
        WorkerDoor.Done d = jobs.run(WorkerRequest.of(WorkerVerb.CHILD_LIMIT));
        assertEquals(List.of(
                List.of("/system/bin/settings", "put", "global", "settings_enable_monitor_phantom_procs", "false"),
                List.of("/system/bin/settings", "get", "global", "settings_enable_monitor_phantom_procs")), ran);
        assertTrue(d.out().endsWith("false\n"), d.out());
        assertEquals(4, WorkerOutputs.childLimitOff(WorkerOutputs.ANDROID_12).size(), "12 는 device_config 로");
        assertEquals(List.of("/system/bin/device_config", "get", "activity_manager", "max_phantom_processes"),
                WorkerOutputs.childLimitOff(WorkerOutputs.ANDROID_12).get(3));
    }

    @Test void DeX_는_설정_하나만_읽는다() {
        jobs.run(WorkerRequest.of(WorkerVerb.DEX));
        assertEquals(List.of(List.of("/system/bin/settings", "get", "system", "dex_on_external_display")), ran);
    }

    @Test void 상주의_답을_셸_길의_결과_꼴로() {
        assertEquals(null, ShellWorker.asShell(WorkerDoor.Reply.unreached("포트 파일 없음")), "닿지 않으면 셸 길로");
        assertEquals(new io.github.gjaku1031.pocketop.pacesetter.PhoneCommand.Result("x\n", null), ShellWorker.asShell(new WorkerDoor.Reply(true, 0, "x\n", null)));
        assertTrue(!ShellWorker.asShell(new WorkerDoor.Reply(true, 0, "", WorkerDoor.LIMIT)).ran(), "닿았는데 하지 못함: 셸로 다시 하지 않는다");
    }

    @Test void 새_일의_이름과_횟수() {
        assertEquals("grant-secure", WorkerVerb.GRANT_SECURE.wire());
        assertEquals("child-limit", WorkerVerb.CHILD_LIMIT.wire());
        assertEquals(WorkerVerb.GRANT_SECURE, WorkerRequest.parse("grant-secure").verb());
        assertEquals(null, WorkerRequest.parse("grant-secure io.other.app"), "패키지 이름은 문으로 받지 않는다");
        assertEquals(null, WorkerRequest.parse("grant_secure"));
        WorkerLimits l = new WorkerLimits();
        for (int i = 0; i < 5; i++) assertTrue(l.allow(WorkerVerb.CHILD_LIMIT, 0));
        assertTrue(!l.allow(WorkerVerb.CHILD_LIMIT, 1));
    }

    @Test void 디버깅_설정은_셋을_읽기만_한다() {
        childOuts.addAll(List.of("0\n", "1\n", "null\n"));
        WorkerDoor.Done d = jobs.run(WorkerRequest.of(WorkerVerb.DEBUG_FLAGS));
        assertEquals(List.of(List.of("/system/bin/settings", "get", "global", "adb_enabled"), List.of("/system/bin/settings", "get", "global", "adb_wifi_enabled"),
                List.of("/system/bin/settings", "get", "global", "development_settings_enabled")), ran);
        assertEquals("pocketop-debug adb_enabled=0\npocketop-debug adb_wifi_enabled=1\npocketop-debug development_settings_enabled=null\n", d.out());
    }
}
