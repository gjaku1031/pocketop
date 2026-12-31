package io.github.gjaku1031.pocketop.appstop;

import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.util.Log;

import io.github.gjaku1031.pocketop.BuildConfig;
import io.github.gjaku1031.pocketop.door.Program;
import io.github.gjaku1031.pocketop.door.ShellFile;
import io.github.gjaku1031.pocketop.door.ShellFiles;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** 일꾼 상주 안에서 {@link StopDesk} 가 폰에 닿는 길: 셸 프로그램, {@code /proc}, 막아 둔 앱의 기록 */
@NotShown("셸 프로세스의 로그")
public final class ResidentStop implements StopDesk.Port {
    private static final String TAG = "PocketopAppStop";
    /** 막아 둔 앱의 이름, 한 줄에 하나 */
    private static final File RECORD = new File(ShellFiles.AT + "squeezed");
    private static final long EXEC_MS = 8_000;
    private static final int MAX_OUT = 8 << 20;
    /** 사람의 앱의 uid. 둘째 사용자의 것은 여기 들지 않는다 */
    private static final int FIRST_APP = 10_000, LAST_APP = 19_999;

    private final String pkg;
    private final int uid;

    private ResidentStop(String pkg, int uid) {
        this.pkg = pkg;
        this.uid = uid;
    }

    /**
     * 상주가 뜰 때 한 번 만든다. 앞 상주가 막아 둔 채 남긴 앱이 있으면 푼다.
     *
     * @param pkg 앱의 패키지 이름
     * @param uid 앱의 uid
     * @return 끄고 되돌리는 자리
     */
    public static StopDesk open(String pkg, int uid) {
        StopDesk d = new StopDesk(new ResidentStop(pkg, uid), pkg, BuildConfig.class.getPackage().getName());
        d.recover();
        return d;
    }

    @Override public String run(String... argv) throws IOException {
        List<String> all = new ArrayList<>(Arrays.asList(argv));
        all.set(0, "/system/bin/" + argv[0]);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int exit = Program.run(new ProcessBuilder(all), EXEC_MS, in -> {
            byte[] buf = new byte[16_384];
            for (int n; (n = in.read(buf)) > 0; ) if (out.size() < MAX_OUT) out.write(buf, 0, n);
        });
        String text = new String(out.toByteArray(), StandardCharsets.UTF_8);
        if (exit != 0) throw new IOException(String.join(" ", argv) + " → " + exit + " " + text.substring(0, Math.min(200, text.length())).trim());
        return text;
    }

    @Override public List<StopDesk.Proc> processes() {
        List<StopDesk.Proc> all = new ArrayList<>();
        for (String pid : pids()) {
            try {
                int owner = Os.stat("/proc/" + pid).st_uid;
                if (owner < FIRST_APP || owner > LAST_APP) continue;
                all.add(new StopDesk.Proc(owner, Integer.parseInt(text("/proc/" + pid + "/oom_score_adj"))));
            } catch (ErrnoException | IOException | NumberFormatException e) {
                // 보는 사이에 끝난 프로세스다
            }
        }
        return all;
    }

    @Override public boolean appRuns() {
        for (String pid : pids()) {
            try {
                if (Os.stat("/proc/" + pid).st_uid == uid && text("/proc/" + pid + "/cmdline").split("\0")[0].equals(pkg)) return true;
            } catch (ErrnoException | IOException e) {
                // 보는 사이에 끝난 프로세스다
            }
        }
        return false;
    }

    private static String[] pids() {
        String[] all = new File("/proc").list((d, n) -> Character.isDigit(n.charAt(0)));
        return all == null ? new String[0] : all;
    }

    private static String text(String path) throws IOException { return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8).trim(); }

    @Override public Set<String> recorded() {
        Set<String> all = new TreeSet<>();
        String s = ShellFile.read(RECORD);
        if (s != null) for (String l : s.split("\n")) if (!l.isBlank()) all.add(l.trim());
        return all;
    }

    @Override public boolean hasRecord() { return ShellFile.read(RECORD) != null; }

    @Override public void keepRecord(Set<String> apps) throws IOException {
        ShellFile.writeForGood(RECORD, apps.isEmpty() ? "" : String.join("\n", apps) + "\n", ShellFile.SHELL_ONLY);
    }

    @Override public long availableMb() {
        try {
            for (String l : text("/proc/meminfo").split("\n")) if (l.startsWith("MemAvailable:")) return Long.parseLong(l.replaceAll("\\D", "")) >> 10;
        } catch (IOException | NumberFormatException e) {
            Log.w(TAG, "메모리를 읽지 못함", e);
        }
        return 0;
    }

    @Override public long now() { return SystemClock.elapsedRealtime(); }

    @Override public void sleep(long ms) throws InterruptedException { Thread.sleep(ms); }

    @Override public void log(String line, Throwable e) { Log.i(TAG, line, e); }
}
