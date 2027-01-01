package io.github.gjaku1031.pocketop.vm;

import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import io.github.gjaku1031.pocketop.BuildConfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * 개발판에서만 듣는 시험용 고르기: 가상 머신이 폰의 클럭을 더 받을 길들을 하나씩 켜 본다. 정식판은 묻지도 않고 {@link #NONE} 이다.
 * <pre>adb shell setprop debug.pocketop.vm.clock top,nice=-10</pre>
 * virtmgr 는 우리가 부른 스레드에서, crosvm 과 vCPU 스레드는 그 아래에서 fork 된다. 그래서 앱이 그 순간에 가진 묶음(cgroup)과 nice 를 물려받고,
 * 나중에 앱의 묶음이 바뀌어도 따라가지 않는다. virtmgr 는 {@code :vm} 프로세스가 사는 동안 하나이므로, 고르기를 바꾸면 앱을 force-stop 하고 켠다.
 *
 * @param group   {@code :vm} 이 이 묶음이 될 때까지 기다렸다 켠다. 이 둘을 견주려고 사람이 앱을 앞에 두거나 홈으로 나간다
 * @param nice    물려줄 nice. 0 이면 건드리지 않는다
 * @param boost   AVF 의 {@code boostUclamp} 를 켠다. 앱에는 uclamp 를 바꿀 권한이 없어 듣지 않을 것으로 보인다: 그것을 확인하는 데 쓴다
 * @param params  커널에 더 줄 말들
 * @param unknown 알아듣지 못한 낱말들
 */
record VmTrial(Group group, int nice, boolean boost, List<String> params, List<String> unknown) {
    private static final String TAG = "PocketopVm";
    private static final String PROPERTY = "debug.pocketop.vm.clock";
    private static final int MIN_NICE = -20;
    /** 이만큼 기다려도 그 묶음이 되지 않으면 그냥 켠다 (ms) */
    private static final long GROUP_MS = 10_000;
    private static final long LOOK_MS = 50;

    /** 켤 때의 묶음 */
    enum Group {
        /** 그때의 것 그대로 */
        ANY,
        /** top-app: 앱이 앞에 있다 */
        TOP,
        /** top-app 이 아닌 것: 앱이 뒤에 있다 */
        BACK
    }

    /** 아무것도 고르지 않음 */
    static final VmTrial NONE = new VmTrial(Group.ANY, 0, false, List.of(), List.of());

    /** @return 지금 고른 것. 정식판이면 늘 {@link #NONE} */
    static VmTrial now() { return BuildConfig.DEBUG ? of(AndroidVmPhone.property(PROPERTY)) : NONE; }

    /**
     * 고르기를 읽는다.
     *
     * @param said 쉼표로 나눈 낱말들: {@code top} 이나 {@code back}, {@code nice=-10}, {@code boost}, {@code param=<커널에 줄 말>}. null 이면 없음
     * @return 고른 것
     */
    static VmTrial of(String said) {
        if (said == null || said.isBlank()) return NONE;
        Group group = Group.ANY;
        boolean boost = false;
        int nice = 0;
        List<String> params = new ArrayList<>(), unknown = new ArrayList<>();
        for (String w : said.trim().split("\\s*,\\s*")) {
            if (w.equals("top")) group = Group.TOP;
            else if (w.equals("back")) group = Group.BACK;
            else if (w.equals("boost")) boost = true;
            else if (w.startsWith("param=") && w.length() > 6) params.add(w.substring(6));
            else if (w.matches("nice=-\\d{1,2}") && Integer.parseInt(w.substring(5)) >= MIN_NICE) nice = Integer.parseInt(w.substring(5));
            else unknown.add(w);
        }
        return new VmTrial(group, nice, boost, List.copyOf(params), List.copyOf(unknown));
    }

    /**
     * virtmgr 가 뜨기 전에, 그것을 띄울 스레드에서 부른다. 끝나면 {@link #leave} 를 부른다.
     *
     * @param late virtmgr 가 이미 떠 있다: 묶음과 nice 는 그때의 것이 그대로 간다
     * @return 이 스레드가 갖고 있던 nice
     */
    int enter(boolean late) {
        if (!BuildConfig.DEBUG) return 0;
        int had = Process.getThreadPriority(0);
        if (!unknown.isEmpty()) Log.w(TAG, "시험: 모르는 낱말 " + unknown);
        if (late && (group != Group.ANY || nice != 0)) Log.w(TAG, "시험: virtmgr 가 이미 떠 있어 묶음과 nice 는 바뀌지 않음. force-stop 뒤에 켠다");
        long by = SystemClock.uptimeMillis() + GROUP_MS;
        while (group != Group.ANY && !late && inTopApp(groups()) != (group == Group.TOP) && SystemClock.uptimeMillis() < by) SystemClock.sleep(LOOK_MS);
        if (nice != 0) try {
            Process.setThreadPriority(nice);
        } catch (RuntimeException e) {
            Log.w(TAG, "시험: nice 를 바꾸지 못함", e);
        }
        Log.i(TAG, "시험: " + this + ", 물려줄 nice " + Process.getThreadPriority(0) + ", 묶음 " + groups());
        return had;
    }

    /**
     * 스레드를 되돌린다.
     *
     * @param had {@link #enter} 가 준 값
     */
    void leave(int had) {
        if (nice != 0) Process.setThreadPriority(had);
    }

    /**
     * 묶음이 top-app 인지 본다.
     *
     * @param groups {@code /proc/thread-self/cgroup} 의 줄들
     * @return cpu 묶음이 top-app 이면 true
     */
    static boolean inTopApp(List<String> groups) {
        for (String g : groups) {
            String[] part = g.split(":", 3);   // 번호:다스리는 것들:자리
            if (part.length == 3 && List.of(part[1].split(",")).contains("cpu")) return part[2].equals("/top-app");
        }
        return false;
    }

    private static List<String> groups() {
        try {
            return Files.readAllLines(Paths.get("/proc/thread-self/cgroup"));
        } catch (IOException e) {
            Log.w(TAG, "시험: 묶음을 읽지 못함", e);
            return List.of();
        }
    }
}
