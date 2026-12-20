package io.github.gjaku1031.pocketop.usage;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 폰 사용량 패널이 읽는 글을 숫자로: /proc·sysfs·dumpsys. 안드로이드 API 를 쓰지 않는다 (JVM 시험).
 * 못 읽은 값은 NaN(소수)·-1(정수)·null 로 돌려주고, 부르는 쪽이 '—' 로 보인다.
 */
public final class UsageMath {
    private UsageMath() { }

    // ================= CPU =================
    /**
     * /proc/stat 의 첫 줄 {@code cpu  user nice system idle iowait irq softirq steal …} → {바쁜 틱, 모든 틱}.
     * 쉼은 idle + iowait (top·dumpsys cpuinfo 와 같다).
     *
     * @param line /proc/stat 의 첫 줄 (null 이면 null)
     * @return {바쁜 틱, 모든 틱} (부팅부터 쌓인 값). 못 읽으면 null
     */
    public static long[] cpuTicks(String line) {
        if (line == null) return null;
        String[] f = line.trim().split("\\s+");
        if (f.length < 5 || !f[0].equals("cpu")) return null;
        long total = 0, idle = 0;
        try {
            // guest·guest_nice(9·10번째)는 user·nice 에 이미 들어 있다
            for (int i = 1; i < Math.min(f.length, 9); i++) total += Long.parseLong(f[i]);
            idle = Long.parseLong(f[4]) + (f.length > 5 ? Long.parseLong(f[5]) : 0);
        } catch (NumberFormatException e) {
            return null;
        }
        return new long[]{total - idle, total};
    }

    /**
     * 두 표본 사이의 CPU 사용률.
     *
     * @param before 앞 표본 ({@link #cpuTicks}, null 이면 NaN)
     * @param after  뒤 표본
     * @return % (0~100). 틱이 늘지 않았거나 거꾸로면 NaN
     */
    public static float busyPct(long[] before, long[] after) {
        if (before == null || after == null) return Float.NaN;
        long busy = after[0] - before[0], total = after[1] - before[1];
        if (total <= 0 || busy < 0) return Float.NaN;
        return clampPct(busy * 100f / total);
    }

    /**
     * /proc/&lt;pid&gt;/stat → utime + stime (틱). 이름(comm)에 공백·괄호가 들 수 있어 마지막 ')' 뒤에서 센다:
     * 그 뒤 첫 칸이 state(3번째), utime·stime 은 14·15번째.
     *
     * @param stat /proc/&lt;pid&gt;/stat 의 글
     * @return 그 프로세스가 쓴 CPU 틱 (클럭 틱, {@code _SC_CLK_TCK}). 못 읽으면 -1
     */
    public static long procTicks(String stat) {
        if (stat == null) return -1;
        int close = stat.lastIndexOf(')');
        if (close < 0) return -1;
        String[] f = stat.substring(close + 1).trim().split("\\s+");
        // f[0] = state(3) → utime(14) = f[11], stime(15) = f[12]
        if (f.length < 13) return -1;
        try {
            return Long.parseLong(f[11]) + Long.parseLong(f[12]);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * /proc/&lt;pid&gt;/statm 의 둘째 값을 읽는다.
     *
     * @param statm statm 의 글
     * @return 상주 메모리 쪽(page) 수 (resident). 못 읽으면 -1
     */
    public static long statmRssPages(String statm) {
        if (statm == null) return -1;
        String[] f = statm.trim().split("\\s+");
        if (f.length < 2) return -1;
        try {
            return Long.parseLong(f[1]);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // ================= 메모리 =================
    private static final Pattern MEM_TOTAL = Pattern.compile("(?m)^MemTotal:\\s+(\\d+) kB"),
            MEM_AVAILABLE = Pattern.compile("(?m)^MemAvailable:\\s+(\\d+) kB");

    /**
     * /proc/meminfo 에서 전체와 쓸 수 있는 메모리를 읽는다.
     *
     * @param text /proc/meminfo 의 글
     * @return {MemTotal kB, MemAvailable kB}. 둘 중 하나라도 없으면 null
     */
    public static long[] memInfo(String text) {
        if (text == null) return null;
        Matcher t = MEM_TOTAL.matcher(text), a = MEM_AVAILABLE.matcher(text);
        if (!t.find() || !a.find()) return null;
        return new long[]{Long.parseLong(t.group(1)), Long.parseLong(a.group(1))};
    }

    // ================= GPU =================
    /**
     * KGSL {@code gpubusy} ("busy total", 마지막 1초 남짓 창의 µs) → %. total 이 0 이면 GPU 가 꺼져 쉬는 중이라 0.
     *
     * @param text gpubusy 파일의 글
     * @return % (0~100). 못 읽으면 NaN
     */
    public static float gpuBusyPct(String text) {
        if (text == null) return Float.NaN;
        String[] f = text.trim().split("\\s+");
        if (f.length < 2) return Float.NaN;
        try {
            long busy = Long.parseLong(f[0]), total = Long.parseLong(f[1]);
            if (total <= 0) return 0;
            return clampPct(busy * 100f / total);
        } catch (NumberFormatException e) {
            return Float.NaN;
        }
    }

    private static final Pattern GPU_WORK = Pattern.compile("^\\s*\\d+\\s+(\\d+)\\s+(\\d+)\\s+\\d+\\s*$");

    /**
     * {@code dumpsys gpu --gpuwork} 의 한 줄 "gpu_id uid total_active_ns total_inactive_ns" 가 그 uid 것이면 active ns, 아니면 -1.
     * (GPU 가 여럿이면 줄이 여럿: 부르는 쪽이 더한다)
     *
     * @param line dumpsys 출력 한 줄
     * @param uid  찾는 앱 uid (Pocketop 자신)
     * @return 그 uid 가 GPU 를 쓴 시간 ns (부팅부터 쌓인 값). 다른 uid 이거나 꼴이 다르면 -1
     */
    public static long gpuWorkActiveNs(String line, int uid) {
        if (line == null) return -1;
        Matcher m = GPU_WORK.matcher(line);
        if (!m.matches() || Long.parseLong(m.group(1)) != uid) return -1;
        return Long.parseLong(m.group(2));
    }

    // ================= 온도 =================
    private static final Pattern HAL_TEMP = Pattern.compile("Temperature\\{mValue=(-?[\\d.]+), mType=\\d+, mName=([A-Za-z0-9_]+)");

    /**
     * {@code dumpsys thermalservice} 의 'Current temperatures from HAL' 아래 한 줄 → {이름, 온도} (예 {"AP", "43.2"}).
     *
     * @param line dumpsys 출력 한 줄
     * @return {센서 이름, °C 글}. 맞지 않으면 null
     */
    public static String[] halTemp(String line) {
        if (line == null) return null;
        Matcher m = HAL_TEMP.matcher(line);
        return m.find() ? new String[]{m.group(2), m.group(1)} : null;
    }

    /**
     * 삼성 서미스터 sysfs ({@code /sys/class/sec/sec-ap-thermistor/temperature}) 값을 °C 로.
     *
     * @param text 파일의 글 (0.1°C 단위 정수, 예: "432")
     * @return °C (예: 43.2). 못 읽으면 NaN
     */
    public static float tenthsC(String text) {
        if (text == null) return Float.NaN;
        try {
            return Integer.parseInt(text.trim()) / 10f;
        } catch (NumberFormatException e) {
            return Float.NaN;
        }
    }

    static float clampPct(float p) { return Math.max(0, Math.min(100, p)); }
}
