package io.github.gjaku1031.pocketop.usage;

import io.github.gjaku1031.pocketop.shellworker.WorkerVerb;

/**
 * 셸 권한으로만 읽히는 값: 폰 전체 CPU(/proc/stat), 엑시노스의 폰 전체 GPU({@link WorkerVerb#GPU_BUSY}), Pocketop uid 의 GPU 시간(dumpsys gpu --gpuwork),
 * 안드로이드가 보는 AP·표면 온도(dumpsys thermalservice 의 HAL 값). 앱(untrusted_app)은 모두 읽지 못한다.
 * 뒤의 둘은 {@link WorkerVerb#DUMP_EVERY_S} 초에 한 번만 오고, 그 사이에는 앞의 값을 둔다.
 * <p>
 * 폰에서 도는 셸 고리({@link #script})가 {@code periodS} 초마다 한 묶음을 내고, 이 클래스가 줄을 받아 묶음이 끝날 때({@code @end})
 * 앞 묶음과 견줘 사용률을 센다. 안드로이드 API 를 쓰지 않는다 (JVM 시험). 한 스레드에서만 부른다.
 */
final class ShellUsage {
    /** 드물게 오는 값이 이만큼 (초) 끊기면 지운다 */
    private static final int STALE_S = 3 * WorkerVerb.DUMP_EVERY_S;

    private final int uid;

    // 지금 받는 묶음
    private double up = -1;
    private long[] cpu;
    private long gpuNs = -1;
    private float ap = Float.NaN, skin = Float.NaN, busy = Float.NaN;

    // 앞 묶음
    private long[] prevCpu;
    private long prevGpuNs = -1;
    /** GPU 시간과 온도가 마지막으로 온 때 */
    private double gpuUp = -1, tempUp = -1;

    /** 마지막으로 끝난 묶음의 값 (앞 묶음이 없으면 사용률은 NaN) */
    float phoneCpu = Float.NaN, phoneGpu = Float.NaN, pocketopGpu = Float.NaN, apC = Float.NaN, skinC = Float.NaN;
    /** 끝난 묶음 수 */
    int blocks;

    ShellUsage(int uid) { this.uid = uid; }

    /**
     * 폰 셸(mksh)에서 도는 고리. 프로세스는 dumpsys 둘·grep 둘뿐이고 그것도 몇 번에 한 번이며, 나머지는 셸 안에서 읽는다
     * (12-01 실측: 둘 합쳐 50ms 안팎, 시스템 시간 30ms).
     */
    static String script(int uid, int periodS) {
        return "i=0; u=" + uid + "; while :; do"
                + " read up rest < /proc/uptime; echo \"@up $up\";"
                + " read l < /proc/stat; echo \"$l\";"
                + " read b < " + WorkerVerb.GPU_BUSY + " && echo \"@gpu $b\";"
                + " if [ $((i % " + Math.max(1, WorkerVerb.DUMP_EVERY_S / periodS) + ")) = 0 ]; then"
                + " dumpsys gpu --gpuwork | grep \" $u \";"
                + " dumpsys thermalservice | grep -A8 'Current temperatures from HAL'; fi; i=$((i+1));"
                + " echo @end; sleep " + periodS + "; done";
    }

    /** 셸이 낸 한 줄. 묶음이 끝났으면 true (값이 바뀜) */
    boolean line(String l) {
        if (l == null) return false;
        String s = l.trim();
        if (s.equals("@end")) { finish(); return true; }
        if (s.startsWith("@up ")) {
            try { up = Double.parseDouble(s.substring(4).trim()); } catch (NumberFormatException ignored) { up = -1; }
            return false;
        }
        if (s.startsWith("@gpu ")) { busy = UsageMath.percent(s.substring(5)); return false; }
        if (s.startsWith("cpu ")) { cpu = UsageMath.cpuTicks(s); return false; }
        long g = UsageMath.gpuWorkActiveNs(s, uid);
        if (g >= 0) { gpuNs = (gpuNs < 0 ? 0 : gpuNs) + g; return false; }
        String[] t = UsageMath.halTemp(s);
        if (t != null) {
            try {
                if (t[0].equals("AP")) ap = Float.parseFloat(t[1]);
                else if (t[0].equals("SKIN")) skin = Float.parseFloat(t[1]);
            } catch (NumberFormatException ignored) {
                // 못 읽은 온도는 비워 둔다
            }
        }
        return false;
    }

    private void finish() {
        phoneCpu = UsageMath.busyPct(prevCpu, cpu);
        phoneGpu = busy;
        if (gpuNs >= 0) {
            double dt = up - gpuUp;
            pocketopGpu = gpuUp >= 0 && up >= 0 && dt > 0 && prevGpuNs >= 0 && gpuNs >= prevGpuNs
                    ? UsageMath.clampPct((float) ((gpuNs - prevGpuNs) / (dt * 1e9) * 100)) : Float.NaN;
            gpuUp = up;
            prevGpuNs = gpuNs;
        } else if (up - gpuUp > STALE_S) pocketopGpu = Float.NaN;
        if (!Float.isNaN(ap) || !Float.isNaN(skin)) {
            apC = ap;
            skinC = skin;
            tempUp = up;
        } else if (up - tempUp > STALE_S) apC = skinC = Float.NaN;
        blocks++;
        prevCpu = cpu;
        up = -1;
        cpu = null;
        gpuNs = -1;
        ap = skin = busy = Float.NaN;
    }

    /** 셸이 끊겼다 다시 붙는다: 앞 묶음과 견주지 않는다 */
    void reset() {
        gpuUp = tempUp = up = -1;
        prevCpu = cpu = null;
        prevGpuNs = gpuNs = -1;
        ap = skin = busy = Float.NaN;
        phoneCpu = phoneGpu = pocketopGpu = apC = skinC = Float.NaN;
    }
}
