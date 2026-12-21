package io.github.gjaku1031.pocketop.panel;

import android.annotation.SuppressLint;
import android.os.IBinder;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.util.Log;

import io.github.gjaku1031.pocketop.capability.Api;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 셸 프로세스(상주·지킴이)가 패널과 안드로이드에 닿는 손. 스스로 위험한 라이브러리를 불러오지 않는다: 전원은 짧은 프로세스({@link PanelPowerMain})로 바꾼다.
 * 화면 목록과 깨어 있는지는 바인더로 물어 싸다 (1초마다 부른다). {@code dumpsys SurfaceFlinger} 는 끄고 켤 때와 드문 확인에만 쓴다.
 */
@NotShown("셸 프로세스의 로그")
final class PanelHands {
    static final String TAG = "PocketopPanel";
    static final String APP_PROCESS = "/system/bin/app_process", BIN = "/system/bin";
    /** 짧은 프로세스와 셸 프로그램 하나의 시한 */
    private static final long POWER_MS = 4_000, PROGRAM_MS = 3_000;
    /** {@code Display.TYPE_EXTERNAL} */
    private static final int TYPE_EXTERNAL = 2;
    private static final int MAX_OUT = 1 << 20;

    private final String apk, pkg;
    /** 진동 서비스의 바인더 (처음 물을 때 얻는다) */
    private Object vibrator;

    /**
     * @param apk 지금 APK 경로
     * @param pkg 앱의 패키지 이름
     */
    PanelHands(String apk, String pkg) {
        this.apk = apk;
        this.pkg = pkg;
    }

    /**
     * 짧은 프로세스로 패널의 전원을 바꾼다. 됐는지는 {@link #mode} 로 본다.
     *
     * @param on 켠다
     */
    void power(boolean on) {
        ProcessBuilder b = new ProcessBuilder(APP_PROCESS, BIN, PanelPowerMain.class.getName(), on ? PanelPowerMain.ON : PanelPowerMain.OFF);
        b.environment().put("CLASSPATH", apkNow());
        String out = run(b, POWER_MS);
        Log.i(TAG, "패널 " + (on ? "켜기" : "끄기") + ": " + (out.contains(PanelPowerMain.DONE) ? "보냄" : "안 됨 — " + out.trim()));
    }

    /** 앱이 새로 깔리면 옛 경로가 없어진다: 그때도 켤 수 있게 새 경로를 묻는다 */
    private String apkNow() {
        if (new File(apk).exists()) return apk;
        for (String l : run(new ProcessBuilder(BIN + "/pm", "path", pkg), PROGRAM_MS).split("\n")) {
            if (l.startsWith("package:") && l.endsWith("base.apk")) return l.substring("package:".length()).trim();
        }
        return apk;
    }

    /** @return SurfaceFlinger 가 말하는 폰 패널의 전원, 모르면 null */
    PanelDump.Mode mode() {
        return PanelDump.internal(run(new ProcessBuilder(BIN + "/dumpsys", "-t", "2", "SurfaceFlinger", "--displays"), PROGRAM_MS));
    }

    /** @return {@code getevent -pi} 의 글 */
    String inputs() { return run(new ProcessBuilder(BIN + "/getevent", "-pi"), PROGRAM_MS); }

    /** 안드로이드를 깨운다 (전원 버튼이 재운 것을 되돌린다) */
    void wakeAndroid() { run(new ProcessBuilder(BIN + "/input", "keyevent", "KEYCODE_WAKEUP"), PROGRAM_MS); }

