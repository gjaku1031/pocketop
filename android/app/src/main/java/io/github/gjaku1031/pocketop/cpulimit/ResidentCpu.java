package io.github.gjaku1031.pocketop.cpulimit;

import android.os.SystemClock;
import android.util.Log;

import io.github.gjaku1031.pocketop.door.ShellFile;
import io.github.gjaku1031.pocketop.door.ShellFiles;
import io.github.gjaku1031.pocketop.door.ShellPhone;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.File;
import java.io.IOException;
import java.util.Map;
import java.util.TreeMap;

/** 일꾼 상주 안에서 {@link CpuDesk} 가 폰에 닿는 길: 셸 프로그램, {@code /sys} 의 클럭, 처음 값의 기록 */
@NotShown("셸 프로세스의 로그")
public final class ResidentCpu implements CpuDesk.Port {
    private static final String TAG = "PocketopCpu", CPUFREQ = "/sys/devices/system/cpu/cpufreq", POLICY = "policy";
    private static final File RECORD = new File(ShellFiles.AT + "cpu-limit");

    private final String pkg;
    private final int uid;

    private ResidentCpu(String pkg, int uid) {
        this.pkg = pkg;
        this.uid = uid;
    }

    /**
     * 상주가 뜰 때 한 번 만든다. 앞 상주가 켜 둔 채 남긴 절전 모드가 있으면 되돌린다.
     *
     * @param pkg 앱의 패키지 이름
     * @param uid 앱의 uid
     * @return CPU 를 낮추고 되돌리는 자리
     */
    public static CpuDesk open(String pkg, int uid) {
        CpuDesk d = new CpuDesk(new ResidentCpu(pkg, uid));
        d.recover();
        return d;
    }

    @Override public String run(String... argv) throws IOException { return ShellPhone.run(argv); }

    @Override public boolean appRuns() { return ShellPhone.appRuns(pkg, uid); }

    @Override public String recorded() {
        String s = ShellFile.read(RECORD);
        return s == null ? "" : s;
    }

    @Override public void keepRecord(String text) throws IOException { ShellFile.writeForGood(RECORD, text, ShellFile.SHELL_ONLY); }

    @Override public Map<Integer, Integer> clocks() {
        Map<Integer, Integer> all = new TreeMap<>();
        String[] names = new File(CPUFREQ).list((d, n) -> n.matches(POLICY + "\\d+"));
        if (names != null) for (String n : names) {
            try {
                all.put(Integer.parseInt(n.substring(POLICY.length())), Integer.parseInt(ShellPhone.text(CPUFREQ + "/" + n + "/scaling_max_freq")));
            } catch (IOException | NumberFormatException e) {
                // 읽지 못하는 묶음은 뺀다
            }
        }
        return all;
    }

    @Override public void inBack(Runnable r) {
        Thread t = new Thread(r, "pocketop-cpu-limit");
        t.setDaemon(true);
        t.start();
    }

    @Override public long now() { return SystemClock.elapsedRealtime(); }

    @Override public void sleep(long ms) throws InterruptedException { Thread.sleep(ms); }

    @Override public void log(String line, Throwable e) { Log.i(TAG, line, e); }
}
