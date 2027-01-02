package io.github.gjaku1031.pocketop.report;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;

import io.github.gjaku1031.pocketop.BuildConfig;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.capability.Capabilities;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.log.LogPick;
import io.github.gjaku1031.pocketop.log.Logcat;
import io.github.gjaku1031.pocketop.moonlight.AndroidStreamEngine;
import io.github.gjaku1031.pocketop.pacesetter.ActualRefreshFeed;
import io.github.gjaku1031.pocketop.pacesetter.MonitorFeed;
import io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter;
import io.github.gjaku1031.pocketop.shellworker.ShellWorker;
import io.github.gjaku1031.pocketop.shellworker.WorkerVerb;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/** 이 폰에서 보고를 모으고 파일로 낸다. 뒷 스레드에서 부른다. 담는 것의 목록은 ADR-0047 */
public final class AndroidReport {
    static final String TAG = "PocketopReport";
    private static final long RECENT_MS = 30 * 60_000;
    /** 문라이트의 하루치는 다섯 시간에 3MB 쯤이다. 열 시간 치를 본다 */
    private static final int STREAM_TAIL_BYTES = 6 << 20;

    private AndroidReport() { }

    /**
     * 보고에 담을 가상 머신의 기록이 어디 있는지 꽂는다. 거기서도 {@link LogPick#ubuntu} 가 고른 줄만 담는다.
     *
     * @param files 앱 폴더 안의 기록 파일들, 오래된 것부터. 아직 없는 것이 있어도 된다
     */
    public static void ubuntuLogs(List<File> files) { GuestLogs.ubuntu(files); }

    /**
     * 문제 보고 하나를 모은다: 크래시·설정·앱 로그·스트림·가상 머신의 기록을 이 폰이 아는 이름으로 가려 담는다.
     * logcat 과 파일을 읽어 오래 걸리므로 메인 스레드에서 부르지 않는다.
     *
     * @param c       아무 Context
     * @param monitor 지금 모니터의 글 ({@link #monitor}). 메인 스레드의 것이라 부르는 쪽이 읽어 온다
     * @return 가린 보고
     */
    public static Report collect(Context c, List<String> monitor) {
        Context app = c.getApplicationContext();
        File files = app.getFilesDir();

        List<Report.Section> s = new ArrayList<>();
        List<String> crash = exits(app);
        crash.addAll(AndroidCrash.lines(app));   // 폰에 남긴 Java 크래시의 스택
        crash.addAll(logcat(LogPick::crash, "-b", "crash"));
        s.add(Report.Section.facts(Texts.get(R.string.report_crash), crash));
        s.add(Report.Section.facts(Texts.get(R.string.report_monitor), monitor));
        s.add(Report.Section.facts(Texts.get(R.string.report_settings), Report.settings(app.getSharedPreferences("pocketop", Context.MODE_PRIVATE).getAll())));
        List<String> kept = keptLog(files);
        s.add(new Report.Section(Texts.get(R.string.report_app_log), kept.isEmpty() ? logcat(LogPick::app, "-T", stamp(System.currentTimeMillis() - RECENT_MS)) : kept,
                true, Report.unreadNote(logcatRuns(), kept)));
        s.add(display(app));
        List<String> stream = new ArrayList<>();
        for (File f : AndroidStreamEngine.recentLogs(files)) stream.addAll(GuestLogs.tail(f, STREAM_TAIL_BYTES, LogPick::stream));
        s.add(new Report.Section(Texts.get(R.string.report_stream_log), stream));
        s.add(new Report.Section(Texts.get(R.string.report_ubuntu_log), GuestLogs.ubuntu()));
        // 판 번호는 여섯 자리라 그냥 적으면 페어링 코드로 보고 지운다
        String head = "Pocketop " + BuildConfig.VERSION_NAME + " (build-" + BuildConfig.VERSION_CODE + ", " + BuildConfig.BUILD_TYPE + ")\n" + Capabilities.of(app).report();
        return Report.of(head, s, redactor(app));
    }

    /** 화면 기록 묶음: 사람이 보고를 만들거나 {@code log read display} 를 부른 이때만 일꾼 상주에게 한 번 모으게 한다 */
    private static Report.Section display(Context app) { return DisplayRecord.collect(MonitorPacesetter.unplugs(app), r -> r.verb() == WorkerVerb.DISPLAY_LOG ? ShellWorker.of(app).displayLog() : ShellWorker.of(app).call(r), DisplayRecord.WAIT_MS); }

    /**
     * 보고의 화면 기록 묶음만, 보고와 똑같이 가려서 ({@code log read display}). 뒷 스레드에서.
     *
     * @param c 아무 Context
     * @return 가린 줄들 (첫 줄은 제목)
     */
    public static List<String> displayLog(Context c) {
        Context app = c.getApplicationContext();
        List<String> all = Report.of("", List.of(display(app)), redactor(app)).lines();
        return all.subList(2, all.size());   // 빈 머리와 묶음 앞의 빈 줄을 뺀다
    }

    /**
     * {@link #collect} 에 넘길 지금 모니터의 글. 메인 스레드에서
     *
     * @param c 아무 Context
     * @return 모니터 상태 한 줄과 실제 주사율 한 줄
     */
    public static List<String> monitor(Context c) { return List.of(MonitorFeed.of(c).monitor().describe(), ActualRefreshFeed.of(c).describe()); }

