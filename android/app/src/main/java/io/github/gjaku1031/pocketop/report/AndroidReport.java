package io.github.gjaku1031.pocketop.report;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Log;

import io.github.gjaku1031.pocketop.BuildConfig;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.capability.Capabilities;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.moonlight.AndroidStreamEngine;
import io.github.gjaku1031.pocketop.moonlight.StreamPc;
import io.github.gjaku1031.pocketop.pacesetter.ActualRefreshFeed;
import io.github.gjaku1031.pocketop.pacesetter.MonitorFeed;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 이 폰에서 보고를 모으고 파일로 낸다 (#29). 뒷 스레드에서 부른다. 담는 것의 목록은 ADR-0047 */
public final class AndroidReport {
    static final String TAG = "DeckReport";
    private static final long RECENT_MS = 30 * 60_000;
    /** 문라이트의 하루치는 다섯 시간에 3MB 쯤이다. 열 시간 치를 본다 */
    private static final int STREAM_TAIL_BYTES = 6 << 20;

    private AndroidReport() { }

    /** @param monitor 지금 모니터의 글. 메인 스레드의 것이라 부르는 쪽이 읽어 온다 */
    public static Report collect(Context c, List<String> monitor) {
        Context app = c.getApplicationContext();
        File files = app.getFilesDir(), home = home();
        List<GuestLogs.Extension> ext = GuestLogs.extensions(home);
        List<String> extensions = new ArrayList<>();
        for (GuestLogs.Extension e : ext) extensions.add(e.id() + " " + e.version() + " " + e.state());

        List<Report.Section> s = new ArrayList<>();
        List<String> crash = exits(app);
        crash.addAll(logcat(LogPick::crash, "-b", "crash"));
        s.add(new Report.Section(Texts.get(R.string.report_crash), crash));
        s.add(new Report.Section(Texts.get(R.string.report_monitor), monitor));
        s.add(new Report.Section(Texts.get(R.string.report_settings), Report.settings(app.getSharedPreferences("deck", Context.MODE_PRIVATE).getAll())));
        s.add(new Report.Section(Texts.get(R.string.report_extensions), extensions));
        s.add(new Report.Section(Texts.get(R.string.report_app_log), logcat(LogPick::app, "-T", stamp(System.currentTimeMillis() - RECENT_MS))));
        List<String> stream = new ArrayList<>();
        for (File f : AndroidStreamEngine.recentLogs(files)) stream.addAll(GuestLogs.tail(f, STREAM_TAIL_BYTES, LogPick::stream));
        s.add(new Report.Section(Texts.get(R.string.report_stream_log), stream));
        s.add(new Report.Section(Texts.get(R.string.report_install_log), GuestLogs.install(files)));
        s.add(new Report.Section(Texts.get(R.string.report_desktop_log), GuestLogs.desktop(files)));
        s.add(new Report.Section(Texts.get(R.string.report_compositor_log), GuestLogs.compositor(files)));
        s.add(new Report.Section(Texts.get(R.string.report_extension_log), GuestLogs.scripts(home, ext)));
        List<String> deep = DeepDiagnosis.of(app).collected();
        if (!deep.isEmpty()) s.add(new Report.Section(Texts.get(R.string.report_deep), deep));
        // 판 번호는 여섯 자리라 그냥 적으면 페어링 코드로 보고 지운다
        String head = "Pocketop " + BuildConfig.VERSION_NAME + " (build-" + BuildConfig.VERSION_CODE + ", " + BuildConfig.BUILD_TYPE + ")\n" + Capabilities.of(app).report();
        return Report.of(head, s, redactor(app));
    }

    /** {@link #collect} 에 넘길 지금 모니터의 글. 메인 스레드에서 */
    public static List<String> monitor(Context c) { return List.of(MonitorFeed.of(c).monitor().describe(), ActualRefreshFeed.of(c).describe()); }

    static File home() { return new File(LinuxRuntime.root(), "home/" + LinuxRuntime.USER); }

    /** logcat 이 받는 시각 */
    static String stamp(long at) { return new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date(at)); }

    /** 이 앱의 logcat (다른 uid 의 줄은 앱에 오지 않는다) */
    static List<String> logcat(Predicate<String> pick, String... more) {
        List<String> cmd = new ArrayList<>(List.of("logcat", "-d", "-v", "threadtime")), out = new ArrayList<>();
        cmd.addAll(List.of(more));
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                for (String l; (l = r.readLine()) != null; ) if (pick.test(l)) out.add(l);
            }
        } catch (IOException e) {
            Log.w(TAG, "logcat 을 읽지 못함", e);
        }
        return out;
    }

    /**
     * 우리 프로세스들이 끝난 까닭. 안드로이드가 적은 설명과 종류만 담는다.
     * 네이티브 크래시의 기록(getTraceInputStream)에는 메모리의 글이 들어 있다. 스택만 꺼내는 일은 {@link Tombstone} 이 한다
     */
    private static List<String> exits(Context app) {
        List<String> out = new ArrayList<>();
        for (ApplicationExitInfo i : app.getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(null, 0, 10))
            out.add(stamp(i.getTimestamp()) + " " + i.getProcessName().replace(app.getPackageName(), "") + " reason=" + i.getReason() + " status=" + i.getStatus()
                    + " importance=" + i.getImportance() + " rss=" + i.getRss() / 1024 + "MB" + (i.getDescription() == null ? "" : " " + i.getDescription()));
        return out;
    }

    // ================= 이 폰이 아는 개인 값 =================
    private static final Pattern SSH_VALUE = Pattern.compile("(?i)^\\s*(?:host|hostname|user|proxyjump)\\s*[= ]\\s*(.+)$");

    static Redactor redactor(Context app) {
        Collection<String> known = new ArrayList<>();
        ContentResolver cr = app.getContentResolver();
        known.add(Settings.Global.getString(cr, Settings.Global.DEVICE_NAME));
        known.add(bluetoothName(cr));
        // 사람이 이름을 바꾸지 않은 폰은 이름이 모델 번호다: 보고에는 모델이 있어야 한다
        known.removeIf(Build.MODEL::equals);
        SharedPreferences moon = app.getSharedPreferences("moonlight", Context.MODE_PRIVATE);
        List<StreamPc> pcs = new ArrayList<>(StreamPc.decodeList(moon.getString("pcs", "[]")));
        StreamPc one = StreamPc.fromJson(moon.getString("pc", "{}"));
        if (one != null) pcs.add(one);
        for (StreamPc pc : pcs) {
            known.add(pc.name);
            for (StreamPc.Endpoint e : pc.routes()) known.add(e.address);
        }
        for (String l : GuestLogs.tail(new File(home(), ".ssh/config"), 256 << 10, l -> true)) {
            Matcher m = SSH_VALUE.matcher(l);
            if (m.matches()) for (String w : m.group(1).split("[\\s,\"]+")) if (!w.matches(".*[*?!].*")) known.add(w);
        }
        known.addAll(GuestLogs.tail(new File(LinuxRuntime.root(), "etc/hostname"), 256, l -> true));
        return new Redactor(known);
    }

    private static String bluetoothName(ContentResolver cr) {
        try {
            return Settings.Secure.getString(cr, "bluetooth_name");
        } catch (SecurityException e) {
            return null;   // 안드로이드 12 부터 막힌 판이 있다
        }
    }

    // ================= 파일로 =================
    /** 저장한 파일 */
    public record Saved(Uri uri, String name) { }

    /** 다운로드/Pocketop 에 저장한다. 공유도 이 파일의 주소를 준다. 로그가 파일로 나가는 길은 여기 하나다 (LogOutletTest) */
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