    /** @return 안드로이드가 깨어 있다 */
    @SuppressLint({"PrivateApi", "DiscouragedPrivateApi"})
    boolean awake() {
        try {
            IBinder b = (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "power");
            Object power = Class.forName("android.os.IPowerManager$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
            return (Boolean) Class.forName("android.os.IPowerManager").getMethod("isInteractive").invoke(power);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("isInteractive", e);
        }
    }

    /**
     * 폰이 지금 떨고 있는지. 앱에는 주지 않고 셸에는 준다 ({@code ACCESS_VIBRATOR_STATE}).
     *
     * @return 진동 모터 가운데 하나라도 돈다
     */
    @SuppressLint({"PrivateApi", "DiscouragedPrivateApi"})
    boolean vibrating() {
        try {
            boolean many = Api.android12();
            if (vibrator == null) {
                IBinder b = (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, many ? "vibrator_manager" : "vibrator");
                vibrator = Class.forName(many ? "android.os.IVibratorManagerService$Stub" : "android.os.IVibratorService$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
            }
            Class<?> c = Class.forName(many ? "android.os.IVibratorManagerService" : "android.os.IVibratorService");
            if (!many) return (Boolean) c.getMethod("isVibrating").invoke(vibrator);
            for (int id : (int[]) c.getMethod("getVibratorIds").invoke(vibrator)) if ((Boolean) c.getMethod("isVibrating", int.class).invoke(vibrator, id)) return true;
            return false;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("isVibrating", e);
        }
    }

    /** @return 외부 모니터가 붙어 있다 */
    boolean monitor() {
        try {
            Object global = global();
            for (int id : (int[]) global.getClass().getMethod("getDisplayIds").invoke(global)) {
                Object info = displayInfo(id);
                if (info != null && type(info) == TYPE_EXTERNAL) return true;
            }
            return false;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("displays", e);
        }
    }

    @SuppressLint("PrivateApi")
    private static Object global() throws ReflectiveOperationException {
        return Class.forName("android.hardware.display.DisplayManagerGlobal").getMethod("getInstance").invoke(null);
    }

    static Object displayInfo(int id) throws ReflectiveOperationException {
        Object global = global();
        return global.getClass().getMethod("getDisplayInfo", int.class).invoke(global, id);
    }

    static int type(Object info) throws ReflectiveOperationException { return info.getClass().getField("type").getInt(info); }

    /**
     * 앱의 메인 프로세스를 찾는다.
     *
     * @param uid 앱 uid
     * @return pid, 없으면 0
     */
    int appPid(int uid) {
        String[] names = new File("/proc").list();
        if (names == null) return 0;
        for (String n : names) {
            if (!n.matches("\\d+")) continue;
            int pid = Integer.parseInt(n);
            if (!isApp(pid)) continue;
            try {
                if (Os.stat("/proc/" + n).st_uid == uid) return pid;
            } catch (ErrnoException e) {
                // 그새 끝났다
            }
        }
        return 0;
    }

    /**
     * 그 프로세스가 아직 앱의 메인 프로세스인지.
     *
     * @param pid 찾아 둔 pid
     * @return 명령 줄이 앱의 패키지 이름 그대로면 참 (다른 프로세스는 {@code :이름} 이 붙는다)
     */
    boolean isApp(int pid) {
        try {
            String cmd = new String(Files.readAllBytes(new File("/proc/" + pid + "/cmdline").toPath()), StandardCharsets.UTF_8);
            int nul = cmd.indexOf('\0');
            return (nul < 0 ? cmd : cmd.substring(0, nul)).equals(pkg);
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * 상태 파일에 적는다. 앱이 읽는 중에도 반쪽을 보지 않게 옆에 쓰고 바꿔치기한다.
     *
     * @param s 상태
     * @return 적었다
     */
    static boolean note(PanelState s) {
        File tmp = new File(PanelState.FILE + "." + android.os.Process.myPid());
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write((s.line() + "\n").getBytes(StandardCharsets.UTF_8));
            Os.fchmod(out.getFD(), 0644);
            Os.rename(tmp.getPath(), PanelState.FILE);
            return true;
        } catch (IOException | ErrnoException e) {
            Log.w(TAG, "상태를 적지 못함", e);
            return false;
        }
    }

    /** @return 지금 (부팅 뒤 ms) */
    static long now() { return SystemClock.elapsedRealtime(); }

    /** 프로그램 하나를 시한 안에 돌린다. 시한을 넘기면 죽이고 그때까지의 글을 준다 */
    private static String run(ProcessBuilder b, long ms) {
        Process p;
        try {
            p = b.redirectErrorStream(true).start();
        } catch (IOException e) {
            Log.w(TAG, "띄우지 못함: " + b.command().get(0), e);
            return "";
        }
        Thread watch = new Thread(() -> {
            try { if (!p.waitFor(ms, TimeUnit.MILLISECONDS)) p.destroyForcibly(); }
            catch (InterruptedException ignored) { /* 끝났다 */ }
        }, "pocketop-panel-watch");
        watch.setDaemon(true);
        watch.start();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = p.getInputStream()) {
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) if (out.size() < MAX_OUT) out.write(buf, 0, n);
        } catch (IOException e) {
            // 죽인 프로세스의 파이프가 닫혔다
        }
        watch.interrupt();
        p.destroy();
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    /**
     * 지킴이를 띄우는 명령. 표준 입력은 상주가 쥔다: 상주가 죽으면 닫혀서 지킴이가 안다.
     *
     * @param uid 앱 uid
     * @return 띄울 프로세스
     */
    ProcessBuilder guard(int uid) {
        ProcessBuilder b = new ProcessBuilder(List.of(APP_PROCESS, BIN, PanelGuardMain.class.getName(), PanelGuardMain.RUN, apk, pkg, Integer.toString(uid)));
        b.environment().put("CLASSPATH", apk);
        return b.redirectErrorStream(true);
    }
}