    /** logcat 이 받는 시각 */
    static String stamp(long at) { return new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date(at)); }

    // ================= 늘 쓰는 앱 로그 =================
    /** files/log 의 app.log 에 2.5MB 씩 넷, 10MB 쯤을 돌려 가며 쓴다. 폰 밖으로는 문제 보고를 지나서만 나간다 */
    static final String LOG_DIR = "log", LOG_FILE = "app.log";
    /** 보고에 담는 앞 파일과 지금 파일의 끝 */
    private static final int KEPT_BEFORE_BYTES = 1 << 20, KEPT_NOW_BYTES = 2 << 20;

    /**
     * 프로세스가 뜰 때 한 번. 앞 프로세스의 logcat 이 아직 쓰고 있으면 둔다
     *
     * @param c 아무 Context (앱 폴더 files/log 에 쓴다)
     */
    public static void keepLog(Context c) {
        File dir = new File(c.getApplicationContext().getFilesDir(), LOG_DIR), pid = new File(dir, "logcat.pid");
        if (!dir.isDirectory() && !dir.mkdirs()) { Log.w(TAG, "로그 폴더를 만들지 못함"); return; }
        if (writing(pid)) return;
        try {
            // -T 1: 버퍼에 남은 앞의 줄을 다시 쓰지 않는다. 셸이 제 번호를 적고 logcat 이 된다
            new ProcessBuilder("sh", "-c", "echo $$ > \"$0\"; exec logcat -v threadtime -T 1 -f \"$1\" -r 2500 -n 3", pid.getPath(), new File(dir, LOG_FILE).getPath())
                    .redirectErrorStream(true).redirectOutput(new File("/dev/null")).start();
        } catch (IOException e) {
            Log.w(TAG, "앱 로그를 파일로 쓰지 못함", e);
        }
    }

    private static boolean writing(File pid) {
        try {
            String n = new String(java.nio.file.Files.readAllBytes(pid.toPath()), StandardCharsets.UTF_8).trim();
            return n.matches("\\d+") && new String(java.nio.file.Files.readAllBytes(new File("/proc/" + n + "/cmdline").toPath()), StandardCharsets.UTF_8).startsWith("logcat");
        } catch (IOException e) {
            return false;
        }
    }

    /** 파일로 쓴 앱 로그의 끝. 아직 없으면 빈 목록 */
    static List<String> keptLog(File files) {
        File dir = new File(files, LOG_DIR);
        List<String> out = new ArrayList<>(GuestLogs.tail(new File(dir, LOG_FILE + ".1"), KEPT_BEFORE_BYTES, LogPick::app));
        out.addAll(GuestLogs.tail(new File(dir, LOG_FILE), KEPT_NOW_BYTES, LogPick::app));
        return out;
    }

    /** 이 앱의 logcat (다른 uid 의 줄은 앱에 오지 않는다) */
    static List<String> logcat(Predicate<String> pick, String... more) {
        List<String> cmd = new ArrayList<>(List.of("logcat", "-d", "-v", "threadtime"));
        cmd.addAll(List.of(more));
        try {
            return Logcat.read(cmd, pick);
        } catch (IOException e) {
            Log.w(TAG, "logcat 을 읽지 못함", e);
            return new ArrayList<>();
        }
    }

    /**
     * 앱이 logcat 을 실행할 수 있나. {@link #keepLog} 는 셸이 뜬 것만 알고 그 안의 exec 가 실패한 것은 모른다: 그때 app.log 는 멈춘 채 남는다
     */
    private static boolean logcatRuns() {
        try {
            Logcat.read(List.of("logcat", "-d", "-t", "1"), l -> true);
            return true;
        } catch (IOException e) {
            Log.w(TAG, "logcat 을 실행하지 못함: 앱 로그가 멈춰 있을 수 있다", e);
            return false;
        }
    }

    /**
     * 우리 프로세스들이 끝난 까닭. 안드로이드가 적은 설명과 종류만 담는다.
     * 네이티브 크래시의 기록(getTraceInputStream)은 열지 않는다: 메모리의 글이 들어 있다
     */
    private static List<String> exits(Context app) {
        List<String> out = new ArrayList<>();
        for (ApplicationExitInfo i : app.getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(null, 0, 10))
            out.add(stamp(i.getTimestamp()) + " " + i.getProcessName().replace(app.getPackageName(), "") + " reason=" + i.getReason() + " status=" + i.getStatus()
                    + " importance=" + i.getImportance() + " rss=" + i.getRss() / 1024 + "MB" + (i.getDescription() == null ? "" : " " + i.getDescription()));
        return out;
    }

    /** 이 폰이 아는 이름으로 거르는 것. 문제 보고가 이것을 쓴다 */
    private static Redactor redactor(Context app) { return KnownNames.redactor(AndroidNames.sources(app), KnownNames.WAIT_MS); }

    // ================= 파일로 =================
    /** 저장한 파일 */
    public record Saved(Uri uri, String name) { }

    /**
     * 다운로드/Pocketop 에 저장한다. 공유도 이 파일의 주소를 준다. 로그가 파일로 나가는 길은 여기 하나다 (LogOutletTest)
     *
     * @param c      아무 Context
     * @param report 저장할 보고 ({@link #collect} 의 것)
     * @return 저장한 파일의 주소와 이름
     * @throws IOException 다운로드 폴더에 만들거나 쓰지 못했다
     */
    public static Saved save(Context c, Report report) throws IOException {
        ContentResolver cr = c.getContentResolver();
        String name = "pocketop-report-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".txt";
        ContentValues v = new ContentValues();
        v.put(MediaStore.Downloads.DISPLAY_NAME, name);
        v.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
        v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Pocketop");
        Uri u = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (u == null) throw new ShownFailure(Texts.get(R.string.export_no_file));
        boolean ok = false;
        try (OutputStream out = cr.openOutputStream(u)) {
            if (out == null) throw new ShownFailure(Texts.get(R.string.export_no_open));
            out.write(report.text().getBytes(StandardCharsets.UTF_8));
            ok = true;
        } finally {
            if (!ok) cr.delete(u, null, null);
        }
        return new Saved(u, name);
    }
}
