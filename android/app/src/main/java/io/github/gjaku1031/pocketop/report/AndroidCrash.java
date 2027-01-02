package io.github.gjaku1031.pocketop.report;

import android.app.Application;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.Log;

import io.github.gjaku1031.pocketop.BuildConfig;
import io.github.gjaku1031.pocketop.text.NotShown;

import org.json.JSONException;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 죽은 자리를 폰에 남긴다. 죽는 순간에는 파일 하나만 쓰고({@link #watch}), 그 기록은 사람이 만드는 문제 보고의 '앱이 꺼진 기록' 묶음에 든다
 * ({@link #lines}). 앱이 저절로 서버로 보내는 크래시 보고는 0.6.0 에서 없앴다 (결정 115).
 */
public final class AndroidCrash {
    private AndroidCrash() { }

    // ================= 죽는 순간 =================
    /**
     * 우리 프로세스마다 맨 먼저 부른다. 안드로이드가 걸어 둔 것이 이어서 프로세스를 끝낸다.
     *
     * @param app 지금 프로세스의 Application
     */
    public static void watch(Application app) {
        Thread.UncaughtExceptionHandler android = Thread.getDefaultUncaughtExceptionHandler();
        CrashBox box = new CrashBox(dir(app));
        String process = process(app, Application.getProcessName());
        Thread.setDefaultUncaughtExceptionHandler((thread, e) -> {
            try {
                box.keep(new Crash(Crash.Kind.JAVA, System.currentTimeMillis(), process, thread.getName(), version(), CrashText.of(e)), Process.myPid());
            } catch (Throwable failed) {
                Log.w(AndroidReport.TAG, "크래시를 적어 두지 못함", failed);   // 여기서 또 던지면 원래의 크래시가 묻힌다
            } finally {
                if (android != null) android.uncaughtException(thread, e);
            }
        });
    }

    /**
     * 잡아서 프로세스가 죽지 않은 뜻밖의 예외를 같은 자리에 남긴다. 기록은 몇 개뿐이라 되풀이되는 것은 부르는 쪽이 한 번만 부른다.
     *
     * @param c 아무 Context
     * @param e 예외
     */
    public static void caught(Context c, Throwable e) {
        try {
            new CrashBox(dir(c)).keep(new Crash(Crash.Kind.CAUGHT, System.currentTimeMillis(), process(c, Application.getProcessName()), Thread.currentThread().getName(), version(), CrashText.of(e)), Process.myPid());
        } catch (IOException | JSONException failed) {
            Log.w(AndroidReport.TAG, "잡은 예외를 적어 두지 못함", failed);
        }
    }

    private static File dir(Context c) { return new File(c.getFilesDir(), "crash"); }

    private static Crash.App version() { return new Crash.App(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE); }

    /** 메인 프로세스는 빈 글, 나머지는 ":wayland" 처럼 */
    private static String process(Context c, String name) { return name.replace(c.getPackageName(), ""); }

    // ================= 메인 프로세스 =================
    /**
     * 옛 판의 크래시 자동 보고가 남긴 파일(보낼 보고·장부·묻기 표시)을 지운다. {@code PocketopApp} 이 메인 프로세스의 뒷 스레드에서 부른다.
     *
     * @param c 아무 Context
     */
    public static void sweep(Context c) {
        if (new CrashBox(dir(c.getApplicationContext())).sweepRetired()) Log.i(AndroidReport.TAG, "옛 크래시 자동 보고의 파일을 지움");
    }

    /**
     * 문제 보고에 담을 남은 기록. 크래시마다 머리 한 줄(때·종류·프로세스·스레드·앱의 판)과 스택의 줄들. 가리기는 보고가 한다.
     *
     * @param c 아무 Context
     * @return 오래된 것부터. 없으면 빈 목록
     */
    static List<String> lines(Context c) {
        List<String> out = new ArrayList<>();
        for (Crash k : new CrashBox(dir(c.getApplicationContext())).read()) {
            out.add(AndroidReport.stamp(k.at()) + " " + k.kind().id + " process=" + k.process() + " thread=" + k.thread() + " app=" + k.version().name() + " (" + k.version().code() + ")");
            for (String l : k.stack().split("\n")) if (!l.isEmpty()) out.add(l);
        }
        return out;
    }

    // ================= 디버그 =================
    /**
     * {@code debug crash …} (docs/DEBUGGING.md): {@code java}·{@code native} 는 앱을 죽인다. {@code status} 는 남은 기록의 수.
     *
     * @param c       아무 Context
     * @param command 디버그 인텐트의 낱말 뒤
     * @return 답 한 줄
     */
    @NotShown("디버그 인텐트의 답")
    public static String debug(Context c, String command) {
        Handler main = new Handler(Looper.getMainLooper());
        switch (command.trim()) {
            case "java":
                main.post(() -> { throw new IllegalStateException("crash java"); });
                return "곧 죽음 (Java)";
            case "native":
                main.postDelayed(() -> Process.sendSignal(Process.myPid(), 6), 200);   // SIGABRT: 안드로이드가 네이티브 크래시로 적는다
                return "곧 죽음 (네이티브)";
            case "":
            case "status":
                return "남은 기록 " + new CrashBox(dir(c.getApplicationContext())).raw().size() + "개 (상한 " + CrashBox.RAW + ")";
            default:
                return "쓰는 법: crash java|native|status";
        }
    }
}
