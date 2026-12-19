package io.github.gjaku1031.pocketop;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.GuestInstall;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.mcp.Call;
import io.github.gjaku1031.pocketop.mcp.BackupCommands;
import io.github.gjaku1031.pocketop.mcp.Command;
import io.github.gjaku1031.pocketop.mcp.Commands;
import io.github.gjaku1031.pocketop.mcp.DeveloperCommands;
import io.github.gjaku1031.pocketop.mcp.FileCommands;
import io.github.gjaku1031.pocketop.mcp.GuestCommands;
import io.github.gjaku1031.pocketop.mcp.GuestPath;
import io.github.gjaku1031.pocketop.mcp.Jobs;
import io.github.gjaku1031.pocketop.mcp.LogCommands;
import io.github.gjaku1031.pocketop.mcp.McpLink;
import io.github.gjaku1031.pocketop.mcp.McpServer;
import io.github.gjaku1031.pocketop.mcp.McpSocket;
import io.github.gjaku1031.pocketop.mcp.McpStatus;
import io.github.gjaku1031.pocketop.mcp.MoonlightCommands;
import io.github.gjaku1031.pocketop.mcp.PacesetterCommands;
import io.github.gjaku1031.pocketop.mcp.Reply;
import io.github.gjaku1031.pocketop.mcp.ScreenCalls;
import io.github.gjaku1031.pocketop.mcp.SettingsCommands;
import io.github.gjaku1031.pocketop.mcp.Skills;
import io.github.gjaku1031.pocketop.mcp.UpdateCommands;
import io.github.gjaku1031.pocketop.moonlight.MoonlightStream;
import io.github.gjaku1031.pocketop.moonlight.StreamPc;
import io.github.gjaku1031.pocketop.moonlight.StreamSettings;
import io.github.gjaku1031.pocketop.notice.AndroidNotices;
import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.notice.NoticePhone;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.Outcome;
import io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.report.AndroidReport;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.terminal.TermTheme;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.update.UpdateState;
import io.github.gjaku1031.pocketop.update.Updater;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Pocketop 의 MCP 서버를 세우고 명령 코어를 Pocketop 에 잇는다 (#301·#302, ADR-0027). 메인 프로세스에 하나.
 * <pre>
 * 게스트 Claude Code ─stdio─ pocketop-mcp(다리) ─/run/pocketop/mcp.sock─ McpSocket ─ McpServer ─┐
 * 개발 VM ─adb─ 디버그 인텐트 pocketop "…" ─ DebugCommands ───────────────────────────────┴─ Commands(명령 코어) ─ 여기의 Port 들 ─ Pocketop
 * </pre>
 * {@link PocketopService} 가 뜰 때 시작한다: 화면(Activity)이 없어도 세션이 사는 동안 게스트가 부를 수 있다.
 * 명령은 뒷 스레드에서 돈다. Pocketop 의 것(세션·업데이트·문라이트·화면)은 메인 스레드 것이라 {@link #onMain} 으로 넘겨 부른다.
 * 바뀐 설정은 설정 반영 표({@link io.github.gjaku1031.pocketop.settings.SettingEffects}, #459)가 반영한다: 화면 없이 할 일과, 화면이 떠 있으면 그 화면 할 일.
 */
final class PocketopMcp {
    static final String TAG = "PocketopMcp";
    /** 메인 스레드의 답을 기다리는 상한 */
    private static final long MAIN_WAIT_SEC = 30;

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static PocketopMcp instance;

    static synchronized PocketopMcp get(Context c) {
        if (instance == null) instance = new PocketopMcp(c.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicInteger threads = new AtomicInteger();
    /** 요청·명령의 스레드: 명령은 사람의 답을 몇 분씩 기다릴 수 있어 수에 상한을 두지 않는다 (쉬는 스레드는 1분 뒤 사라진다) */
    private final ExecutorService pool = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "pocketop-mcp-" + threads.incrementAndGet());
        t.setDaemon(true);
        return t;
    });
    private final Commands commands;
    /** 예약한 일 (부른 쪽을 끝내는 명령): 답이 닿을 틈을 두고 뒷 스레드에서 */
    private final Jobs jobs;
    private final McpSocket socket;
    /** 게스트 명령 pocketop 의 소켓 (ADR-0070) */
    private final io.github.gjaku1031.pocketop.command.CommandSocket commandSocket;
    /** adb 디버그 인텐트 pocketop "…" 의 주고받기: 게스트 명령과 같은 코어·같은 등급 (debug 빌드도 개발자 옵션을 본다, 사용자 12-20) */
    private final io.github.gjaku1031.pocketop.command.Exchange adb;
    /** pocketop notify 의 쏟아짐 막기: 명령 표를 언어가 바뀌어 다시 만들어도 센 것이 남게 여기서 쥔다 */
    private final io.github.gjaku1031.pocketop.notify.Notifier notifier;
    /** 서버의 에이전트와 우분투의 Claude Code 를 잇는 게스트 프로그램 (#210): 개발자 옵션을 따른다 */
    private final McpLink link = new McpLink(new LinkPort());
    /** Pocketop 알림 (#16) 과, 명령이 사람에게 묻는 길 */
    private final Notices notices;
    private final NoticePhone phone;
    /** 설정 화면이 부르는 길 (#15) */
    final ScreenCalls screen;
    /** 지금 살아 있는 화면 (없으면 null). 메인 스레드에서만 읽고 쓴다 */
    private PocketopActivity activity;

    private PocketopMcp(Context app) {
        this.app = app;
        notices = AndroidNotices.of(app).notices;
        phone = new NoticePhone(notices);
        jobs = new Jobs(new File(app.getFilesDir(), "mcp"), work -> pool.execute(() -> {
            try { Thread.sleep(Jobs.DELAY_MS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
            work.run();
        }), why -> tell(PhoneHeadline.Toast.WARN, why));
        notifier = new io.github.gjaku1031.pocketop.notify.Notifier(new io.github.gjaku1031.pocketop.notify.AndroidPhoneNotify(app),
                new io.github.gjaku1031.pocketop.notify.NotifyFlood(android.os.SystemClock::elapsedRealtime));
        // 등급의 문: 개발자 옵션은 부를 때마다 읽는다. 입구와 빌드 종류와 상관없이 같은 스위치다 (ADR-0070, 사용자 12-20)
        commands = new Commands(this::fill, new io.github.gjaku1031.pocketop.command.Gate(from -> settings().developer()));
        adb = new io.github.gjaku1031.pocketop.command.Exchange(commands, phone, io.github.gjaku1031.pocketop.command.Entrance.ADB);
        commandSocket = new io.github.gjaku1031.pocketop.command.CommandSocket(
                new io.github.gjaku1031.pocketop.command.Exchange(commands, phone, io.github.gjaku1031.pocketop.command.Entrance.GUEST),
                new File(app.getFilesDir(), ".wayland-rt/pocketop.sock"));
        screen = new ScreenCalls(commands, phone, Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "pocketop-settings");
            t.setDaemon(true);
            return t;
        }), pool);
        McpServer server = new McpServer(commands, phone, skills(), BuildConfig.VERSION_NAME,
                text("mcp/instructions.md"),
                pool, (s, t) -> Log.w(TAG, s, t));
        socket = new McpSocket(server, new File(app.getFilesDir(), ".wayland-rt/mcp.sock"),
                // 확장 엔진을 없앴다 (ADR-0069 결정 3: 누가 보냈는지 가리지 않는다). 옛 폰에 남은 확장 감싸개가 연 터미널도 막지 않는다:
                // 감싸개가 아직 POCKETOP_EXT_ID 를 넘겨도 막을 확장이 없다
                by -> true);
    }

    // ================= 새 버전 묻기 (#28) =================
    /** 세션이 시작되면 하나 ({@link #start}). 메인 스레드 */
    private io.github.gjaku1031.pocketop.update.UpdateOffer offer;

    /** {@link PocketopActivity#monitorOpen}. 화면이 없으면 컴포지터도 놓아 열린 것이 없다. 메인 스레드 */
    private boolean monitorOpen() { return activity != null && activity.monitorOpen(); }

    /** 종료 타일이 깔 업데이트가 받아져 있다. 메인 스레드 */
    boolean updateAtQuit() { return offer != null && offer.readyAtQuit(); }

    private void offerUpdates() {
        if (offer != null) return;
        offer = new io.github.gjaku1031.pocketop.update.UpdateOffer(Updater.get(app), new io.github.gjaku1031.pocketop.update.UpdateOffer.Port() {
            @Override public boolean monitorOpen() { return PocketopMcp.this.monitorOpen(); }
            @Override public void ask(PocketopRequest r, Consumer<Outcome> answer) { PocketopMcp.this.ask(r, answer); }
            @Override public void withdraw(String key) { notices.withdraw(key); }
            @Override public void failed(String text) { if (activity != null) activity.toast(PhoneHeadline.Toast.WARN, text); }
        });
        new io.github.gjaku1031.pocketop.update.TokenOffer(Updater.get(app), this::ask);   // Updater 가 쥔다
    }

    /** 알림에 세우고 답은 메인 스레드로 */
    private void ask(PocketopRequest r, Consumer<Outcome> answer) { notices.post(r, a -> main.post(() -> answer.accept(a.outcome()))); }

    /** 앱의 모든 명령 ({@link io.github.gjaku1031.pocketop.command.CommandCatalog}): 여기서는 포트의 구현만 넣는다 */
    private void fill(Commands commands) {
        io.github.gjaku1031.pocketop.command.CommandCatalog.fill(commands, new io.github.gjaku1031.pocketop.command.CommandCatalog.Ports(
                this::status, new SettingsPort(), new LogPort(), new FilePort(), new UpdatePort(), new GuestPort(), facts,
                ((PocketopApp) app).backups(), this::restartPocketop, jobs, new MoonlightPort(), new PacesetterPort(),
                new DeveloperCommands.Port() {
                    @Override public void set(boolean on) { developer(on); }
                    @Override public boolean on() { return settings().developer(); }
                },
                notifier));
    }

    private boolean linkStarted;

    /**
     * 소켓을 연다. 여러 번 불러도 된다. 우분투의 Claude Code 에는 개발자 옵션을 켜면 /usr/local/bin/pocketop-mcp 가 stdio 서버로 들어간다
     * ({@link McpLink}). 사람이 손으로 넣어도 된다
     */
    void start() {
        main.post(this::offerUpdates);
        socket.start();
        commandSocket.start();
        synchronized (this) {
            if (!linkStarted) link.start("pocketop-mcp-link");
            linkStarted = true;
        }
        serverAgentsChanged();
    }

    /** 앞 프로세스가 남긴 일. 앱이 뜰 때 한 번, 뒷 스레드에서. 이어서 할 우분투 일이 있으면 돌아올 때는 이미 시작돼 있다 */
    void resumeCut() {
        // 지난 프로세스가 예약한 일의 끝 (업데이트 설치·가져오기는 Pocketop 을 다시 띄운다): 폰 머리줄과 pocketop_status 에
        String done = jobs.load(BuildConfig.VERSION_CODE);
        if (done != null) announceLater(done);
        // 앞 프로세스가 하다 죽은 우분투 일 (#17): 설치는 이어서 하고, 백업과 아직 바꾸기 전이던 다시 설치는 안 됐다고 알린다
        if (io.github.gjaku1031.pocketop.guest.LastBackup.interrupted(app)) ((PocketopApp) app).backups().interrupted();
        String cut = GuestInstall.get(app).resume();
        if (cut != null) announceLater(cut);
        // 앱을 올린 뒤 깔린 데스크톱의 GPU 드라이버가 옛 판이면 그것만 받아 갈아 끼운다 (메인 결정 12-20)
        GuestInstall.get(app).driverCheck();
        // 앞 판에서 켠 Wine 에 새 판의 몫(감싸개·FEX·글꼴)을 마저 깐다 (메인 결정 12-20, ADR-0071)
        GuestInstall.get(app).wineFinishCheck();
    }

    /** 예약했거나 도는 일의 제목 (#301 {@link Jobs#running}), 없으면 null. 종료 타일이 그동안 끄지 않는다 (#496) */
    String runningJob() { return jobs.running(); }

    /** 지금 화면의 머리줄에 알린다. 화면이 없으면 버린다. 아무 스레드에서나 */
    void tell(PhoneHeadline.Toast kind, String text) { main.post(() -> { if (activity != null) activity.toast(kind, text); }); }

    /** 종료 타일과 같은 길로 끈다 (메인 스레드). 화면이 없으면 끌 길이 없어 그대로 둔다 */
    void quitPocketop() { if (activity != null) activity.quitPocketop(true); }

    /** 화면이 세션에 붙었다 (메인 스레드) */
    void attach(PocketopActivity a) {
        activity = a;
        announce();
    }

    void detach(PocketopActivity a) { if (activity == a) activity = null; }

    /**
     * 지난 프로세스가 끝냈거나 하다 만 일이 다시 뜬 Pocketop 에 남긴 알림 ({@link Jobs#load}, #480 U3: '백업을 가져왔어요'). 화면이 붙으면 머리줄에 한 번.
     * 메인 스레드에서만
     */
    private String announce;

    private void announceLater(String text) { main.post(() -> { announce = text; announce(); }); }

    private void announce() {
        if (announce == null || activity == null) return;
        activity.toast(PhoneHeadline.Toast.INFO, announce);
        announce = null;
    }

    // ================= 디버그 인텐트 =================

    /**
     * 디버그 인텐트 {@code pocketop "<명령> <인자…>"} (docs/DEBUGGING.md): 게스트 명령 {@code pocketop} 과 같은 코어·같은 등급을 adb 로 ({@code command.Exchange}).
     * 뒷 스레드에서 돌고 끝나면 답 한 줄. 위험한 명령은 여기서도 폰 모달의 '허용' 을 거친다 (PocketopActivity 는 exported 라 폰의 다른 앱도 이 인텐트를 보낼 수 있다)
     */
    @NotShown("디버그 인텐트의 답")
    void debug(String line, Consumer<String> answer) {
        List<String> argv = Commands.words(line.trim().isEmpty() ? "help" : line.trim());
        pool.execute(() -> {
            io.github.gjaku1031.pocketop.command.Exchange.Result res = adb.run(argv,
                    text -> Log.i(PocketopActivity.TAG, "pocketop " + argv.get(0) + " 진행: " + text));
            Reply r = res.reply();
            String name = res.command() == null ? argv.get(0) : res.command();
            // 여러 줄 답은 줄마다 남긴다 (logcat 한 줄은 4KB 에서 잘린다). 답 줄(→)은 첫 줄
            String[] lines = r.text.split("\n");
            for (int i = 1; i < lines.length; i++) Log.i(PocketopActivity.TAG, "pocketop " + name + " | " + lines[i]);
            String first = (r.error ? "실패: " : "") + lines[0];
            answer.accept(first + (r.error ? " (끝 " + r.exit.code + ")" : "") + (lines.length > 1 ? " (이어지는 " + (lines.length - 1) + "줄은 'pocketop " + name + " |' 줄)" : ""));
        });
    }

    // ================= 도우미 =================

    /** 메인 스레드에서 돌리고 답을 기다린다 */
    private <T> T onMain(Callable<T> c) {
        try {
            if (Looper.myLooper() == Looper.getMainLooper()) return c.call();
            FutureTask<T> f = new FutureTask<>(c);
            main.post(f);
            return f.get(MAIN_WAIT_SEC, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("메인 스레드를 기다리다 멈춤", e);
        } catch (Exception e) {
            throw new IllegalStateException("메인 스레드의 일이 실패", e);
        }
    }

    private void onMainRun(Runnable r) { onMain(() -> { r.run(); return null; }); }

    private PocketopSettings settings() { return new PocketopSettings(app); }

    /** assets 의 작은 파일 하나를 통째로 (스킬·안내문·Pocketop 도구) */
    private static byte[] readAll(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int k; (k = in.read(buf)) > 0; ) out.write(buf, 0, k);
        return out.toByteArray();
    }

    /** 게스트 경로의 폰 쪽 파일 */
    static File guestFile(String guestPath) {
        return GuestPath.host(LinuxRuntime.root(), "/home/" + LinuxRuntime.USER, new File("/storage/emulated/0"), guestPath);
    }

    /** Pocketop 을 내렸다 다시 띄운다 (가져온 설정·우분투로 새로 시작). 종료하면서 한 복원이 아니면 돌아오지 않는다 */
    private void restartPocketop() {
        if (QuitLater.of(app).instead()) return;
        RestartActivity.restart(app);
    }


    private Session session() { return Session.get(app); }

    private String text(String asset) {
        try (InputStream in = app.getAssets().open(asset)) {
            return new String(readAll(in), StandardCharsets.UTF_8);
        } catch (IOException e) {
            Log.w(TAG, "assets/" + asset + " 을 읽지 못함", e);
            return "";
        }
    }

    /** APK 의 assets/mcp-skills/<이름>/ 폴더들 (한 단계 아래 폴더까지) */
    private Skills skills() {
        Skills out = new Skills();
        try {
            String[] names = app.getAssets().list("mcp-skills");
            if (names == null) return out;
            for (String name : names) {
                Map<String, byte[]> files = new LinkedHashMap<>();
                collect("mcp-skills/" + name, "", files);
                if (files.containsKey("SKILL.md")) out.add(name, files);
            }
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "스킬을 읽지 못함 (사용법은 서버 안내문·도구 설명으로만 나간다)", e);
        }
        return out;
    }

    private void collect(String dir, String rel, Map<String, byte[]> files) throws IOException {
        String[] names = app.getAssets().list(dir);
        if (names == null) return;
        for (String n : names) {
            String path = dir + "/" + n;
            String[] sub = app.getAssets().list(path);
            if (sub != null && sub.length > 0) { collect(path, rel + n + "/", files); continue; }
            try (InputStream in = app.getAssets().open(path)) { files.put(rel + n, readAll(in)); }
        }
    }

    /** pocketop_status 의 글 */
    private String status() {
        String ubuntu = GuestInstall.get(app).debug("status");
        return onMain(() -> {
            StringBuilder sb = new StringBuilder();
            sb.append("Pocketop ").append(BuildConfig.VERSION_NAME).append(" (").append(BuildConfig.VERSION_CODE).append(", ").append(BuildConfig.BUILD_TYPE).append(")\n");
            Session s = session();
            sb.append(Texts.get(R.string.pocketop_monitor_app, s.monitorApp().id == null ? Texts.get(R.string.pocketop_none) : s.monitorApp().id)).append(activity == null ? " " + Texts.get(R.string.pocketop_screen_closed) : "").append('\n');
            sb.append(Texts.get(R.string.pocketop_ubuntu, ubuntu)).append('\n');
            sb.append(Texts.get(R.string.pocketop_update, Updater.get(app).line())).append('\n');
            MonitorPacesetter p = MonitorPacesetter.of(app);
            sb.append(Texts.get(R.string.pace_line, p.status().sub())).append(p.detail().isEmpty() ? "" : " — " + p.detail()).append('\n');
            sb.append(Texts.get(R.string.pocketop_moonlight, s.moonlight().status())).append('\n');
            String w = McpStatus.waiting(), j = McpStatus.lastJob();
            sb.append(Texts.get(R.string.pocketop_waiting, w == null ? Texts.get(R.string.pocketop_none) : w)).append('\n');
            sb.append(Texts.get(R.string.pocketop_last_job, j == null ? Texts.get(R.string.pocketop_none) : j));
            return sb.toString();
        });
    }

    // ================= 설정 =================
    private final class SettingsPort implements SettingsCommands.Port {
        private SharedPreferences prefs() { return app.getSharedPreferences("pocketop", Context.MODE_PRIVATE); }

        @Override public Object stored(String key) { return prefs().getAll().get(key); }

        @android.annotation.SuppressLint("ApplySharedPref")   // 바로 뒤에 화면이 이 값을 다시 읽는다
        @Override public void store(String key, Object value) {
            SharedPreferences.Editor e = prefs().edit();
            if (value == null) e.remove(key);
            else if (value instanceof Integer) e.putInt(key, (Integer) value);
            else if (value instanceof Float) e.putFloat(key, (Float) value);
            else e.putString(key, String.valueOf(value));
            e.commit();
        }

        @Override public void applied(String key) {
            // 설정 반영 표 (#459): 화면 없이 할 일과, 화면이 떠 있으면 그 화면 할 일. 화면이 없으면 화면 할 일은 다음 화면이 설정을 읽으며 반영한다
            onMainRun(() -> io.github.gjaku1031.pocketop.settings.SettingEffects.of(app).changed(key));
        }

        @Override public String unsupported(String key) { return io.github.gjaku1031.pocketop.capability.Capabilities.of(app).unsupported(key); }
        @Override public boolean hasUserFont() { return new File(app.getFilesDir(), "font.ttf").exists(); }
        @Override public List<TermTheme> importedThemes() { return settings().importedThemes(); }
    }

    @android.annotation.SuppressLint("ApplySharedPref")   // 바로 뒤에 화면이 이 값을 다시 읽는다
    private void developer(boolean on) {
        android.content.SharedPreferences.Editor e = app.getSharedPreferences("pocketop", Context.MODE_PRIVATE).edit().putBoolean(PocketopSettings.DEVELOPER, on);
        e.commit();
        serverAgentsChanged();   // 서버의 에이전트도 따라 열고 닫는다 (#210): 끄면 바로 끊는다, 메인 스레드를 기다리지 않는다
        onMainRun(() -> io.github.gjaku1031.pocketop.settings.SettingEffects.of(app).changed(PocketopSettings.DEVELOPER));
    }

    /**
     * 개발자 옵션이 바뀌었다 (#210): 서버의 에이전트도 따라 쓴다. 끄면 서버의 연결을 그 자리에서 끊고,
     * 통로와 우분투·서버의 Claude Code 설정에 넣은 것은 {@link McpLink} 가 뺀다
     */
    void serverAgentsChanged() {
        boolean on = settings().serverAgents();
        socket.servers(on);
        link.set(on);
    }

    /** {@link McpLink} 의 폰 쪽: 게스트의 pocketop-mcp-link 를 띄우고 그 출력은 앱 로그로 */
    private static final class LinkPort implements McpLink.Port {
        private static final String LINK_TAG = "PocketopMcpLink";
        private static final String PROGRAM = "/usr/local/bin/pocketop-mcp-link";
        /** off 는 닿지 않는 서버마다 20초까지 기다린다 */
        private static final long OFF_MAX_S = 180;

        @Override public boolean ready() { return LinuxRuntime.available() && LinuxRuntime.prepared(); }

        @Override public McpLink.Running start() throws IOException {
            Process p = launch("run");
            Log.i(LINK_TAG, "띄움");
            return new McpLink.Running() {
                @Override public boolean alive() { return p.isAlive(); }
                @Override public void stop() {
                    p.destroy();   // SIGTERM: 통로를 닫고 끝낸다
                    try {
                        if (!p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        p.destroyForcibly();
                    }
                }
            };
        }

        @Override public boolean off() {
            try {
                Process p = launch("off");
                if (!p.waitFor(OFF_MAX_S, java.util.concurrent.TimeUnit.SECONDS)) {
                    p.destroyForcibly();
                    Log.w(LINK_TAG, "off 가 " + OFF_MAX_S + "초 안에 끝나지 않음");
                    return false;
                }
                return p.exitValue() == 0;
            } catch (IOException e) {
                Log.w(LINK_TAG, "off 를 띄우지 못함", e);
                return false;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }

        @Override public long now() { return android.os.SystemClock.elapsedRealtime(); }

        private static Process launch(String what) throws IOException {
            Process p = LinuxRuntime.process("/usr/bin/python3", PROGRAM, what).redirectErrorStream(true).redirectInput(new File("/dev/null")).start();
            Thread t = new Thread(() -> {
                try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    for (String line; (line = in.readLine()) != null; ) Log.i(LINK_TAG, line);
                } catch (IOException e) {
                    Log.i(LINK_TAG, "출력을 다 읽지 못함 (" + what + " 가 끝남)");
                }
            }, "pocketop-mcp-link-" + what);
            t.setDaemon(true);
            t.start();
            return p;
        }
    }

    // ================= 파일로 주고받는 설정 =================
    private final class FilePort implements FileCommands.Port {
        @Override public byte[] read(String guestPath, int max) throws IOException {
            File f = guestFile(guestPath);
            if (!f.isFile()) throw new ShownFailure(Texts.get(R.string.pocketop_file_missing, guestPath));
            if (f.length() > max) throw new ShownFailure(Texts.get(R.string.pocketop_file_big, guestPath, f.length() / 1024, max / 1024));
            return java.nio.file.Files.readAllBytes(f.toPath());
        }

        @Override public byte[] readPicked(String picked, int max) throws IOException {
            // 크기를 알려 주지 않는 파일 창도 있다: 상한까지만 읽어 보고 판단한다
            try (InputStream in = app.getContentResolver().openInputStream(android.net.Uri.parse(picked))) {
                if (in == null) throw new IOException("고른 파일을 열지 못함");
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int k; (k = in.read(buf)) > 0; ) {
                    out.write(buf, 0, k);
                    if (out.size() > max) throw new ShownFailure(Texts.get(R.string.pocketop_picked_big, pickedName(picked), max >> 20));
                }
                return out.toByteArray();
            }
        }

        @Override public String pickedName(String picked) { return facts.fileName(picked); }

        @Override public void write(String guestPath, byte[] data) throws IOException {
            File f = guestFile(guestPath);
            File dir = f.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new ShownFailure(Texts.get(R.string.pocketop_folder_failed, guestPath));
            java.nio.file.Files.write(f.toPath(), data);
        }

        @Override public String exportSettings() { return io.github.gjaku1031.pocketop.settings.SettingsTransfer.export(app); }

        @Override public String importSettings(String text, boolean keepWirelessOff) throws IOException {
            io.github.gjaku1031.pocketop.settings.SettingsTransfer.Plan p = io.github.gjaku1031.pocketop.settings.SettingsTransfer.plan(app, text);
            // 무선 디버깅 켜기는 명령으로 두지 않는다 (command.NotCommands): 파일에 켬이 있거나 키가 없어 기본값(켬)으로 돌아가도 끈 채 둔다.
            // 파일에 pocketop 저장소가 없으면 apply 가 그 저장소를 건드리지 않는다
            Map<String, Object> mine = p.checked.accepted.get("pocketop");
            if (keepWirelessOff && mine != null && !PocketopSettings.wirelessUse(app)) mine.put(PocketopSettings.WIRELESS_USE, "off");
            io.github.gjaku1031.pocketop.settings.SettingsTransfer.apply(app, p);
            List<String> bad = p.checked.rejected;
            Log.i(TAG, "설정 가져옴: " + p.checked.accepted.keySet() + ", 버림 " + bad);
            return Texts.get(R.string.pocketop_settings_imported, String.join("·", p.checked.accepted.keySet()))
                    + (bad.isEmpty() ? "" : " " + Texts.get(R.string.pocketop_settings_skipped, bad.size(), String.join(", ", bad.subList(0, Math.min(8, bad.size()))) + (bad.size() > 8 ? " …" : "")));
        }

        @Override public void restartPocketop() { PocketopMcp.this.restartPocketop(); }

        @Override public void installFont(byte[] font) throws IOException {
            File tmp = new File(app.getFilesDir(), "font.ttf.new"), to = new File(app.getFilesDir(), "font.ttf");
            java.nio.file.Files.write(tmp.toPath(), font);
            if (io.github.gjaku1031.pocketop.ui.Fonts.userTerminal(tmp) == null) {
                tmp.delete();
                throw new ShownFailure(Texts.get(R.string.pocketop_font_unreadable));
            }
            if (!tmp.renameTo(to)) throw new ShownFailure(Texts.get(R.string.pocketop_font_not_saved));
            SettingsPort sp = new SettingsPort();
            sp.store(PocketopSettings.TERM_FONT, "file");
            sp.applied(PocketopSettings.TERM_FONT);
        }

        @Override public String addTheme(String name, String text) throws IOException {
            PocketopSettings st = settings();
            List<TermTheme> ts = new ArrayList<>(st.importedThemes());
            String n = name.isEmpty() ? TermTheme.freeName(Texts.get(R.string.pocketop_theme_name), ts) : name;
            for (TermTheme b : TermTheme.BUILT_IN) if (b.name.equals(n) || b.label().equals(n)) throw new ShownFailure(Texts.get(R.string.pocketop_theme_taken, n));
            TermTheme t = TermTheme.parse(n, text);
            if (t == null) throw new ShownFailure(Texts.get(R.string.pocketop_theme_unreadable));
            ts.removeIf(x -> x.name.equals(n));   // 같은 이름으로 다시 가져오면 바꾼다
            ts.add(t);
            st.setImportedThemes(ts);
            st.setTermTheme(t.name);
            new SettingsPort().applied(PocketopSettings.TERM_THEME);
            return t.name;
        }
    }

    // ================= 로그 =================
    private final class LogPort implements LogCommands.Port {
        /** 파일마다 끝에서 이만큼만 읽는다 */
        private static final int TAIL = 512 << 10;

        @Override public List<String> logcat(String tag) throws IOException {
            // logcat 은 앱에 제 uid 의 줄만 보인다 (메인·:wayland 두 프로세스)
            Process p = new ProcessBuilder("logcat", "-d", "-v", "time", "-t", "4000").redirectErrorStream(true).start();
            Pattern pat = tag == null ? null : Pattern.compile("[VDIWEF]/(" + tag + ")\\b");
            List<String> out = new ArrayList<>();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = r.readLine()) != null; ) {
                    if (pat != null ? !pat.matcher(line).find() : line.contains("ViewPostIme")) continue;
                    out.add(LogRedact.redact(line));
                }
            }
            return out;
        }

        @Override public List<String> file(String path) throws IOException {
            File f = new File(app.getFilesDir(), path);
            if (!path.endsWith("/")) return tail(f);
            File[] days = f.listFiles((d, n) -> n.endsWith(".log"));
            if (days == null || days.length == 0) return null;
            java.util.Arrays.sort(days);
            List<String> out = new ArrayList<>();
            for (int i = Math.max(0, days.length - 2); i < days.length; i++) {
                List<String> lines = tail(days[i]);
                if (lines != null) out.addAll(lines);
            }
            return out;
        }

        private List<String> tail(File f) throws IOException {
            if (!f.isFile()) return null;
            try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
                long start = Math.max(0, r.length() - TAIL);
                byte[] b = new byte[(int) (r.length() - start)];
                r.seek(start);
                r.readFully(b);
                List<String> out = new ArrayList<>();
                String[] lines = new String(b, StandardCharsets.UTF_8).split("\n", -1);
                // 중간부터 읽었으면 첫 줄은 잘린 줄이다
                for (int i = start > 0 ? 1 : 0; i < lines.length; i++) if (!lines[i].isEmpty()) out.add(LogRedact.redact(lines[i]));
                return out;
            }
        }

        @Override public String export() throws IOException {
            List<String> monitor = onMain(() -> AndroidReport.monitor(app));
            return Texts.get(R.string.export_where, AndroidReport.save(app, AndroidReport.collect(app, monitor)).name());
        }
    }

    // ================= 업데이트 =================
    private final class UpdatePort implements UpdateCommands.Port {
        private Updater up() { return Updater.get(app); }

        @Override public String status() {
            return onMain(() -> {
                Updater u = up();
                Long days = u.tokenDaysLeft();
                return Texts.get(R.string.pocketop_update_installed, u.installedCode(), BuildConfig.VERSION_NAME) + "\n"
                        + Texts.get(R.string.pocketop_update_state, u.line()) + "\n"
                        + Texts.get(R.string.pocketop_update_token, !u.hasToken() ? Texts.get(R.string.pocketop_token_no) : u.tokenUnneeded() ? Texts.get(R.string.pocketop_token_unneeded) : days == null ? Texts.get(R.string.pocketop_token_yes) : Texts.get(R.string.pocketop_token_days, days));
            });
        }

        @Override public String check() throws InterruptedException {
            CountDownLatch done = new CountDownLatch(1);
            Runnable[] obs = new Runnable[1];
            onMainRun(() -> {
                Updater u = up();
                obs[0] = () -> { if (u.state().phase != UpdateState.Phase.CHECKING) done.countDown(); };
                u.addObserver(obs[0]);
                if (offer != null) offer.wanted();
                u.check();
                // 받는 중·설치 중이면 확인을 건너뛴다: 기다릴 것이 없다
                if (u.state().phase != UpdateState.Phase.CHECKING) done.countDown();
            });
            boolean finished = done.await(60, TimeUnit.SECONDS);
            onMainRun(() -> up().removeObserver(obs[0]));
            return finished ? status() : Texts.get(R.string.pocketop_check_slow, status());
        }

        @Override public String phase() { return onMain(() -> up().state().phase.name().toLowerCase(Locale.ROOT)); }
        @Override public int percent() { return onMain(() -> up().state().percent); }
        @Override public int newVersion() { return onMain(() -> up().state().release == null ? 0 : up().state().release.versionCode); }
        @Override public void download() { onMainRun(() -> up().download(() -> { })); }
        @Override public void install() { onMainRun(() -> up().install()); }

        private static final String ASK_INSTALL = "update-install";

        @Override public void askInstall(int version) {
            String text = Texts.get(R.string.notice_install_text);
            if (onMain(PocketopMcp.this::monitorOpen)) text += "\n\n" + Texts.get(R.string.update_closes_programs);
            notices.post(PocketopRequest.act(ASK_INSTALL, Texts.get(R.string.notice_install_title, version), text,
                    Texts.get(R.string.notice_install_yes)), a -> { if (a.outcome() == Outcome.ALLOWED) main.post(() -> up().reopenInstall(app)); });
        }

        @Override public void installOver() { notices.withdraw(ASK_INSTALL); }

        @Override public boolean hasToken() { return onMain(() -> up().hasToken()); }

        @Override public void saveToken(char[] token) throws IOException, InterruptedException {
            CountDownLatch done = new CountDownLatch(1);
            boolean[] ok = {false};
            // Updater 가 글자열로 받는다: 여기서만 잠깐 글자열이 되고 로그·답에는 쓰지 않는다
            String t = new String(token);
            onMainRun(() -> up().setToken(t, () -> { ok[0] = true; done.countDown(); }, done::countDown));
            if (!done.await(30, TimeUnit.SECONDS) || !ok[0]) throw new ShownFailure(Texts.get(R.string.pocketop_token_not_saved));
        }

        @Override public void clearToken() { onMainRun(() -> up().clearToken()); }
    }

    // ================= 우분투 =================
    private final io.github.gjaku1031.pocketop.mcp.UbuntuFacts facts = new io.github.gjaku1031.pocketop.mcp.UbuntuFacts() {
        @Override public String lastBackup() {
            return io.github.gjaku1031.pocketop.guest.LastBackup.text(io.github.gjaku1031.pocketop.guest.LastBackup.at(app), System.currentTimeMillis(), java.time.ZoneId.systemDefault());
        }
        @Override public boolean monitorOpen() { return onMain(PocketopMcp.this::monitorOpen); }
        @Override public String fileName(String picked) { return io.github.gjaku1031.pocketop.guest.Backup.displayName(app, android.net.Uri.parse(picked)); }
    };

    private final class GuestPort implements GuestCommands.Port {
        private GuestInstall gi() { return GuestInstall.get(app); }

        @Override public String status() { return gi().debug("status"); }

        private boolean start(GuestInstall.Job j) {
            if (!LinuxRuntime.available()) return false;
            return gi().start(j, false);
        }

        @Override public boolean startRefresh() { return start(GuestInstall.Job.REFRESH); }
        @Override public boolean startDesktop() { return start(GuestInstall.Job.DESKTOP); }
        @Override public boolean startDesktopRemove() { return start(GuestInstall.Job.DESKTOP_REMOVE); }
        @Override public boolean startWine() { return start(GuestInstall.Job.WINE); }
        @Override public boolean startWineRemove() { return start(GuestInstall.Job.WINE_REMOVE); }
        @Override public boolean hasWine() { return io.github.gjaku1031.pocketop.guest.GuestState.read().wine; }
        @Override public void closeDesktop() { onMainRun(() -> { Session s = Session.ifMade(); if (s != null) s.apps().hold(R.string.notice_changing_ubuntu, null); }); }
        @Override public void reopenDesktop() { onMainRun(() -> { Session s = Session.ifMade(); if (s != null) s.apps().release(R.string.notice_changing_ubuntu); }); }
        @Override public String busy() {
            return io.github.gjaku1031.pocketop.guest.GuestWork.PROCESS.now();
        }
        @Override public boolean installed() { return LinuxRuntime.available(); }
        @Override public boolean replaces() { return gi().replaces(); }
        @Override public boolean stopReplace() { return gi().cancelReplace(); }
        @Override public boolean hasDesktop() { return io.github.gjaku1031.pocketop.guest.GuestState.read().desktopUsable(); }
        @Override public boolean desktopRemovable() { return io.github.gjaku1031.pocketop.guest.GuestState.read().desktopRemovable; }
        @Override public String size() { return io.github.gjaku1031.pocketop.guest.GuestSize.measure(LinuxRuntime.root(), gi().freeBytes()).text(); }
        @Override public boolean running() { return gi().running(); }
        @Override public String step() { return gi().progress(); }

        @Override public String error() { return gi().error(); }

        @Override public String startReplace(boolean keepHome) {
            // 쓰던 rootfs 를 갈아 끼우기 전에 게스트 프로그램(데스크탑·로컬 셸)을 멈추는 것은 화면이 단 GuestUsers 다
            if (onMain(() -> activity == null)) return Texts.get(R.string.backup_needs_screen);   // 우분투 교체도 데스크탑을 끄는 길이 화면에 있다 (백업과 같은 글)
            return gi().start(GuestInstall.Job.BASE, keepHome) ? null : Texts.get(R.string.ubuntu_busy, status());
        }

        @Override public String logTail(int lines) {
            List<String> all = gi().logLines();
            return String.join("\n", all.subList(Math.max(0, all.size() - lines), all.size()));
        }
    }

    // ================= 기준 화면 =================
    private final class PacesetterPort implements PacesetterCommands.Port {
        private MonitorPacesetter pace() { return MonitorPacesetter.of(app); }

        @Override public String status() {
            return onMain(() -> {
                MonitorPacesetter p = pace();
                PacesetterStatus s = p.status();
                return Texts.get(R.string.pace_line, s.sub()) + (p.on() ? "" : " " + Texts.get(R.string.pace_setting_off)) + "\n" + s.message()
                        + (p.detail().isEmpty() ? "" : "\n" + p.detail())
                        + (p.missesMonitor() ? "\n" + Texts.get(R.string.pace_not_monitor) : "");
            });
        }

        @Override public void apply() { onMainRun(() -> pace().apply(io.github.gjaku1031.pocketop.text.ShownText.of(R.string.pacer_why_mcp))); }

        @Override public boolean busy() {
            return onMain(() -> {
                PacesetterStatus s = pace().status();
                return s == PacesetterStatus.WORKING || s == PacesetterStatus.INSTALLING || s == PacesetterStatus.PAIRING;
            });
        }

        @Override public String startPairing() {
            return onMain(() -> {
                MonitorPacesetter p = pace();
                p.startPairing();
                PacesetterStatus s = p.status();
                // 시작됐으면 코드 기다림(또는 adb 설치 중)이다. 아니면 그 상태의 안내가 까닭이다 (우분투 없음, 앞의 일이 안 끝남)
                return s == PacesetterStatus.PAIRING || s == PacesetterStatus.INSTALLING ? null
                        : Texts.get(R.string.pace_pair_not_started, s.sub(), p.detail().isEmpty() ? s.message() : p.detail());
            });
        }

        @Override public boolean remindWireless() { return onMain(() -> pace().remindWireless()); }
    }

    // ================= 문라이트 =================
    private final class MoonlightPort implements MoonlightCommands.Port {
        private static final String SHOW_PIN = "moonlight-pin";

        private MoonlightStream moon() { return session().moonlight(); }

        @Override public String status() { return onMain(() -> moon().status()); }

        @Override public Map<String, String[]> settings() {
            return onMain(() -> {
                MoonlightStream s = moon();
                Map<String, String[]> out = new LinkedHashMap<>();
                String[][] keys = {
                        {StreamSettings.KEY_RES, Texts.get(R.string.moon_set_res)},
                        {StreamSettings.KEY_FPS, Texts.get(R.string.moon_set_fps)},
                        {StreamSettings.KEY_BITRATE, Texts.get(R.string.moon_set_bitrate)},
                        {StreamSettings.KEY_CODEC, Texts.get(R.string.moon_set_codec, "auto | h264 | hevc | av1")},
                        {StreamSettings.KEY_ULL, Texts.get(R.string.moon_set_ull)},
                        {StreamSettings.KEY_APP, Texts.get(R.string.moon_set_app, StreamSettings.DEFAULT_APP)},
                        {StreamSettings.KEY_PACING, Texts.get(R.string.moon_set_pacing)},
                        {StreamSettings.KEY_MARGIN, Texts.get(R.string.moon_set_margin)},
                        {StreamSettings.KEY_SLACK, Texts.get(R.string.moon_set_slack)},
                };
                for (String[] k : keys) {
                    String v = s.setting(k[0]);
                    out.put(k[0], new String[]{v == null ? "" : v, k[1]});
                }
                return out;
            });
        }

        @Override public boolean set(String key, String value) { return onMain(() -> moon().setSetting(key, value)); }

        @Override public String command(String line) { return onMain(() -> moon().debug(line)); }

        @Override public String pcs() {
            return onMain(() -> {
                MoonlightStream s = moon();
                StreamPc sel = s.selected();
                StringBuilder sb = new StringBuilder();
                for (StreamPc p : s.pcs())
                    sb.append(sel != null && sel.uuid.equals(p.uuid) ? "* " : "  ").append(p.name).append(" — ").append(p.address).append(':').append(p.httpPort)
                            .append(p.alt.isEmpty() ? "" : " (+" + String.join(", ", p.alt) + ")").append(" · ").append(p.uuid).append('\n');
                return sb.length() == 0 ? Texts.get(R.string.moon_cmd_no_pcs) : sb.toString().trim();
            });
        }

        @Override public String forget(String pc) {
            return onMain(() -> {
                MoonlightStream s = moon();
                for (StreamPc p : s.pcs()) {
                    if (!p.name.equalsIgnoreCase(pc) && !p.uuid.equalsIgnoreCase(pc) && !p.matches(pc)) continue;
                    s.forget(p);
                    return Texts.get(R.string.moon_cmd_removed, p);
                }
                return null;
            });
        }

        @Override public String startPairing(String address) throws IOException {
            String pin = String.format(Locale.ROOT, "%04d", new java.security.SecureRandom().nextInt(10000));
            String answer = onMain(() -> {
                MoonlightStream s = moon();
                String r = s.pair(address, pin);
                return s.state() == MoonlightStream.State.PAIRING ? null : r;
            });
            if (answer != null) throw new ShownFailure(Texts.get(R.string.moon_cmd_pair_not_started, answer));
            notices.post(PocketopRequest.show(SHOW_PIN, Texts.get(R.string.notice_pin_title), Texts.get(R.string.notice_pin_text, address), pin),
                    a -> { if (a.outcome() == Outcome.DENIED) main.post(() -> moon().debug("disconnect")); });
            return pin;
        }

        @Override public void pairingOver() { notices.withdraw(SHOW_PIN); }

        @Override public boolean pairing() { return onMain(() -> moon().state() == MoonlightStream.State.PAIRING); }
        @Override public boolean paired() { return onMain(() -> moon().pairedOk()); }
    }
}
