package io.github.gjaku1031.pocketop.command;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import io.github.gjaku1031.pocketop.BuildConfig;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.Guest;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup;
import io.github.gjaku1031.pocketop.guest.GuestRun;
import io.github.gjaku1031.pocketop.log.LogRedact;
import io.github.gjaku1031.pocketop.remote.AndroidRemote;
import io.github.gjaku1031.pocketop.moonlight.MoonlightStream;
import io.github.gjaku1031.pocketop.moonlight.StreamAnswer;
import io.github.gjaku1031.pocketop.moonlight.StreamPc;
import io.github.gjaku1031.pocketop.moonlight.StreamSettings;
import io.github.gjaku1031.pocketop.notice.AndroidNotices;
import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.Outcome;
import io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.report.AndroidReport;
import io.github.gjaku1031.pocketop.headline.PhoneHeadline;
import io.github.gjaku1031.pocketop.session.Session;
import io.github.gjaku1031.pocketop.phonefiles.PhoneStorage;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.update.UpdateState;
import io.github.gjaku1031.pocketop.update.Updater;

import java.io.File;
import java.io.IOException;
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
 * 명령 코어를 세우고 Pocketop 에 잇는다 (ADR-0070). 메인 프로세스에 하나.
 * <pre>
 * 우분투의 pocketop ─/run/pocketop/pocketop.sock─ CommandSocket ─ Exchange(GUEST) ─┐
 * 개발 VM ─adb─ 디버그 인텐트 pocketop "…" ─ Exchange(ADB) ──────────────────────┼─ Commands(명령 코어) ─ 여기의 Port 들 ─ Pocketop
 * 설정 화면 ─ ScreenCalls(SCREEN) ────────────────────────────────────────────────┘
 * </pre>
 * {@link PocketopService} 가 뜰 때 시작한다: 화면(Activity)이 없어도 세션이 사는 동안 게스트가 부를 수 있다.
 * 명령은 뒷 스레드에서 돈다. Pocketop 의 것(세션·업데이트·문라이트·화면)은 메인 스레드 것이라 {@link #onMain} 으로 넘겨 부른다.
 * 바뀐 설정은 설정 반영 표({@link io.github.gjaku1031.pocketop.settings.SettingEffects})가 반영한다: 화면 없이 할 일과, 화면이 떠 있으면 그 화면 할 일.
 */
public final class PocketopCommands {
    static final String TAG = "PocketopCommand";
    /** 디버그 인텐트의 진행·답 줄: 폰 화면(PocketopActivity)과 같은 태그 */
    private static final String SCREEN_TAG = "Pocketop";
    /** 메인 스레드의 답을 기다리는 상한 */
    private static final long MAIN_WAIT_SEC = 30;

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static PocketopCommands instance;

    /**
     * 프로세스에 하나인 명령 코어의 주인을 얻는다. 처음 부르면 만든다 (소켓은 {@link #start} 가 연다).
     *
     * @param c 아무 Context (앱 Context 를 쥔다)
     * @return 프로세스에 하나인 것
     */
    public static synchronized PocketopCommands get(Context c) {
        if (instance == null) instance = new PocketopCommands(c.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicInteger threads = new AtomicInteger();
    /** 요청·명령의 스레드: 명령은 사람의 답을 몇 분씩 기다릴 수 있어 수에 상한을 두지 않는다 (쉬는 스레드는 1분 뒤 사라진다) */
    private final ExecutorService pool = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "pocketop-command-" + threads.incrementAndGet());
        t.setDaemon(true);
        return t;
    });
    private final Commands commands;
    /** 예약한 일 (부른 쪽을 끝내는 명령): 답이 닿을 틈을 두고 뒷 스레드에서 */
    private final Jobs jobs;
    /** 게스트 명령 pocketop 의 소켓 (ADR-0070) */
    private final io.github.gjaku1031.pocketop.command.CommandSocket commandSocket;
    /** adb 디버그 인텐트 pocketop "…" 의 주고받기: 게스트 명령과 같은 코어·같은 등급 (debug 빌드도 개발자 옵션을 본다, 사용자 12-20) */
    private final io.github.gjaku1031.pocketop.command.Exchange adb;
    /** pocketop notify 의 쏟아짐 막기: 명령 표를 언어가 바뀌어 다시 만들어도 센 것이 남게 여기서 쥔다 */
    private final io.github.gjaku1031.pocketop.notify.Notifier notifier;
    /** Pocketop 알림과, 명령이 사람에게 묻는 길 */
    private final Notices notices;
    private final NoticePhone phone;
    /** 명령이 닿는 폰 화면 (ADR-0070 결정 2): 화면 층이 구현해 앱이 넘긴다 ({@link Host#commandScreen}). 메인 스레드에서만 부른다 */
    private final CommandScreen phoneScreen;
    /** 설정 화면이 부르는 길 */
    public final ScreenCalls screen;

    private PocketopCommands(Context app) {
        this.app = app;
        phoneScreen = ((Host) app).commandScreen();
        notices = AndroidNotices.of(app).notices;
        phone = new NoticePhone(notices);
        jobs = new Jobs(new File(app.getFilesDir(), "mcp"), work -> pool.execute(() -> {
            try { Thread.sleep(Jobs.DELAY_MS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
            work.run();
        }), why -> tell(PhoneHeadline.Toast.WARN, why));
        notifier = new io.github.gjaku1031.pocketop.notify.Notifier(new io.github.gjaku1031.pocketop.notify.AndroidPhoneNotify(app),
                new io.github.gjaku1031.pocketop.notify.NotifyFlood(android.os.SystemClock::elapsedRealtime),
                io.github.gjaku1031.pocketop.notify.SideAlerts.get(), System::currentTimeMillis);
        // 원격 통로 (docs/REMOTE.md): 사람이 열 때만. 명령 표를 채우기 전에 있어야 한다
        AndroidRemote remoteSide = new AndroidRemote(app);
        remoteSide.forgetOld();   // 앞 프로세스의 통로는 토큰과 함께 사라졌다: 남은 "열려 있음" 알림을 걷는다
        remote = new io.github.gjaku1031.pocketop.remote.RemoteTunnel(remoteSide, remoteSide);
        // 등급의 문: 개발자 옵션은 부를 때마다 읽는다. 입구와 빌드 종류와 상관없이 같은 스위치다 (ADR-0070, 사용자 12-20)
        commands = new Commands(this::fill, new io.github.gjaku1031.pocketop.command.Gate(from -> settings().developer()));
        adb = new io.github.gjaku1031.pocketop.command.Exchange(commands, phone, io.github.gjaku1031.pocketop.command.Entrance.ADB);
        commandSocket = new io.github.gjaku1031.pocketop.command.CommandSocket(
                new io.github.gjaku1031.pocketop.command.Exchange(commands, phone, io.github.gjaku1031.pocketop.command.Entrance.GUEST));
        // 통로 토큰으로 온 첫 줄은 그 서버의 부름이다: 같은 명령 코어와 문(등급·폰 허용), 허용 창의 머리글은 "서버 <Host>에서"
        commandSocket.remote(first -> {
            io.github.gjaku1031.pocketop.remote.RemoteTunnel.Peer peer = remote.peer(first);
            return peer == null ? null : new io.github.gjaku1031.pocketop.command.Exchange(commands, phone, io.github.gjaku1031.pocketop.command.Entrance.REMOTE, peer.host(), peer::open);
        });
        screen = new ScreenCalls(commands, phone, Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "pocketop-settings");
            t.setDaemon(true);
            return t;
        }), pool);
    }

    // ================= 새 버전 묻기 =================
    /** 세션이 시작되면 하나 ({@link #start}). 메인 스레드 */
    private io.github.gjaku1031.pocketop.update.UpdateOffer offer;

    /** {@link CommandScreen#monitorOpen}. 메인 스레드 */
    private boolean monitorOpen() { return phoneScreen.monitorOpen(); }

    /**
     * 종료 타일이 깔 업데이트가 받아져 있는가. 메인 스레드.
     *
     * @return 받아 둔 새 버전이 있어 종료할 때 깔 수 있으면 true
     */
    public boolean updateAtQuit() { return offer != null && offer.readyAtQuit(); }

    private void offerUpdates() {
        if (offer != null) return;
        offer = new io.github.gjaku1031.pocketop.update.UpdateOffer(Updater.get(app), new io.github.gjaku1031.pocketop.update.UpdateOffer.Port() {
            @Override public boolean monitorOpen() { return PocketopCommands.this.monitorOpen(); }
            @Override public void ask(PocketopRequest r, Consumer<Outcome> answer) { PocketopCommands.this.ask(r, answer); }
            @Override public void withdraw(String key) { notices.withdraw(key); }
            @Override public void failed(String text) { phoneScreen.toast(PhoneHeadline.Toast.WARN, text); }
            @Override public String longWork() { return io.github.gjaku1031.pocketop.guest.GuestWork.PROCESS.now(); }
            @Override public void waits(String text) { phoneScreen.toast(PhoneHeadline.Toast.INFO, text); }
        });
        io.github.gjaku1031.pocketop.guest.GuestWork.PROCESS.addObserver(() -> main.post(offer::workChanged));
    }

    /** 알림에 세우고 답은 메인 스레드로 */
    private void ask(PocketopRequest r, Consumer<Outcome> answer) { notices.post(r, a -> main.post(() -> answer.accept(a.outcome()))); }

    /** 앱의 모든 명령 ({@link io.github.gjaku1031.pocketop.command.CommandCatalog}): 여기서는 포트의 구현만 넣는다 */
    private void fill(Commands commands) {
        io.github.gjaku1031.pocketop.command.CommandCatalog.fill(commands, new io.github.gjaku1031.pocketop.command.CommandCatalog.Ports(
                this::status, new SettingsPort(), new LogPort(), new FilePort(), new UpdatePort(), new GuestPort(), facts,
                io.github.gjaku1031.pocketop.backup.AndroidBackupPort.runner(app), this::restartPocketop, jobs, new MoonlightPort(), new PacesetterPort(),
                new DeveloperCommands.Port() {
                    @Override public void set(boolean on) { developer(on); }
                },
                notifier, remote, phoneFiles(), phoneScreen.ports(), io.github.gjaku1031.pocketop.guest.GuestAppImages::run));
    }

    /** 우분투에서 폰 파일 쓰기: 값은 설정 명령과 같은 길로 저장하고 알린다 (설정 화면이 다시 그린다) */
    private io.github.gjaku1031.pocketop.phonefiles.PhoneFilesSwitch phoneFiles() {
        SettingsPort settings = new SettingsPort();
        return new io.github.gjaku1031.pocketop.phonefiles.PhoneFilesSwitch(new io.github.gjaku1031.pocketop.phonefiles.PhoneFiles(app, value -> {
            settings.store(PocketopSettings.PHONE_FILES, value);
            settings.applied(PocketopSettings.PHONE_FILES);
        }));
    }

    /** 옛 판의 MCP 서버가 쓰던 소켓과 토큰 (ADR-0070 으로 없앰): 게스트의 /run/pocketop 에 남은 것을 치운다 */
    private static final String[] OLD_MCP_FILES = {".wayland-rt/mcp.sock", ".wayland-rt/mcp.token"};
    private boolean remoteWatch;
    /** 원격 통로 (앱에 하나) */
    final io.github.gjaku1031.pocketop.remote.RemoteTunnel remote;

    /** 소켓을 연다. 여러 번 불러도 된다 */
    public void start() {
        main.post(this::offerUpdates);
        for (String old : OLD_MCP_FILES) {
            File f = new File(app.getFilesDir(), old);
            if (f.exists() && !f.delete()) Log.w(TAG, old + " 을 지우지 못함");
        }
        if (!remoteWatch) {
            remoteWatch = true;
            // 시간 한도·끊긴 통로를 몇 초마다 본다 (열린 통로가 없으면 하는 일이 없다)
            java.util.concurrent.ScheduledExecutorService watch = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "pocketop-remote-watch");
                t.setDaemon(true);
                return t;
            });
            watch.scheduleWithFixedDelay(remote::check, 5, 5, java.util.concurrent.TimeUnit.SECONDS);
        }
        commandSocket.start();
    }

    /** 앞 프로세스가 남긴 일. 앱이 뜰 때 한 번, 뒷 스레드에서. 이어서 할 우분투 일이 있으면 돌아올 때는 이미 시작돼 있다 */
    public void resumeCut() {
        // 지난 프로세스가 예약한 일의 끝 (업데이트 설치·가져오기는 Pocketop 을 다시 띄운다): 폰 머리줄과 pocketop_status 에
        String done = jobs.load(BuildConfig.VERSION_CODE);
        if (done != null) announceLater(done);
        // 앞 프로세스가 하다 죽은 우분투 일: 설치는 이어서 하고, 백업과 아직 바꾸기 전이던 다시 설치는 안 됐다고 알린다
        if (io.github.gjaku1031.pocketop.backup.LastBackup.interrupted(app)) io.github.gjaku1031.pocketop.backup.AndroidBackupPort.runner(app).interrupted();
        String cut = UbuntuSetup.get(app).resume();
        if (cut != null) announceLater(cut);
        String home = UbuntuSetup.get(app).keptHome();
        if (home != null) announceLater(cut == null ? home : cut + "\n" + home);
        UbuntuSetup.get(app).checksAfterStart();   // 앱을 올렸으면 깔린 우분투를 이 판에 맞춘다
    }

    /** @return 등급의 문 (명령 밖의 길이 같은 한도를 탈 때, {@code AndroidSessionPlatform}) */
    public io.github.gjaku1031.pocketop.command.Gate gate() { return commands.gate(); }

    /**
     * 예약했거나 도는 일의 제목 ({@link Jobs#running}). 종료 타일이 그동안 끄지 않는다 (끄면 일이 반쯤 된 채 남는다).
     *
     * @return 제목, 없으면 null
     */
    public String runningJob() { return jobs.running(); }

    /**
     * 지금 화면의 머리줄에 알린다. 화면이 없으면 버린다. 아무 스레드에서나.
     *
     * @param kind 알림의 꼴 (정보·경고·진행)
     * @param text 보일 글 (앱의 언어)
     */
    public void tell(PhoneHeadline.Toast kind, String text) { main.post(() -> phoneScreen.toast(kind, text)); }

    /** 종료 타일과 같은 길로 끈다 (메인 스레드). 화면이 없으면 끌 길이 없어 그대로 둔다 */
    public void quitPocketop() { phoneScreen.quitPocketop(); }

    /** 화면이 세션에 붙었다 (메인 스레드, {@code screen.ScreenFeatures#attach} 가 부른다): 남긴 알림이 있으면 머리줄에 */
    public void screenAttached() { announce(); }

    /**
     * 지난 프로세스가 끝냈거나 하다 만 일이 다시 뜬 Pocketop 에 남긴 알림 ({@link Jobs#load}. 예: '백업을 가져왔어요'). 화면이 붙으면 머리줄에 한 번.
     * 메인 스레드에서만
     */
    private String announce;

    private void announceLater(String text) { main.post(() -> { announce = text; announce(); }); }

    private void announce() {
        if (announce == null || !phoneScreen.open()) return;
        phoneScreen.toast(PhoneHeadline.Toast.INFO, announce);
        announce = null;
    }

    // ================= 디버그 인텐트 =================

    /**
     * 디버그 인텐트 {@code pocketop "<명령> <인자…>"} (docs/DEBUGGING.md): 게스트 명령 {@code pocketop} 과 같은 코어·같은 등급을 adb 로 ({@code command.Exchange}).
     * 뒷 스레드에서 돌고 끝나면 답 한 줄. 위험한 명령은 여기서도 폰 모달의 '허용' 을 거친다 (PocketopActivity 는 exported 라 폰의 다른 앱도 이 인텐트를 보낼 수 있다)
     *
     * @param line   명령줄 (빈 글이면 help)
     * @param answer 답 한 줄을 받는 것 (뒷 스레드에서 한 번)
     */
    @NotShown("디버그 인텐트의 답")
    public void debug(String line, Consumer<String> answer) {
        List<String> argv = Commands.words(line.trim().isEmpty() ? "help" : line.trim());
        pool.execute(() -> {
            io.github.gjaku1031.pocketop.command.Exchange.Result res = adb.run(argv,
                    text -> Log.i(SCREEN_TAG, "pocketop " + argv.get(0) + " 진행: " + text));
            Reply r = res.reply();
            String name = res.command() == null ? argv.get(0) : res.command();
            // 여러 줄 답은 줄마다 남긴다 (logcat 한 줄은 4KB 에서 잘린다). 답 줄(→)은 첫 줄
            String[] lines = r.text.split("\n");
            for (int i = 1; i < lines.length; i++) Log.i(SCREEN_TAG, "pocketop " + name + " | " + lines[i]);
            String first = (r.error ? "실패: " : "") + lines[0];
            answer.accept(first + (r.error ? " (끝 " + r.exit.code + ")" : "") + (lines.length > 1 ? " (이어지는 " + (lines.length - 1) + "줄은 'pocketop " + name + " |' 줄)" : ""));
        });
    }

    // ================= 도우미 =================

    /**
     * 메인 스레드에서 돌리고 답을 기다린다 ({@value #MAIN_WAIT_SEC}초 상한). 메인 스레드에서 부르면 바로 돈다.
     * 명령의 포트를 구현하는 화면 층({@code screen.ScreenFeatures})도 이 길을 쓴다.
     *
     * @param c 돌릴 일
     * @param <T> 답의 형
     * @return 그 일의 답
     */
    public <T> T onMain(Callable<T> c) {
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

    /**
     * 답 글을 메인 스레드에서 만든다: 부른 쪽의 글 언어를 싣는다 (터미널에서 부르면 영어, 결정 128). 메인 스레드는 화면 글을 만드는
     * 곳이라 {@link #onMain} 은 늘 폰의 언어로 돈다. 상태를 읽어 글로 엮기만 하는 일에 쓴다: 화면을 바꾸는 일을 여기서 하면 그 화면 글이 영어가 된다.
     *
     * @param c 읽어서 글로 엮는 일
     * @param <T> 답의 형
     * @return 그 일의 답
     */
    private <T> T onMainText(Callable<T> c) { return onMain(Texts.carry(c)); }

    private PocketopSettings settings() { return new PocketopSettings(app); }

    /** Pocketop 을 내렸다 다시 띄운다 (가져온 설정·우분투로 새로 시작). 종료하면서 한 복원이 아니면 돌아오지 않는다 */
    private void restartPocketop() { ((Host) app).restartPocketop(); }

    /**
     * 명령이 앱에 부탁하는 일. 다시 띄우기는 조립의 진입점({@code RestartActivity})과 화면의 '나중에' 일을, 폰 화면은 화면 층을 알아야 해서
     * 앱({@code PocketopApp})이 구현한다 (docs/layers.md 꼴 3·4)
     */
    public interface Host {
        /** Pocketop 을 내렸다 다시 띄운다 (가져온 설정·우분투로 새로 시작). 종료하면서 한 복원이면 다시 띄우지 않는다. 다시 띄우면 돌아오지 않는다 */
        void restartPocketop();

        /** @return 명령이 닿는 폰 화면 (화면 층의 구현). 프로세스에 하나 */
        CommandScreen commandScreen();
    }


    private Session session() { return Session.get(app); }

    /** pocketop_status 의 글 */
    private String status() {
        String ubuntu = UbuntuSetup.get(app).debug("status");
        io.github.gjaku1031.pocketop.pacesetter.DebugFlags flags = io.github.gjaku1031.pocketop.pacesetter.DebugFlags.of(app);
        flags.refresh();   // 상주에게 묻는 것은 막히므로 메인 스레드에 가기 전에
        return onMainText(() -> {
            StringBuilder sb = new StringBuilder();
            sb.append("Pocketop ").append(BuildConfig.VERSION_NAME).append(" (").append(BuildConfig.VERSION_CODE).append(", ").append(BuildConfig.BUILD_TYPE).append(")\n");
            Session s = session();
            sb.append(Texts.get(R.string.pocketop_monitor_app, s.monitorApp().id == null ? Texts.get(R.string.pocketop_none) : s.monitorApp().id)).append(!phoneScreen.open() ? " " + Texts.get(R.string.pocketop_screen_closed) : "").append('\n');
            sb.append(Texts.get(R.string.pocketop_ubuntu, ubuntu)).append('\n');
            sb.append(Texts.get(R.string.pocketop_update, Updater.get(app).line())).append('\n');
            MonitorPacesetter p = MonitorPacesetter.of(app);
            sb.append(Texts.get(R.string.pace_line, p.status().sub())).append(p.detail().isEmpty() ? "" : " — " + p.detail()).append('\n');
            io.github.gjaku1031.pocketop.pacesetter.WirelessAutoOff off = io.github.gjaku1031.pocketop.pacesetter.WirelessAutoOff.of(app);
            sb.append(io.github.gjaku1031.pocketop.pacesetter.WirelessAutoOff.statusLine(
                    io.github.gjaku1031.pocketop.pacesetter.WirelessDebugging.known(app), off.keepsOff(), off.usbBlocks())).append('\n');
            String sight = flags.sightLine();
            if (sight != null) sb.append(sight).append('\n');
            sb.append(Texts.get(R.string.pocketop_moonlight, s.moonlight().status())).append('\n');
            String w = CommandStatus.waiting(), j = CommandStatus.lastJob();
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
            // 설정 반영 표: 화면 없이 할 일과, 화면이 떠 있으면 그 화면 할 일. 화면이 없으면 화면 할 일은 다음 화면이 설정을 읽으며 반영한다
            onMainRun(() -> io.github.gjaku1031.pocketop.settings.SettingEffects.of(app).changed(key));
        }

        @Override public String unsupported(String key) { return io.github.gjaku1031.pocketop.capability.Capabilities.of(app).unsupported(PocketopSettings.needs(key)); }
    }

    @android.annotation.SuppressLint("ApplySharedPref")   // 바로 뒤에 화면이 이 값을 다시 읽는다
    private void developer(boolean on) {
        android.content.SharedPreferences.Editor e = app.getSharedPreferences("pocketop", Context.MODE_PRIVATE).edit().putBoolean(PocketopSettings.DEVELOPER, on);
        e.commit();
        if (!on) pool.execute(remote::close);   // 원격 통로도 닫는다: 개발자 옵션을 끄면 밖에서 닿는 문이 남지 않게
        onMainRun(() -> io.github.gjaku1031.pocketop.settings.SettingEffects.of(app).changed(PocketopSettings.DEVELOPER));
    }

    // ================= 파일로 주고받는 설정 =================
    private final class FilePort implements FileCommands.Port {
        @Override public byte[] read(String guestPath, int max) throws IOException {
            android.net.Uri from = GuestPath.readable(app, guestPath);
            if (from == null) throw new ShownFailure(Texts.get(R.string.pocketop_file_missing, guestPath));
            java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream();
            try (java.io.InputStream in = app.getContentResolver().openInputStream(from)) {
                if (in == null) throw new ShownFailure(Texts.get(R.string.pocketop_file_missing, guestPath));
                byte[] b = new byte[8192];
                for (int n; (n = in.read(b)) > 0; ) {
                    all.write(b, 0, n);
                    if (all.size() > max) throw new ShownFailure(Texts.get(R.string.pocketop_file_big, guestPath, all.size() / 1024, max / 1024));
                }
            }
            return all.toByteArray();
        }

        @Override public void write(String guestPath, byte[] data) throws IOException {
            File f = GuestPath.hostFile(guestPath);
            if (f == null) { Guest.get().write(GuestPath.guest(Guest.HOME, guestPath), data); return; }
            PhoneStorage.checkWrite(app, f);
            File dir = f.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new ShownFailure(Texts.get(R.string.pocketop_folder_failed, guestPath));
            java.nio.file.Files.write(f.toPath(), data);
        }

        @Override public String exportSettings() { return io.github.gjaku1031.pocketop.backup.SettingsTransfer.export(app); }

        @Override public java.util.function.Supplier<String> importSettings(String text, boolean keepLocked) throws IOException {
            io.github.gjaku1031.pocketop.backup.SettingsTransfer.Plan p = io.github.gjaku1031.pocketop.backup.SettingsTransfer.plan(app, text);
            List<String> kept = io.github.gjaku1031.pocketop.backup.SettingsTransfer.apply(app, p, keepLocked);
            List<String> bad = p.checked.rejected;
            Log.i(TAG, "설정 가져옴: " + p.checked.accepted.keySet() + ", 버림 " + bad + ", 꺼진 채 둠 " + kept);
            return () -> Texts.get(R.string.pocketop_settings_imported, String.join("·", p.checked.accepted.keySet()))
                    + (bad.isEmpty() ? "" : " " + Texts.get(R.string.pocketop_settings_skipped, bad.size(), String.join(", ", bad.subList(0, Math.min(8, bad.size()))) + (bad.size() > 8 ? " …" : "")))
                    + (kept.isEmpty() ? "" : "\n" + Texts.get(R.string.set_kept_off, String.join(", ", kept)));
        }

        @Override public void restartPocketop() { PocketopCommands.this.restartPocketop(); }
    }

    // ================= 로그 =================
    private final class LogPort implements LogCommands.Port {
        /** 파일마다 끝에서 이만큼만 읽는다 */
        private static final int TAIL = 512 << 10;

        @Override public List<String> logcat(String tag) throws IOException {
            // logcat 은 앱에 제 uid 의 줄만 보인다 (메인·:wayland 두 프로세스)
            Pattern pat = tag == null ? null : Pattern.compile("[VDIWEF]/(" + tag + ")\\b");
            List<String> out = new ArrayList<>();
            for (String line : LogCommands.runLogcat(List.of("logcat", "-d", "-v", "time", "-t", "4000"),
                    l -> pat != null ? pat.matcher(l).find() : !l.contains("ViewPostIme"))) out.add(LogRedact.redact(line));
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

        @Override public List<String> display() { return AndroidReport.displayLog(app); }

        @Override public String export() throws IOException {
            List<String> monitor = onMain(() -> AndroidReport.monitor(app));
            return Texts.get(R.string.export_where, AndroidReport.save(app, AndroidReport.collect(app, monitor)).name());
        }
    }

    // ================= 업데이트 =================
    private final class UpdatePort implements UpdateCommands.Port {
        private Updater up() { return Updater.get(app); }

        @Override public String status() {
            return onMainText(() -> {
                Updater u = up();
                return Texts.get(R.string.pocketop_update_installed, u.installedCode(), BuildConfig.VERSION_NAME) + "\n"
                        + Texts.get(R.string.pocketop_update_state, u.line());
            });
        }

        @Override public String check() throws InterruptedException {
            CountDownLatch done = new CountDownLatch(1);
            Runnable[] obs = new Runnable[1];
            onMainRun(() -> {
                Updater u = up();
                obs[0] = () -> { if (!u.checking()) done.countDown(); };
                u.addObserver(obs[0]);
                if (offer != null) offer.wanted();
                u.check();
                // 받는 중·설치 중이면 확인을 건너뛴다: 기다릴 것이 없다
                if (!u.checking()) done.countDown();
            });
            boolean finished = done.await(60, TimeUnit.SECONDS);
            onMainRun(() -> up().removeObserver(obs[0]));
            if (!finished) return Texts.get(R.string.pocketop_check_slow, status());
            io.github.gjaku1031.pocketop.update.UpdateFailure why = onMain(() -> up().state().why());
            // 폰 화면은 첫 줄만 알린다: 까닭이 먼저
            return why == null ? null : Texts.get(R.string.cmd_failed, Texts.get(R.string.update_check_title)) + ": " + why.reason.tile() + "\n" + status();
        }

        @Override public String phase() { return onMain(() -> up().state().phase.name().toLowerCase(Locale.ROOT)); }
        @Override public int percent() { return onMain(() -> up().state().percent); }
        @Override public int newVersion() { return onMain(() -> up().state().release == null ? 0 : up().state().release.versionCode); }
        @Override public boolean strands() { return onMain(() -> Updater.strands(up().state().release)); }
        @Override public void download() { onMainRun(() -> up().download(() -> { })); }
        @Override public void install() { onMainRun(() -> up().install()); }
        @Override public String longWork() { return io.github.gjaku1031.pocketop.guest.GuestWork.PROCESS.now(); }

        private static final String ASK_INSTALL = "update-install";

        @Override public void askInstall(int version) {
            boolean closes = onMain(PocketopCommands.this::monitorOpen);
            // 폰 화면의 알림: 부른 쪽과 상관없이 폰의 언어로 (결정 128)
            PocketopRequest ask = Texts.onPhone(() -> PocketopRequest.act(ASK_INSTALL, Texts.get(R.string.notice_install_title, version),
                    Texts.get(R.string.notice_install_text) + (closes ? "\n\n" + Texts.get(R.string.update_closes_programs) : ""), Texts.get(R.string.notice_install_yes)));
            notices.post(ask, a -> {
                if (a.outcome() != Outcome.ALLOWED) return;
                main.post(() -> {
                    // 확인 창을 닫아 둔 사이에 긴 일이 시작됐을 수 있다
                    String work = longWork();
                    if (work == null) up().reopenInstall(app);
                    else phoneScreen.toast(PhoneHeadline.Toast.WARN, Texts.get(R.string.update_after_work, work));
                });
            });
        }

        @Override public void installOver() { notices.withdraw(ASK_INSTALL); }
    }

    // ================= 우분투 =================
    private final io.github.gjaku1031.pocketop.command.UbuntuFacts facts = new io.github.gjaku1031.pocketop.command.UbuntuFacts() {
        @Override public String lastBackup() {
            return io.github.gjaku1031.pocketop.backup.LastBackup.text(io.github.gjaku1031.pocketop.backup.LastBackup.at(app), System.currentTimeMillis(), java.time.ZoneId.systemDefault());
        }
        @Override public boolean monitorOpen() { return onMain(PocketopCommands.this::monitorOpen); }
        @Override public String fileName(String picked) { return io.github.gjaku1031.pocketop.backup.Backup.displayName(app, android.net.Uri.parse(picked)); }
    };

    private final class GuestPort implements GuestCommands.Port {
        private UbuntuSetup gi() { return UbuntuSetup.get(app); }

        @Override public String status() { return gi().debug("status"); }

        private GuestRun start(UbuntuSetup.Job j, boolean keepHome) {
            return started(gi().begin(j, keepHome));
        }

        private GuestRun started(GuestRun run) {
            return run != null ? run : GuestRun.refused(() -> Texts.get(R.string.ubuntu_busy, status()));
        }

        private GuestRun start(UbuntuSetup.Job j) {
            return installed() ? start(j, false) : GuestRun.refused(() -> Texts.get(R.string.install_need_ubuntu));
        }

        private GuestRun start(UbuntuSetup.Job j, UbuntuSetup.Plan agreed) {
            return installed() ? started(gi().begin(j, false, agreed)) : GuestRun.refused(() -> Texts.get(R.string.install_need_ubuntu));
        }

        @Override public GuestRun startRefresh(UbuntuSetup.Plan agreed) { return start(UbuntuSetup.Job.REFRESH, agreed); }
        @Override public GuestRun startDesktop(UbuntuSetup.Plan agreed) { return start(UbuntuSetup.Job.DESKTOP, agreed); }
        @Override public GuestRun startDesktopRemove() { return start(UbuntuSetup.Job.DESKTOP_REMOVE); }
        @Override public GuestRun startWineFinish() {
            String why = gi().wineFinishRetry();
            return why == null ? gi().lastRun(UbuntuSetup.Job.WINE_FINISH) : GuestRun.refused(() -> why);
        }
        @Override public String videoDecode() { return gi().videoDecode(); }
        @Override public boolean wineLater() { return gi().wineFinishLater(); }
        @Override public void closeDesktop() { onMainRun(() -> { Session s = Session.ifMade(); if (s != null) s.apps().hold(R.string.notice_changing_ubuntu, null); }); }
        @Override public void reopenDesktop() { onMainRun(() -> { Session s = Session.ifMade(); if (s != null) s.apps().release(R.string.notice_changing_ubuntu); }); }
        @Override public String busy() {
            return io.github.gjaku1031.pocketop.guest.GuestWork.PROCESS.now();
        }
        /** 가상 머신에서 도는 판의 설치는 하나뿐이다: 우분투와 데스크탑을 한 번에 깐다 */
        @Override public GuestRun installing() {
            GuestRun now = gi().inVm() && gi().running() ? gi().lastRun(UbuntuSetup.Job.BASE) : null;
            return now != null && now.running() ? now : null;
        }
        /** 가상 머신에서 도는 판은 우분투가 덜 깔렸어도 일을 받는다: 이어서 할지 거절할지는 까는 쪽이 정한다 */
        @Override public boolean installed() { return gi().inVm() || Guest.get().available(); }
        @Override public UbuntuSetup.Plan plan(UbuntuSetup.Job j, boolean keepHome) { return gi().plan(j, keepHome); }
        @Override public String before() {
            UbuntuSetup.Before b = gi().before();
            return b == null ? null : b.text();
        }
        @Override public boolean inVm() { return gi().inVm(); }
        @Override public boolean stopReplace() { return gi().cancelReplace(); }
        @Override public boolean hasDesktop() { return io.github.gjaku1031.pocketop.guest.GuestState.read().desktopUsable(); }
        @Override public boolean desktopRemovable() { return io.github.gjaku1031.pocketop.guest.GuestState.read().desktopRemovable; }
        @Override public String size() { return gi().size().text(); }
        @Override public String step() { return gi().progress(); }

        @Override public GuestRun startReplace(boolean keepHome, UbuntuSetup.Plan agreed) {
            // 쓰던 rootfs 를 갈아 끼우기 전에 게스트 프로그램(데스크탑·로컬 셸)을 멈추는 것은 화면이 단 GuestUsers 다
            if (onMain(() -> !phoneScreen.open())) return GuestRun.refused(() -> Texts.get(R.string.backup_needs_screen));   // 우분투 교체도 데스크탑을 끄는 길이 화면에 있다 (백업과 같은 글)
            return started(gi().begin(UbuntuSetup.Job.BASE, keepHome, agreed));
        }
    }

    // ================= 기준 화면 =================
    private final class PacesetterPort implements PacesetterCommands.Port {
        private MonitorPacesetter pace() { return MonitorPacesetter.of(app); }

        @Override public String status() {
            return onMainText(() -> {
                MonitorPacesetter p = pace();
                PacesetterStatus s = p.status();
                return Texts.get(R.string.pace_line, s.sub()) + (p.on() ? "" : " " + Texts.get(R.string.pace_setting_off)) + "\n" + s.message()
                        + (p.detail().isEmpty() ? "" : "\n" + p.detail())
                        + (p.missesMonitor() ? "\n" + Texts.get(R.string.pace_not_monitor) : "");
            });
        }

        @Override public void apply() { onMainRun(() -> pace().apply(io.github.gjaku1031.pocketop.text.ShownText.of(R.string.pacer_why_command))); }

        @Override public boolean busy() {
            return onMain(() -> {
                PacesetterStatus s = pace().status();
                return s == PacesetterStatus.WORKING || s == PacesetterStatus.INSTALLING || s == PacesetterStatus.PAIRING;
            });
        }

        @Override public boolean applied() { return onMain(() -> pace().status() == PacesetterStatus.APPLIED); }

        @Override public boolean paired() { return onMain(() -> pace().pairedOk()); }

        @Override public String startPairing() {
            onMainRun(() -> pace().startPairing());   // 화면을 바꾸는 일은 폰의 언어로, 답 글은 부른 쪽의 언어로
            return onMainText(() -> {
                MonitorPacesetter p = pace();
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

        @Override public String status() { return onMainText(() -> moon().status()); }

        @Override public Map<String, String[]> settings() {
            return onMainText(() -> {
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

        @Override public StreamAnswer address(String action, String address) { return said(onMain(() -> moon().address(action, address))); }

        @Override public StreamAnswer endSession() { return said(onMain(() -> moon().endSession())); }

        /** 일은 폰의 언어로 돌고(화면 글도 바꾼다) 답 글은 부른 쪽의 언어로 꺼낸다 */
        private StreamAnswer said(StreamAnswer a) { return new StreamAnswer(a.kind(), () -> onMainText(a.text()::get)); }

        @Override public String pcs() {
            return onMainText(() -> {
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
            StreamPc gone = onMain(() -> {
                MoonlightStream s = moon();
                StreamPc p = StreamPc.named(s.pcs(), pc);
                if (p != null) s.forget(p);
                return p;
            });
            return gone == null ? null : Texts.get(R.string.moon_cmd_removed, gone);   // 답 글은 부른 쪽의 언어로
        }

        @Override public String choose(String pc) {
            boolean[] dropped = {false};
            StreamPc chosen = onMain(() -> {
                MoonlightStream s = moon();
                StreamPc p = StreamPc.named(s.pcs(), pc);
                if (p != null) dropped[0] = s.choose(p);
                return p;
            });
            return chosen == null ? null : Texts.get(dropped[0] ? R.string.moon_cmd_selected_dropped : R.string.moon_cmd_selected, chosen.name);
        }

        @Override public String startPairing(String address) throws IOException {
            String pin = String.format(Locale.ROOT, "%04d", new java.security.SecureRandom().nextInt(10000));
            java.util.function.Supplier<String> no = onMain(() -> {
                MoonlightStream s = moon();
                java.util.function.Supplier<String> why = s.cannotPair(address, pin);
                if (why != null) return why;
                s.pair(address, pin);
                return s.state() == MoonlightStream.State.PAIRING ? null : s::status;
            });
            if (no != null) throw new ShownFailure(Texts.get(R.string.moon_cmd_pair_not_started, onMainText(no::get)));
            // 폰 화면의 알림: 터미널에서 불렀어도 폰의 언어로 (결정 128)
            notices.post(Texts.onPhone(() -> PocketopRequest.show(SHOW_PIN, Texts.get(R.string.notice_pin_title), Texts.get(R.string.notice_pin_text, address), pin)),
                    a -> { if (a.outcome() == Outcome.DENIED) main.post(() -> moon().debug("disconnect")); });
            return pin;
        }

        @Override public void pairingOver() { notices.withdraw(SHOW_PIN); }

        @Override public boolean pairing() { return onMain(() -> moon().state() == MoonlightStream.State.PAIRING); }
        @Override public boolean paired() { return onMain(() -> moon().pairedOk()); }
    }
}
