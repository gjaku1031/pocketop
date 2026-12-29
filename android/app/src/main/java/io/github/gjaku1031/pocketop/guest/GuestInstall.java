package io.github.gjaku1031.pocketop.guest;

import android.content.Context;
import android.os.StatFs;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.ShownText;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import java.util.zip.GZIPInputStream;

/**
 * 게스트 설치를 앱 안에서 한다 (ADR-0024). adb 가 필요 없다.
 * <ul>
 * <li>1단계 {@link Job#BASE}: 공식 Ubuntu base 받기 → linuxfs.new 에 풀기 → glibc 패치 → Pocketop 게스트 파일 → linuxfs 로 바꿔 넣기
 *     → 게스트 안에서 pocketop-guest-setup.</li>
 * <li>{@link Job#REFRESH}: pocketop-guest-setup 만 다시 (1단계가 끊겼거나 게스트 판이 올랐을 때).</li>
 * <li>2단계 {@link Job#DESKTOP}: 데스크탑 팩·DD-Turnip 받기 → 게스트 zstd 의 출력을 {@link TarExtract} 로 풀기 → pocketop-desktop-install
 *     → Wine (pocketop-wine-install). Wine 은 데스크탑의 일부다: 안 돼도 데스크탑 설치는 끝나고 'Windows 프로그램 준비 못 함 · 다시 시도' 만 남는다.</li>
 * <li>{@link Job#WINE_FINISH} ('Windows 프로그램 준비'): 데스크탑이 있는데 Wine 이 없거나 모자라면 깐다 ({@link WineAfterInstall}).
 *     Wine 이 없던 폰·0.5.5 의 확장이 깐 폰·앞 판에서 스위치로 켠 폰이 올라왔을 때.</li>
 * <li>{@link Job#DRIVER}: 깔린 DD-Turnip 이 앱에 박힌 판과 다르면 드라이버만 갈아 끼운다 ({@link DriverAfterInstall}).
 *     '우분투 갱신'({@link Job#REFRESH})도 끝에 같은 일을 한다.</li>
 * <li>{@link Job#KWIN}: 깔린 KWin 이 화면 버퍼를 잃어버리는 판이면 고친 꾸러미로 바꾼다 ({@link KwinAfterInstall}, ADR-0084).
 *     2단계와 '우분투 갱신' 도 끝에 같은 일을 한다.</li>
 * <li>{@link Job#VIDEO_DECODE}: 영상 해독 부품을 스위치에 맞춰 놓거나 지운다 ({@link VideoDecodeAfterInstall}, ADR-0085).</li>
 * </ul>
 * 그 밖에 {@link Job#DESKTOP_REMOVE} 는 게스트 스크립트 하나다. Wine 을 켜고 끄는 일은 없다 (메인 결정 12-20: 데스크탑을 지우면 함께 지운다).
 * Chrome 은 깔지 않는다 (결정 105).
 * 프로세스에 하나이고 한 번에 한 가지만 돈다. 백업과도 겹치지 않는다 ({@link GuestWork}). 부르는 쪽(디버그 인텐트·명령)은 붙었다 떨어질 수 있어, 상태는 여기에 두고 그쪽은 읽기만 한다.
 * 앱이 죽으면 다음에 뜬 앱이 {@link #resume} 으로 이어서 한다 ({@link JobRecord}): 받던 파일은 이어받고, 스크립트는 다시 돌려도 된다.
 * 쓰던 우분투를 아직 바꾸지 않은 다시 설치만은 이어서 하지 않는다: 지우는 일을 옛 허락으로 다시 시작하지 않는다.
 */
public final class GuestInstall {
    private static final String TAG = "PocketopGuestInstall";
    /** 화면에 보여 줄 로그 줄 수 (전체는 files/guest-install.log) */
    private static final int LOG_LINES = 400;

    /** 설치 일의 종류 (위 목록). 이름은 머리줄·알림에 보인다 */
    public enum Job {
        BASE(R.string.job_name_base), REFRESH(R.string.ubuntu_refresh_title), DESKTOP(R.string.ubuntu_desktop_title),
        DESKTOP_REMOVE(R.string.ubuntu_desktop_remove_title),
        DRIVER(R.string.job_name_driver), WINE_FINISH(R.string.job_name_wine_finish),
        KWIN(R.string.job_name_kwin), VIDEO_DECODE(R.string.job_name_video_decode);

        private final int title;
        Job(int title) { this.title = title; }
        /**
         * 일의 이름을 앱의 언어로.
         *
         * @return 머리줄·알림·설정 화면에 보일 이름 (예: '우분투 설치')
         */
        public String title() { return Texts.get(title); }
    }

    /** 설치 상태를 듣는 쪽 (설정 화면·설치 가이드·폰 화면) */
    public interface Listener {
        /** 상태가 바뀌었다 (받는 바이트·로그 줄마다 올 수 있다). 아무 스레드에서나 불린다 */
        void onChanged();
    }

    /**
     * 우분투가 있는지·온전한지가 바뀌었을 수 있을 때만 부르는 Listener: rootfs 가 새로 들어갔을 때와 일이 시작되고 끝날 때.
     * {@link Listener#onChanged} 는 받는 바이트와 로그 줄마다 오므로, 파일로 상태를 읽는 쪽은 이것으로 거른다
     *
     * @param r 바뀌었을 수 있을 때 부를 일 (부른 스레드에서)
     * @return {@link #addListener} 에 달 Listener
     */
    public Listener onGuestChanged(Runnable r) {
        java.util.concurrent.atomic.AtomicLong seen = new java.util.concurrent.atomic.AtomicLong(guestMark());
        return () -> {
            long now = guestMark();
            if (seen.getAndSet(now) != now) r.run();
        };
    }

    private long guestMark() { return LinuxRuntime.generation() * 2L + (active ? 1 : 0); }

    /**
     * 게스트 프로그램을 띄워 쓰는 쪽 (데스크탑·로컬 셸). 1단계가 쓰던 rootfs 를 갈아 끼우기 직전에 멈추고, 끝나면(실패해도) 다시 띄운다.
     * 모두 메인 스레드에서 불린다. PocketopActivity 가 단다
     */
    public interface GuestUsers {
        /** 게스트 프로그램(데스크탑·로컬 셸)을 멈춘다: rootfs 를 갈아 끼우기 직전 */
        void stop();
        /** 멈춘 것을 다시 띄운다: 갈아 끼우기가 끝났거나 실패한 뒤 */
        void resume();
        /** 설치 일 하나가 끝까지 됐다 (1단계·갱신·2단계): 깔리기를 기다리던 것을 띄운다 */
        void installed();
    }

    /**
     * 설치 일이 앱에 부탁하는 일. 서비스는 위 층(조립)의 것이라 이 패키지는 모른다: 앱({@code PocketopApp})이 구현한다 (docs/layers.md 꼴 3)
     */
    public interface Host {
        /** 긴 일을 시작한다: 끝날 때까지 프로세스가 죽지 않게 포그라운드 서비스를 띄운다 */
        void keepAlive();

        /** 우분투의 프로그램이 모두 끝났다 (기준 화면의 폰 연결이 다음에 우분투가 새로 켜진 것으로 안다). 게스트는 기준 화면을 모른다 */
        void ubuntuOff();
    }

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다 (get 이 getApplicationContext 로 바꿔 넣는다)
    private static GuestInstall instance;

    /**
     * 프로세스에 하나인 것을 꺼낸다. 처음 부를 때 끊긴 바꿔 넣기·가져오기를 되돌린다 (디스크를 만진다).
     *
     * @param c 아무 Context. 앱이 {@link Host} 여야 한다
     * @return 늘 같은 것
     */
    public static synchronized GuestInstall get(Context c) {
        if (instance == null) {
            Context app = c.getApplicationContext();
            // 긴 일이 도는 동안 프로세스가 살아 있게 (어떤 일이 긴지는 여기서 안다)
            GuestInstall g = new GuestInstall(app, () -> ((Host) app).keepAlive(),
                    r -> new Thread(r, "pocketop-guest-install").start(), GuestWork.PROCESS,
                    // 우분투의 프로그램이 모두 끝났다: 다시 띄우면 우분투가 새로 켜진 것이다
                    () -> ((Host) app).ubuntuOff());
            g.recoverInterruptedSwap();
            g.recoverInterruptedImport();
            instance = g;   // 복구가 예외로 끝나면 다음 get 이 다시 해 본다
        }
        return instance;
    }

    private static final Supplier<String> NO_STEP = () -> "";

    private final Context app;
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final ArrayDeque<String> log = new ArrayDeque<>();
    private final Runnable keepAlive;
    private final Executor worker;
    private final GuestWork work;
    /** 우분투의 프로그램을 모두 끝냈다 ({@link #stopGuest}) */
    private final Runnable ubuntuOff;
    /** 안드로이드에 묻고 시키는 길 */
    private final InstallPort port;
    private final DriverAfterInstall driver;
    private final KwinAfterInstall kwin;
    private final WineAfterInstall wine;
    private final VideoDecodeAfterInstall video;
    private final VideoDecodeLink videoLink;
    /** 깔린 우분투를 이 판에 맞추는 것들. 앱이 뜰 때와 데스크탑을 띄우기 직전에 이 차례로 본다 */
    private final List<AfterInstall> fits;
    private volatile boolean stop;
    /** 일이 돌고 있다. 끝을 알리기 직전에 내린다 (스레드가 아직 살아 있는 동안 화면이 '도는 중'으로 읽지 않게) */
    private volatile boolean active;
    /** 바꿔 넣기나 게스트 스크립트(apt·dpkg)를 시작했다: 그 일이 끝날 때까지 멈출 수 없다 ({@link #noReturn}) */
    private volatile boolean committed;
    private volatile Process guestProcess;
    private volatile Job job;
    /** 지금 단계의 글을 꺼내는 길: 긴 일이 도는 동안 남으므로 글로 쥐지 않는다 (그새 앱 언어가 바뀔 수 있다). 게스트 스크립트의 단계 이름은 온 글 그대로 */
    private volatile Supplier<String> step = NO_STEP;
    private volatile long done, total;
    /** 마지막 일이 실패한 까닭. 꺼낼 때 그 스레드의 언어로 만든다 (터미널은 영어, Texts.inTerminal) */
    private volatile Supplier<String> error;
    private volatile boolean finishedOk;
    /** 일마다 마지막으로 시작한 것 */
    private final java.util.Map<Job, GuestRun> runs = new java.util.EnumMap<>(Job.class);
    private PrintWriter logFile;
    private volatile GuestUsers users;

    /** @param keepAlive 긴 일을 시작할 때 한 번 (앱에서는 {@link Host#keepAlive}) · @param worker 일 하나를 돌리는 Executor (앱에서는 새 스레드)
     * · @param ubuntuOff 우분투의 프로그램을 모두 끝낸 뒤 ({@link #stopGuest}): 다시 띄우면 우분투가 새로 켜진 것이다 */
    GuestInstall(Context app, Runnable keepAlive, Executor worker, GuestWork work, Runnable ubuntuOff) {
        this(app, keepAlive, worker, work, ubuntuOff, new AndroidInstallPort(app));
    }

    /** @param port 안드로이드에 묻고 시키는 길 (시험은 가짜). 나머지는 위와 같다 */
    GuestInstall(Context app, Runnable keepAlive, Executor worker, GuestWork work, Runnable ubuntuOff, InstallPort port) {
        this.app = app;
        this.keepAlive = keepAlive;
        this.worker = worker;
        this.work = work;
        this.ubuntuOff = ubuntuOff;
        this.port = port;
        driver = new DriverAfterInstall(this, port);
        kwin = new KwinAfterInstall(this, app, port);
        wine = new WineAfterInstall(this, app, port);
        video = new VideoDecodeAfterInstall(this, port);
        videoLink = new VideoDecodeLink(port, this::changed);
        fits = List.of(driver, kwin, wine, video);
    }

    /** 지난번 가져오기가 우분투를 바꾸다 끊겼으면 예전 우분투를 제자리로 ({@link ImportSwap}). 남은 것은 따로 도는 스레드에서 지운다 */
    private void recoverInterruptedImport() {
        File files = app.getFilesDir();
        try {
            if (ImportSwap.undo(files)) {
                Log.w(TAG, "끊긴 가져오기를 전으로 되돌림");
                LinuxRuntime.rootReplaced();
            }
        } catch (IOException e) {
            Log.e(TAG, "끊긴 가져오기를 되돌리지 못함", e);
            return;   // 예전 우분투가 남아 있을 수 있다: 치우지 않는다
        }
        java.util.List<File> trash = ImportSwap.sweep(files);
        if (trash.isEmpty()) return;
        Thread t = new Thread(() -> {
            for (File f : trash) {
                try { deleteTree(f); } catch (IOException e) { Log.w(TAG, "끊긴 가져오기의 남은 것을 지우지 못함", e); }
            }
        }, "pocketop-import-trash");
        t.setDaemon(true);
        t.start();
    }

    /** 앱이 뜨며 {@link #recoverInterruptedSwap} 이 홈 하나를 {@link #KEPT} 에 두었다 */
    private boolean homeKept;

    /**
     * 앱이 뜨며 제자리를 잃은 홈을 지금 홈 안에 비켜 두었으면, 그것을 알릴 글.
     *
     * @return 사용자 글, 그런 일이 없으면 null
     */
    public String keptHome() { return homeKept ? Texts.get(R.string.install_home_kept, KEPT) : null; }

    private void recoverInterruptedSwap() {
        // 지난번 '다시 설치'가 rootfs 를 바꿔 넣다 끊겼으면, 화면이 상태를 읽기 전에 옛 rootfs·홈을 제자리로 (이름 바꾸기만, 지우기는 다음 일에서)
        try {
            Recovered r = recoverSwap(app.getFilesDir(), false);
            if (r != Recovered.NONE) Log.w(TAG, "끊긴 바꿔 넣기 복구: " + r);
            if (r == Recovered.RESTORED) LinuxRuntime.rootReplaced();
            homeKept = r == Recovered.HOME_KEPT;
        } catch (IOException e) {
            Log.e(TAG, "끊긴 바꿔 넣기 복구 실패 (옛 rootfs 는 files/linuxfs.install-old 에 남아 있음)", e);
        }
    }

    // ================= 화면이 읽는 것 =================
    /**
     * 설치 일이 도는지.
     *
     * @return 돌고 있으면 true
     */
    public boolean running() { return active; }
    /**
     * 지금 멈출 수 있는가. 받기·풀기는 멈췄다 이어서 할 수 있지만, 게스트 스크립트는 멈추면 bash 만 죽고 그 밑의 apt·dpkg 가
     * 남아 돌면서 다음 실행과 잠금을 다툰다 — 끝까지 두게 한다
     *
     * @return 일이 돌고 있고 아직 되돌릴 수 없는 곳을 넘지 않았으면 true
     */
    public boolean cancellable() { return active && !committed; }
    /**
     * 우분투를 (다시) 까는 중이고 아직 쓰던 것을 바꾸지 않아 멈출 수 있는지.
     *
     * @return 1단계가 멈출 수 있는 곳에 있으면 true
     */
    public boolean replaceStoppable() { return job == Job.BASE && cancellable(); }
    /**
     * 돌고 있거나 마지막으로 돈 일.
     *
     * @return 그 일. 한 번도 안 돌았으면 null
     */
    public Job job() { return job; }
    /**
     * 지금 하는 단계.
     *
     * @return 사람이 읽는 글 (앱의 언어 또는 게스트 스크립트가 준 글). 단계가 없으면 빈 글
     */
    public String step() { return step.get(); }
    /**
     * 지금 단계에서 한 양 ({@link #total} 과 같은 단위, 받기면 바이트).
     *
     * @return 한 양. 진행률을 모르는 단계면 0
     */
    public long done() { return done; }
    /**
     * 지금 단계의 전체 양.
     *
     * @return 전체 양. 진행률을 모르는 단계면 0
     */
    public long total() { return total; }
    /**
     * 지금 단계와 몇 % 인지 한 줄.
     *
     * @return "단계 42%" 꼴 (진행률을 모르면 단계만)
     */
    public String progress() {
        long all = total;
        return step() + (all > 0 ? " " + done * 100 / all + "%" : "");
    }
    /**
     * 마지막 일이 실패한 까닭.
     *
     * @return 사용자 글 (앱의 언어). 실패하지 않았으면 null
     */
    public String error() { Supplier<String> e = error; return e == null ? null : e.get(); }
    /**
     * 마지막 일이 끝까지 됐는지.
     *
     * @return 됐으면 true (돌고 있거나 실패했으면 false)
     */
    public boolean finishedOk() { return finishedOk; }

    /** @return 로그 칸의 줄. 두 언어 줄({@link #SEP})은 부른 스레드의 쪽으로 (폰 화면은 폰의 언어, 터미널은 영어) */
    public synchronized List<String> logLines() {
        List<String> out = new ArrayList<>(log.size());
        for (String l : log) out.add(shown(l));
        return out;
    }

    /**
     * 두 언어 줄의 가름 (U+001F). 설치 스크립트는 앱이 돌릴 때 {@code 폰의 언어 SEP 영어} 한 줄로 낸다 (guest 의 t·say).
     * 같은 일이라도 터미널로 나가는 줄은 영어, 폰의 설치 화면에 보이는 줄은 폰의 언어 (기획서 결정 128)
     */
    static final char SEP = '\u001f';

    /** @return 두 언어 줄에서 지금 스레드가 볼 쪽. 가름이 없으면 그대로 */
    static String shown(String line) {
        int i = line.indexOf(SEP);
        if (i < 0) return line;
        return Texts.terminal() ? line.substring(i + 1) : line.substring(0, i);
    }

    /** @return 폰의 언어 글과 영어 글을 한 줄로 (같으면 하나) */
    private static String both(Supplier<String> s) {
        String phone = Texts.onPhone(s::get), english = Texts.inTerminal(s::get);
        return phone.equals(english) ? phone : phone + SEP + english;
    }

    /**
     * 설치 로그 파일. 일마다 새로 쓴다.
     *
     * @return files/guest-install.log
     */
    public File logFile() { return new File(app.getFilesDir(), "guest-install.log"); }

    /**
     * 상태를 듣는 쪽을 단다 (같은 것을 두 번 달지 않는다).
     *
     * @param l 아무 스레드에서나 불린다
     */
    public void addListener(Listener l) { listeners.addIfAbsent(l); }
    /**
     * 게스트 프로그램을 띄워 쓰는 쪽을 단다 (하나만, 갈아 끼운다). PocketopActivity 가 단다.
     *
     * @param u 메인 스레드에서 불린다
     */
    public void setGuestUsers(GuestUsers u) { users = u; }
    /**
     * u 가 지금 달린 것일 때만 뗀다 (Activity 가 새로 만들어지며 먼저 단 뒤 옛 것이 떼는 순서 대비).
     *
     * @param u 떼려는 것
     */
    public void clearGuestUsers(GuestUsers u) { if (users == u) users = null; }
    /**
     * {@link #addListener} 로 단 것을 뗀다.
     *
     * @param l 단 것과 같은 객체
     */
    public void removeListener(Listener l) { listeners.remove(l); }

    /** 받은 파일을 두는 곳. 캐시 폴더가 아니다: 0.9 GB 를 받는 중에 시스템이 지우면 안 된다 */
    File downloads() { return new File(app.getFilesDir(), "guest-dl"); }

    /**
     * 앱 폴더가 있는 저장소의 남은 자리 (디버그 {@code guest free} 로 흉내 냈으면 그 값).
     *
     * @return 바이트
     */
    public long freeBytes() {
        long pretend = pretendFree;
        return pretend >= 0 ? pretend : new StatFs(app.getFilesDir().getPath()).getAvailableBytes();
    }

    /**
     * 데스크탑 설치를 시작하는 데 필요한 빈자리. 이미 받아 둔 만큼은 뺀다 (끊겼다 다시 할 때).
     *
     * @return 바이트 (적어도 1 GiB)
     */
    public long desktopFree() {
        File pack = Fetch.file(downloads(), GuestManifest.DESKTOP, ".tar.zst");
        long have = pack.isFile() ? pack.length() : new File(pack.getPath() + ".part").length();
        return Math.max(GuestManifest.STAGE2_FREE - have, 1L << 30);
    }

    /** 디버그 {@code guest free <MB>}: 폰을 채우지 않고 자리가 모자란 때를 본다. 음수면 진짜 값. 앱이 다시 뜨면 없어진다 */
    private volatile long pretendFree = -1;

    // ================= 시작 · 멈춤 =================
    /**
     * 설치 일을 뒷 스레드에서 시작한다. 시작하면 포그라운드 서비스를 띄워 프로세스를 붙잡는다.
     *
     * @param j        할 일
     * @param keepHome BASE 에서만: 이미 있는 rootfs 를 갈아 끼울 때 /home/ubuntu 를 새 rootfs 로 옮긴다 ('다시 설치'). 거짓이면 전부 지운다 ('초기화')
     * @return 시작했으면 true. 이미 다른 일(백업 포함, {@link GuestWork})이 돌고 있으면 false
     */
    public boolean start(Job j, boolean keepHome) { return start(new JobRecord(j, keepHome, 1)); }

    /**
     * {@link #start(Job, boolean)} 과 같되, 시킨 그 일의 끝을 볼 것을 준다.
     *
     * @param j        할 일
     * @param keepHome {@link #start(Job, boolean)} 의 것
     * @return 시작한 일. 이미 다른 일이 돌고 있으면 null
     */
    public synchronized GuestRun begin(Job j, boolean keepHome) { return start(j, keepHome) ? runs.get(j) : null; }

    /**
     * 그 일 가운데 마지막으로 시작한 것 (다른 길로 시작한 일의 끝을 볼 때).
     *
     * @param j 일
     * @return 도는 중이거나 끝난 일, 이 프로세스에서 시작한 적이 없으면 null
     */
    public synchronized GuestRun lastRun(Job j) { return runs.get(j); }

    /**
     * 일하다 프로세스가 죽어 남은 일이 있으면 이어서 한다. 앱이 뜰 때 한 번.
     * 쓰던 우분투가 있는 다시 설치는 바꿔 넣기가 시작된 뒤에만 이어서 한다 (남은 것은 옛것 치우기와 패키지뿐이다). 그 전이면 쓰던 우분투가
     * 그대로이니, 다시 하려면 사람이 다시 골라야 한다
     * @return 이어서 하지 않은 까닭 (사람에게 알릴 글). 이어서 하거나 남은 일이 없으면 null
     */
    public String resume() {
        File files = app.getFilesDir();
        JobRecord left = JobRecord.read(files);
        if (left == null || active) return null;
        // 되돌려진 바꿔 넣기는 표시가 이미 지워졌다 (get 의 recoverInterruptedSwap)
        boolean swapping = new File(files, SWAP_MARK).exists();
        if (left.job() == Job.BASE && !swapping && hasRootfs(files)) return giveUp(left, R.string.install_cut_before_swap);
        if (left.tries() >= JobRecord.MAX_TRIES) return giveUp(left, R.string.install_gave_up);
        Log.i(TAG, "끊긴 일을 이어서: " + left + (swapping ? " (바꿔 넣는 중이었음)" : ""));
        // 그새 사람이 다른 일을 시작했으면 기록이 남아 다음에 앱이 뜰 때 다시 본다
        if (!start(new JobRecord(left.job() == Job.BASE && swapping ? Job.REFRESH : left.job(), left.keepHome(), left.tries() + 1)))
            Log.w(TAG, "다른 일이 돌고 있어 끊긴 일을 지금은 잇지 못함: " + left);
        return null;
    }

    /**
     * 앱을 올린 뒤 깔린 우분투를 이 판에 맞춘다. 앱이 뜰 때 한 번, 뒷 스레드에서, 끊긴 일을 이은({@link #resume}) 다음에.
     * GPU 드라이버가 옛 판이면 그것만 갈아 끼우고, KWin 이 화면 버퍼를 잃어버리는 판이면 고친 것으로 바꾸고 (ADR-0084),
     * Wine 에 새 판의 몫(감싸개·FEX·글꼴)을 마저 깐다 (ADR-0071). 한 번에 하나만 돌므로 겹치면 뒤의 것이 저마다 미룬다
     */
    public void checksAfterStart() {
        for (AfterInstall a : fits) a.check();
    }

    /** 설정의 영상 하드웨어 해독이 바뀌었다: 부품을 받아 놓거나 지운다. 메인 스레드에서 불러도 된다 */
    public void videoDecodeChanged() { port.thread(video::check, "pocketop-video-check"); }

    /**
     * 설정 화면에 붙일 영상 하드웨어 해독의 형편. 기다리지 않으므로 메인 스레드에서 불러도 된다: 데몬에 이어지는지는 뒤에서 확인하고,
     * 답이 오면 {@link Listener} 로 알린다.
     *
     * @return 켰지만 지금 하드웨어로 풀지 못하는 이유나 진행. 없으면 null
     */
    public VideoDecode.Note videoDecodeNote() { return videoDecodeNote(false); }

    /** @param wait 데몬에 이어지는지 지금 확인하고 답한다 (뒷 스레드에서). 거짓이면 아는 답만 쓰고, 모르면 확인하는 중이라고 한다 */
    VideoDecode.Note videoDecodeNote(boolean wait) {
        if (!port.videoDecode()) return null;
        String note = video.note();
        if (note != null) return new VideoDecode.Note(note, false);
        if (!GuestState.read().desktopUsable()) return null;
        if (!VideoDecode.installed(LinuxRuntime.root())) return new VideoDecode.Note(Texts.get(R.string.video_decode_missing), false);
        File files = app.getFilesDir();
        String state = VideoDecode.desktopState(files);
        if (state == null) return null;
        Boolean linked = wait ? (Boolean) videoLink.ask() : videoLink.last(VideoDecode.desktopStateAt(files));
        if (Boolean.TRUE.equals(linked)) return null;
        if (!state.equals(VideoDecode.IN_USE)) return new VideoDecode.Note(Texts.get(R.string.video_decode_failing, state), false);
        return linked == null ? new VideoDecode.Note(Texts.get(R.string.video_decode_checking), true)
                : new VideoDecode.Note(Texts.get(R.string.video_decode_no_answer), false);
    }

    /**
     * 영상 하드웨어 해독의 지금 (명령 {@code video-decode status}). 데몬에 이어지는지 확인하느라 1초까지 기다릴 수 있다: 뒷 스레드에서.
     *
     * @return 한 줄, 부른 스레드의 언어로
     */
    public String videoDecode() {
        String why = io.github.gjaku1031.pocketop.capability.Capabilities.of(app).unsupported(io.github.gjaku1031.pocketop.capability.Capability.VIDEO_DECODE);
        if (why != null) return Texts.get(R.string.capability_setting_unsupported, why);
        if (!VideoDecode.on(app)) return Texts.get(R.string.video_decode_off);
        VideoDecode.Note note = videoDecodeNote(true);
        if (note != null) return note.text();
        if (!GuestState.read().desktopUsable()) return Texts.get(R.string.video_decode_no_desktop);
        // 데스크톱이 부품을 쓰고 있다고 적혀 있으면 위에서 이미 이어 보았다
        return Texts.get(VideoDecode.desktopState(app.getFilesDir()) == null ? R.string.video_decode_ready : R.string.video_decode_working);
    }

    private String giveUp(JobRecord left, int why) {
        JobRecord.clear(app.getFilesDir());
        job = left.job();
        error = ShownText.of(why)::get;
        work.fail(job.title(), error());
        Log.w(TAG, left + ": 이어서 하지 않음 (" + error() + ")");
        changed();
        return job.title() + ": " + error();
    }

    /** 다시 설치가 치울 rootfs 가 있다. 망가져 띄울 수 없는 것({@link LinuxRuntime#available})도 홈이 들어 있으니 있는 것이다 */
    static boolean hasRootfs(File files) { return new File(files, "linuxfs").exists(); }

    /**
     * 다시 설치하면 지워지는 우분투가 있는지 (허용 모달의 글). 지우는 쪽과 같은 기준이다.
     *
     * @return files/linuxfs 가 있으면 true (망가져 띄울 수 없는 것도)
     */
    public boolean replaces() { return hasRootfs(app.getFilesDir()); }

    /**
     * 일을 줄에 세우고 일꾼에서 돌린다. 한 번에 하나만.
     *
     * @param rec 할 일
     * @return 시작했다. 다른 일이 돌고 있으면 false
     */
    synchronized boolean start(JobRecord rec) {
        Job j = rec.job();
        if (active) return false;
        keepAlive.run();   // active 를 올리기 전에: 여기서 예외가 나도 '도는 중'으로 박히지 않게
        if (!work.take(j.title)) return false;
        active = true;
        job = j;
        stop = committed = false;
        error = null;
        finishedOk = false;
        step = NO_STEP;
        done = total = 0;
        log.clear();
        GuestRun mine = new GuestRun();
        runs.put(j, mine);
        worker.execute(() -> run(rec, mine));
        return true;
    }

    /**
     * 디버그 인텐트 {@code debug guest <sub>} (docs/DEBUGGING.md): 설치·복구를 adb 로 돌리고 본다. 사람이 까는 길은 설치 가이드다.
     * status | base(우분투가 없을 때만) | refresh | desktop | reinstall [wipe] | cancel | free <MB>|off (남은 자리 흉내).
     * reinstall 은 이미 깔린 우분투를 공식 base 부터 다시 (예전 설치 화면의 '다시 설치' = 홈 유지, wipe 면 '초기화' = 전부 지움).
     * 게스트가 망가져 게스트의 pocketop 명령을 쓸 수 없을 때 adb 로 고치는 길이다. release 종류에서는 개발자 옵션을 켜야 돈다 (ADR-0039)
     *
     * @param command 낱말들 (예: "reinstall wipe")
     * @return 답 한 줄 (로그로 나가고 화면에는 보이지 않는다)
     */
    @NotShown("디버그 인텐트 gui guest 의 답. status 의 글은 따로 옮긴다")
    public String debug(String command) {
        String[] w = command.trim().split("\\s+");
        String sub = w[0];
        switch (sub) {
            case "status": return status();
            case "base":
                if (replaces()) return "실패: 우분투가 이미 있음 (다시 설치는 guest reinstall [wipe])";
                return start(Job.BASE, false) ? "1단계 시작" : "실패: 이미 도는 중 (" + status() + ")";
            case "refresh": return start(Job.REFRESH, false) ? "pocketop-guest-setup 시작" : "실패: 이미 도는 중 (" + status() + ")";
            case "desktop": return start(Job.DESKTOP, false) ? "2단계 시작" : "실패: 이미 도는 중 (" + status() + ")";
            case "reinstall": {
                boolean wipe = w.length > 1 && w[1].equals("wipe");
                if (w.length > 1 && !wipe) return "모르는 값: " + w[1] + " (reinstall 은 홈 유지, reinstall wipe 는 전부 지움)";
                if (freeBytes() < GuestManifest.STAGE1_FREE) return "실패: 저장 공간이 모자람 (" + (GuestManifest.STAGE1_FREE >> 20) + " MB 필요)";
                return start(Job.BASE, !wipe) ? (wipe ? "초기화 시작 (홈까지 전부 지우고 새로)" : "다시 설치 시작 (/home/ubuntu 유지)")
                        : "실패: 이미 도는 중 (" + status() + ")";
            }
            case "cancel":
                if (!cancellable()) return "실패: 지금은 멈출 수 없음 (" + status() + ")";
                cancel();
                return "멈춤 요청";
            case "free":
                try {
                    pretendFree = w.length < 2 || w[1].equals("off") ? -1 : Long.parseLong(w[1]) << 20;
                } catch (NumberFormatException e) {
                    return "쓰는 법: guest free <MB> | off";
                }
                changed();
                return "남은 자리 " + (freeBytes() >> 20) + " MB" + (pretendFree < 0 ? "" : " (흉내)");
            default: return "모르는 값: " + sub + " (status·base·refresh·desktop·reinstall [wipe]·cancel·free)";
        }
    }

    /** 한 줄 상태: 디스크의 설치 표시 + 지금 도는 일 */
    String status() {
        GuestState g = GuestState.read();
        StringBuilder sb = new StringBuilder();
        String missing = Texts.get(R.string.install_missing), cut = Texts.get(active ? R.string.job_doing : R.string.install_interrupted), oldWay = Texts.get(R.string.install_old_way);
        sb.append(Texts.get(R.string.install_status, !g.installed ? missing : g.stage1Interrupted() ? cut : g.base == null ? oldWay : g.base,
                g.rev, g.wantedRev, g.desktopDone() ? g.desktop : g.desktopInterrupted() ? cut : g.desktopUnpacked ? oldWay : missing));
        if (active) {
            sb.append(Texts.get(R.string.install_status_running, job, step()));
            if (total > 0) sb.append(' ').append(done * 100 / total).append('%');
        } else if (job != null) {
            sb.append(Texts.get(R.string.install_status_last, job))
                    .append(error != null ? Texts.get(R.string.install_status_failed, error()) : finishedOk ? Texts.get(R.string.install_status_ok) : "");
        }
        for (AfterInstall a : fits) {
            String note = a.note();
            if (note != null) sb.append('\n').append(note);
        }
        return sb.toString();
    }

    /**
     * 멈춘다. 받던 파일은 남아 다음에 이어받는다. 도는 게스트 프로그램은 죽인다.
     *
     * @return 멈춤을 받아들였으면 true. 멈출 수 없으면({@link #cancellable}) false
     */
    public synchronized boolean cancel() {
        if (!cancellable()) return false;
        stop = true;
        Process p = guestProcess;
        if (p != null) p.destroy();
        return true;
    }

    /**
     * 다시 설치를 멈춘다: 쓰던 우분투는 그대로다.
     *
     * @return 멈췄으면 true. 이미 바꿔 넣기 시작했거나 다른 일이 돌면 false
     */
    public synchronized boolean cancelReplace() { return replaceStoppable() && cancel(); }

    /** 여기부터는 멈추지 않는다. 멈추라는 말이 먼저 왔으면 던진다: 받아들인 멈춤 뒤에 바꿔 넣는 일이 없게 한 잠금 안에서 */
    synchronized void noReturn() throws IOException {
        checkStop();
        committed = true;
    }

    private void run(JobRecord rec, GuestRun mine) {
        Job j = rec.job();
        try (PrintWriter w = new PrintWriter(new FileOutputStream(logFile(), false), true)) {
            logFile = w;
            rec.write(app.getFilesDir());
            line("== " + Texts.get(R.string.install_begin, j, io.github.gjaku1031.pocketop.BuildConfig.VERSION_NAME));
            Recovered r = recoverSwap(app.getFilesDir(), true);
            if (r != Recovered.NONE) line("   " + Texts.get(R.string.install_recovered, r));
            if (r == Recovered.HOME_KEPT) line("   " + Texts.get(R.string.install_home_kept, KEPT));
            List<String> stale = Fetch.prune(downloads(), GuestManifest.BASE, GuestManifest.DESKTOP, GuestManifest.DEBS, GuestManifest.TURNIP);
            if (!stale.isEmpty()) line("   " + Texts.get(R.string.install_pruned, stale));
            if (r == Recovered.RESTORED) {
                LinuxRuntime.rootReplaced();
                // 화면은 rootfs 가 없는 것을 보고 이 일을 골랐다: 되돌린 rootfs 위에 그대로 하면 그것을 지울 수 있다 ('우분투 설치'는 홈을 남기지 않는다)
                throw new ShownFailure(() -> Texts.get(R.string.install_restored));
            }
            switch (j) {
                case BASE: base(rec); break;
                case REFRESH:
                    guestSetup();
                    driver.afterRefresh();
                    kwin.along();
                    break;
                case DESKTOP:
                    desktop();
                    kwin.along();
                    wine.withDesktop();
                    break;
                case DRIVER: case KWIN: case WINE_FINISH: case VIDEO_DECODE: fit(j).run(); break;
                case DESKTOP_REMOVE:
                    step(ShownText.of(R.string.install_removing_desktop));
                    guest("/usr/local/sbin/pocketop-desktop-remove");
                    break;
            }
            finishedOk = true;
            line("== " + both(ShownText.of(R.string.install_end)::get));
            onMain(GuestUsers::installed, null);
        } catch (Fetch.Cancelled e) {
            error = ShownText.of(R.string.install_stopped)::get;
            line("== " + both(error));
        } catch (Exception e) {
            // 화면 글은 사용자 말로, 예외 원문은 로그와 아래 설치 로그 줄에만
            error = stop ? ShownText.of(R.string.install_stopped)::get : () -> FailureText.text(e);
            Log.e(TAG, j + " 실패", e);
            line("!! " + both(error));   // 이 로그 칸·guest-install.log 도 화면에 보인다: 사용자 글로, 원문은 위 Log.e 에
        } finally {
            AfterInstall own = fit(j);
            if (own != null) own.release();
            if (j == Job.BASE && !finishedOk) dropFresh();
            JobRecord.clear(app.getFilesDir());
            logFile = null;
            guestProcess = null;
            step = NO_STEP;
            total = 0;
            // 자리를 비우면 다른 일이 시작하며 error 를 지운다: 그 전에 읽어 둔다
            Supplier<String> why = finishedOk ? null : error != null ? error : () -> FailureText.text(null);
            String failure = why == null ? null : why.get();
            List<String> said;
            synchronized (this) { said = new ArrayList<>(log); }
            active = false;
            if (error != null) work.fail(j.title(), error());
            work.free();
            mine.end(why, said);   // 자리를 비운 뒤에: 기다리던 명령이 데스크탑을 바로 다시 열 수 있게
            changed();
            // 이 일 때문에 미룬 것. 자리를 비운 뒤라야 줄을 잡을 수 있다. 드라이버는 미루지 않고 다음에 앱이 뜰 때 다시 본다
            wine.jobEnded(j, failure);
            kwin.jobEnded(j, failure);
            video.jobEnded(j, failure);
        }
    }

    /** @return 그 일을 맡은 맞추기. 설치 1·2단계처럼 맞추기가 아니면 null */
    private AfterInstall fit(Job j) {
        for (AfterInstall a : fits) if (a.job() == j) return a;
        return null;
    }

    /** 넣지 못한 새 rootfs 를 치운다 (수백 MB): 멈춘 사람이 다시 하지 않으면 남기 때문이다 */
    private void dropFresh() {
        try {
            deleteTree(new File(app.getFilesDir(), NEW));
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "만들던 rootfs 를 지우지 못함 (다음 설치가 지운다)", e);
        }
    }

    // ================= 1단계 =================
    private void base(JobRecord rec) throws IOException {
        needFree(GuestManifest.STAGE1_FREE);
        boolean keepHome = rec.keepHome();
        File files = app.getFilesDir();
        File root = LinuxRuntime.root(), fresh = new File(files, NEW), old = new File(files, OLD);
        File tar = Fetch.file(downloads(), GuestManifest.BASE, ".tar.gz");
        fetch(GuestManifest.BASE, tar, ShownText.of(R.string.install_get_base));

        step(ShownText.of(R.string.install_unpack_base));
        deleteTree(fresh);
        // run() 의 recoverSwap 이 끊긴 바꿔 넣기를 마무리했으니 남은 linuxfs.install-old 는 찌꺼기다. 표시가 남았거나 홈이 들어 있으면 지우지 않는다
        if (!new File(files, SWAP_MARK).exists() && !exists(home(old))) deleteTree(old);
        try (CountingStream raw = new CountingStream(new FileInputStream(tar));
             InputStream gz = new GZIPInputStream(raw, 1 << 16)) {
            total = tar.length();
            TarExtract.Result r = TarExtract.extract(gz, fresh, false, null, (bytes, entries) -> progress(raw.count, tar.length()));
            line("   " + r);
        }
        checkStop();

        step(ShownText.of(R.string.install_patching));
        // ADR-0004 의 divert 와 같은 모양으로: 원본은 *.distrib, 패치본은 제자리. pocketop-glibc-patch 가 다음부터 이 원본을 본다
        for (String rel : GlibcPatch.FILES) {
            File f = new File(fresh, rel);
            Files.copy(f.toPath(), new File(fresh, rel + ".distrib").toPath());
        }
        int patched = GlibcPatch.ensure(fresh);
        // 한 군데도 못 고쳤으면 패치 규칙이 이 glibc 와 맞지 않는 것: 그대로 띄우면 seccomp 에 죽는다
        if (patched == 0) throw new ShownFailure(() -> Texts.get(R.string.install_patch_failed));
        line("   " + Texts.get(R.string.install_patched, patched));
        List<String> put = GuestFiles.sync(assets(), fresh, null);
        line("   " + Texts.get(R.string.install_files_put, put.size()));
        if (!new File(fresh, LinuxRuntime.HOOK).isFile()) throw new ShownFailure(() -> Texts.get(R.string.install_no_hook));
        mkdirs(new File(fresh, "etc/droiddeck/empty"));
        mkdirs(new File(fresh, "var/lib/pocketop"));
        mkdirs(new File(fresh, "home/" + LinuxRuntime.USER));
        // 안드로이드에는 /etc/resolv.conf 가 없다. 보통의 이름 찾기는 훅이 앱에 묻고 (GuestNames), 이 파일은 DNS 서버에 직접 묻는 프로그램(dig 등)이 읽는다
        File resolv = new File(fresh, "etc/resolv.conf");
        Files.deleteIfExists(resolv.toPath());
        Files.write(resolv.toPath(), "nameserver 1.1.1.1\nnameserver 8.8.8.8\n".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(fresh, "var/lib/pocketop/base").toPath(), (GuestManifest.BASE.name + "\n").getBytes(StandardCharsets.UTF_8));

        noReturn();
        step(ShownText.of(R.string.install_swapping));
        // 옛 rootfs 를 linuxfs.install-old 로 치우고 새것을 넣는 사이에 앱이 죽거나 홈 옮기기가 실패해도
        // 옛 rootfs(홈)를 잃지 않게, 무엇을 하던 중인지 표시(SWAP_MARK)를 먼저 남긴다 → 다음에 recoverSwap 이 되돌리거나 마무리한다
        boolean hadOld = hasRootfs(files);
        File mark = new File(files, SWAP_MARK);
        try {
            if (hadOld) {
                stopGuest(root);
                // 이름 바꾸기보다 먼저 디스크에 닿아야 한다: 전원이 나가 표시가 비거나 없으면 무엇을 하던 중인지 모른다
                GuestFiles.writeSynced(mark, (keepHome ? KEEP_HOME : WIPE).getBytes(StandardCharsets.UTF_8));
                GuestFiles.syncDir(files);
                if (!root.renameTo(old)) {
                    Files.delete(mark.toPath());
                    throw new ShownFailure(() -> Texts.get(R.string.install_move_old_failed));
                }
            }
            if (!fresh.renameTo(root)) {
                if (hadOld) recoverSwap(files, false);   // 옛 rootfs 를 바로 되돌린다
                throw new ShownFailure(() -> Texts.get(R.string.install_put_failed));
            }
            if (hadOld) {
                if (keepHome && moveHome(old, root, true) != Recovered.NONE) line("   " + Texts.get(R.string.install_home_moved));
                deleteTree(old);
            }
            LinuxRuntime.rootReplaced();
            // 이 뒤에 끊기면 남은 것은 이것뿐이다. 표시를 지우기 전에 적는다: 둘 다 없는 틈에 끊기면 바꾸기 전으로 읽힌다
            new JobRecord(Job.REFRESH, true, rec.tries()).write(files);
            if (hadOld) Files.delete(mark.toPath());
        } finally {
            // 새 rootfs 에서 다시 띄운다 (로컬 셸은 bash 로 바로)
            if (hadOld) resumeGuest();
        }
        tar.delete();

        guestSetup();
    }

    /**
     * rootfs 를 갈아 끼우기 직전에 (다시 설치, 백업의 복원): 쓰는 쪽을 멈추고 그 안의 프로그램이 모두 끝난 것을 확인한다. 도는 채로 갈아 끼우면
     * 지워진 파일을 쥐고 있다가 새 rootfs 의 다른 라이브러리를 띄워 죽거나 새 홈에 옛 설정을 쓴다. 끝나지 않는 것이 있으면 던진다.
     * 짝은 {@link #resumeGuest} (던졌을 때도 부른다)
     *
     * @param root 갈아 끼울 rootfs (그 안에서 도는 프로그램을 찾는다)
     * @throws IOException 끝나지 않은 게스트 프로그램이 있거나 기다리다 끊겼다 ({@link ShownFailure})
     */
    public void stopGuest(File root) throws IOException {
        ubuntuOff.run();
        onMain(GuestUsers::stop, Texts.get(R.string.install_users_stopped));
        try {
            java.util.Set<Integer> left = new GuestStop(java.nio.file.Paths.get("/proc"), root, android.os.Process::sendSignal, Thread::sleep).await();
            if (left.isEmpty()) return;
            Log.w(TAG, "끝나지 않은 게스트 프로그램: " + left);
            throw new ShownFailure(() -> Texts.get(R.string.install_guest_alive, left.size()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("게스트가 끝나기를 기다리다 끊김", e);
        }
    }

    /** {@link #stopGuest} 로 멈춘 쪽을 지금의 rootfs 에서 다시 띄운다 */
    public void resumeGuest() { onMain(GuestUsers::resume, null); }

    /** 새 rootfs 를 만드는 곳 (files/ 기준) */
    private static final String NEW = "linuxfs.new";
    /** 1단계가 옛 rootfs 를 바꿔 넣는 중이라는 표시 (files/ 기준). 내용은 {@link #KEEP_HOME} 또는 {@link #WIPE} */
    static final String SWAP_MARK = "linuxfs.swap";
    /** 바꿔 넣는 동안 옛 rootfs 를 두는 곳 (files/ 기준). Backup 의 가져오기가 쓰는 linuxfs.old 와 겹치지 않게 따로 */
    static final String OLD = "linuxfs.install-old";
    static final String KEEP_HOME = "keep-home", WIPE = "wipe";

    /** {@link #recoverSwap} 가 한 일 */
    enum Recovered { NONE, RESTORED, HOME_MOVED, HOME_KEPT, FINISHED }

    /**
     * 홈이 둘일 때 하나를 두는 폴더 (지금 홈 바로 아래). 홈 안이라 사람 눈에 띄고, 백업과 다음 '홈 유지' 도 따라간다.
     * 앱은 지우지 않는다: 자리를 되찾는 것은 사람이 정한다
     */
    static final String KEPT = "recovered-home";

    /**
     * 바꿔 넣기(1단계의 '제자리에 넣는 중')가 끊긴 자리를 정리한다. 표시({@link #SWAP_MARK})도 옛 rootfs 도 없으면 아무것도 하지 않는다.
     * 우분투가 없고 옛 rootfs 만 남았으면 표시를 잃은 것으로 보고 되돌린다.
     * 홈을 버리는 것은 표시에 {@link #WIPE} 가 또렷할 때뿐이다: 비었거나 모르는 글이면 '홈 유지' 로 본다.
     * <ul>
     * <li>새 rootfs 가 아직 제자리에 없다 → 옛 rootfs(linuxfs.install-old)를 linuxfs 로 되돌린다 ({@link Recovered#RESTORED}).</li>
     * <li>새 rootfs 가 들어갔고 '초기화'가 아니었다 (표시가 없는 것도) → 옛 홈을 새 rootfs 로 옮긴다. {@code finish} 면 옛 rootfs 를 지우고 표시도 지운다.
     * 새 홈에도 파일이 있으면 둘 다 남긴다 ({@link Recovered#HOME_KEPT}).</li>
     * </ul>
     * 이름 바꾸기는 같은 폴더(files/) 안이라 바로 끝난다. 지우기(수 GB)는 {@code finish} 일 때만 — 설치 스레드에서.
     */
    static Recovered recoverSwap(File files, boolean finish) throws IOException {
        File mark = new File(files, SWAP_MARK), root = new File(files, "linuxfs"), old = new File(files, OLD);
        boolean hasOld = Files.exists(old.toPath(), LinkOption.NOFOLLOW_LINKS), hasRoot = Files.exists(root.toPath(), LinkOption.NOFOLLOW_LINKS);
        if (!mark.isFile()) {
            // 가져오기도 바꾸는 동안 잠깐 우분투를 비운다: 그때는 ImportSwap 이 제 것을 되돌린다
            if (!hasOld || ImportSwap.pending(files)) return Recovered.NONE;
            if (hasRoot) {
                Recovered r = moveHome(old, root, false);
                if (!finish) return r;
                deleteTree(old);
                return r == Recovered.NONE ? Recovered.FINISHED : r;
            }
            if (!old.renameTo(root)) throw new ShownFailure(() -> Texts.get(R.string.install_put_back_failed));
            return Recovered.RESTORED;
        }
        String what = new String(Files.readAllBytes(mark.toPath()), StandardCharsets.UTF_8).trim();
        if (!hasRoot) {
            if (hasOld && !old.renameTo(root)) throw new ShownFailure(() -> Texts.get(R.string.install_put_back_failed));
            Files.delete(mark.toPath());
            return hasOld ? Recovered.RESTORED : Recovered.FINISHED;
        }
        Recovered moved = hasOld && !what.equals(WIPE) ? moveHome(old, root, what.equals(KEEP_HOME)) : Recovered.NONE;
        if (!finish) return moved;
        if (hasOld) deleteTree(old);
        Files.delete(mark.toPath());
        return moved == Recovered.NONE ? Recovered.FINISHED : moved;
    }

    /**
     * 옛 rootfs 의 /home/ubuntu 를 새 rootfs 로 (새 rootfs 의 홈은 보통 방금 만든 빈 폴더다). 새 홈에도 파일이 있으면 한쪽을 {@link #KEPT} 로 비켜 둔다.
     * @param sure '홈 유지' 로 바꾸던 중이 또렷하다: 옛 홈이 제자리로 간다. 아니면 지금 쓰는 새 홈을 그대로 두고 옛 홈을 비켜 둔다
     * @return 한 일. 옛 홈이 없으면(이미 옮김) {@link Recovered#NONE}
     */
    private static Recovered moveHome(File oldRoot, File newRoot, boolean sure) throws IOException {
        File oldHome = home(oldRoot), home = home(newRoot);
        if (!oldHome.isDirectory()) return Recovered.NONE;
        // File.delete 는 빈 폴더만 지운다
        boolean both = exists(home) && !home.delete();
        if (both && !sure) {
            if (oldHome.delete()) return Recovered.NONE;
            rename(oldHome, keptIn(home));
        } else {
            // 비켜 둘 것을 옛 홈 안에 먼저 넣는다: 여기서 끊기면 다음에 옛 홈만 옮기면 된다
            if (both) rename(home, keptIn(oldHome));
            mkdirs(home.getParentFile());
            rename(oldHome, home);
        }
        // 부른 쪽이 곧 옛 rootfs 를 지운다: 옮긴 것이 먼저 디스크에 닿아야 전원이 나가도 홈이 어느 한쪽에는 있다
        if (both) GuestFiles.syncDir(home);
        GuestFiles.syncDir(home.getParentFile());
        GuestFiles.syncDir(oldHome.getParentFile());
        return both ? Recovered.HOME_KEPT : Recovered.HOME_MOVED;
    }

    private static File home(File root) { return new File(root, "home/" + LinuxRuntime.USER); }

    private static boolean exists(File f) { return Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS); }

    private static void rename(File from, File to) throws IOException {
        if (!from.renameTo(to)) throw new ShownFailure(() -> Texts.get(R.string.install_move_home_failed));
    }

    /** 그 홈 안에서 아직 없는 {@link #KEPT} 이름 (있으면 -2, -3 …) */
    private static File keptIn(File home) {
        File to = new File(home, KEPT);
        for (int i = 2; exists(to); i++) to = new File(home, KEPT + "-" + i);
        return to;
    }

    /** 게스트 안에서 pocketop-guest-setup (패키지·로캘). 여러 번 돌려도 된다 */
    private void guestSetup() throws IOException {
        if (!LinuxRuntime.available()) throw new ShownFailure(() -> Texts.get(R.string.install_need_ubuntu));
        step(ShownText.of(R.string.install_packages));
        guest("/usr/local/sbin/pocketop-guest-setup");
        LinuxRuntime.reset();
    }

    // ================= 2단계 =================
    private void desktop() throws IOException {
        if (!GuestState.read().stage1Done()) throw new ShownFailure(() -> Texts.get(R.string.install_need_stage1));
        File root = LinuxRuntime.root();
        File pack = Fetch.file(downloads(), GuestManifest.DESKTOP, ".tar.zst"), turnip = Fetch.file(downloads(), GuestManifest.TURNIP, ".zip");
        File debs = Fetch.file(downloads(), GuestManifest.DEBS, ".tar.zst");
        // 이미 깐 데스크탑을 다시 깔 때: 그대로 두는 판의 드라이버가 있으면 바꾸지 않는다
        boolean keepDriver = TurnipUpdate.kept(TurnipUpdate.installed(root)) && new File(root, TurnipUpdate.LIB).isFile();
        needFree(desktopFree());
        if (!keepDriver) fetch(GuestManifest.TURNIP, turnip, ShownText.of(R.string.install_get_gpu));
        fetch(GuestManifest.DEBS, debs, ShownText.of(R.string.install_get_mesa));
        fetch(GuestManifest.DESKTOP, pack, ShownText.of(R.string.install_get_desktop));

        // 깔린 데스크탑에서 사람이 손으로 지운 앱을 팩을 풀기 전에 적는다 (결정 104): 풀고 나면 비었던 자리가 다시 차서 알 수 없다
        guest(false, "/usr/local/sbin/pocketop-removed-apps", "sync");
        step(ShownText.of(R.string.install_unpack_desktop));
        DesktopPack.clearAside(root);
        // zstd 는 Java 에 없다: 1단계가 깐 게스트 zstd 가 풀어 주는 tar 를 앱이 읽는다 (게스트는 files/ 를 같은 경로로 본다)
        ProcessBuilder pb = port.unzstd(pack);
        pb.redirectError(ProcessBuilder.Redirect.to(new File("/dev/null")));
        Process p = pb.start();
        guestProcess = p;
        try (InputStream in = p.getInputStream()) {
            total = 0;
            TarExtract.Result r = TarExtract.extract(in, root, true, DesktopPack.RULE, (bytes, entries) -> {
                step = ShownText.of(R.string.install_unpack_desktop_n, entries)::get;
                changed();
            });
            line("   " + r);
        } catch (IOException e) {
            p.destroy();
            throw e;
        }
        int code = waitFor(p);
        guestProcess = null;
        if (code != 0) throw new IOException("zstd 가 실패함 (" + code + ")");
        checkStop();

        if (!keepDriver) driver.put(turnip);

        step(ShownText.of(R.string.install_finish_desktop));
        // 게스트는 files/ 를 같은 경로로 본다
        guest("/usr/local/sbin/pocketop-desktop-install", GuestManifest.DESKTOP.name, debs.getPath());
        pack.delete();
        debs.delete();
        turnip.delete();
    }

    // ================= 깔린 뒤 맞추기 (AfterInstall) =================
    /**
     * Windows 프로그램 준비({@link Job#WINE_FINISH})와 KWin 바꾸기({@link Job#KWIN}) 동안 데스크탑을 붙잡는 쪽 (조립이 단다: 모니터 앱 module 의 hold·release).
     * 까닭: 마무리가 apt 로 패키지를 깔고 감싸개를 잇는 동안 사람의 apt·Wine 프로그램과 겹치지 않게, KWin 은 반쯤 바뀐 채로 뜨지 않게
     */
    public interface DesktopGate {
        /**
         * 데스크탑을 내린 채 둔다. 아무 스레드
         *
         * @param why 붙잡는 일 ({@link Job#WINE_FINISH} 나 {@link Job#KWIN}). 모니터의 안내가 이것을 따른다
         */
        void close(Job why);
        /**
         * 그 일이 붙잡은 것만 푼다. 아무 스레드, 여러 번 불려도 된다
         *
         * @param why {@link #close} 에 준 일
         */
        void open(Job why);
        /** 데스크톱이 떠 있어 미뤘다: 꺼 둔 데스크톱을 다시 띄우기 직전에 {@link #beforeDesktop} 을 불러 달라. 아무 스레드 */
        void deferToDesktop();
    }

    private static volatile DesktopGate gate = new DesktopGate() {
        @Override public void close(Job why) { }
        @Override public void open(Job why) { }
        @Override public void deferToDesktop() { }
    };

    /**
     * 데스크탑 관문을 단다: Windows 프로그램 준비가 데스크탑을 내리고 붙잡는 길.
     *
     * @param g 앱이 뜰 때 한 번 (PocketopApp)
     */
    public static void desktopGate(DesktopGate g) { gate = g; }

    /** @return 그 일 동안 데스크탑을 붙잡고 푸는 짝. 끝·실패·나중에·시간 한도 가운데 먼저 온 것이 푼다 */
    static DesktopHold holdFor(Job why) { return new DesktopHold(() -> gate.close(why), () -> gate.open(why)); }

    /** 데스크톱이 떠 있어 미뤘다: 다시 띄우기 직전에 {@link #beforeDesktop} 을 불러 달라고 한다 */
    static void deferToDesktop() { gate.deferToDesktop(); }

    /**
     * 사람이 '다시 시도' 를 눌렀다 (상시 알림·명령 {@code wine finish}): 이 판의 횟수와 '나중에' 를 따지지 않는다
     * @return 시작하지 못한 까닭 (사람에게 보일 글), 시작했으면 null
     */
    public String wineFinishRetry() { return wine.retry(); }

    /**
     * 꺼 둔 데스크탑을 다시 띄우기 직전 (모니터 앱 module 의 open, 메인 스레드): 미뤄 둔 KWin 바꾸기나 마무리가 있으면 지금 시작해 데스크탑을 붙잡는다.
     * 둘 다 있으면 KWin 이 먼저다 (받아 두어 짧다). 남은 하나는 다음에 띄울 때 한다.
     * 데스크탑은 방금 꺼졌으므로 떠 있는지는 다시 보지 않는다 (메인 스레드에서 /proc 을 훑지 않는다)
     * @return 시작했다 (데스크탑은 끝난 뒤 열린다)
     */
    public boolean beforeDesktop() {
        for (AfterInstall a : fits) if (a.beforeDesktop()) return true;
        return false;
    }

    /**
     * '나중에' (상시 알림·명령 {@code wine later}): 데스크탑을 바로 연다. 도는 스크립트는 끊지 않고 끝까지 간다
     * (apt·dpkg 를 중간에 끊으면 잠금과 반쯤 깐 패키지가 사람의 apt 에 남는다: 우분투 갱신·데스크톱 설치를 화면에서 멈추지 않는 것과 같은 까닭).
     * @return 붙잡고 있던 데스크탑을 열었다
     */
    public boolean wineFinishLater() { return wine.later(); }

    /** @return Windows 프로그램 준비가 돌며 데스크탑을 붙잡고 있다 ('나중에' 를 누를 수 있다) */
    public boolean wineFinishHolding() { return wine.holding(); }

    /**
     * Windows 프로그램 준비가 지금 도는지.
     *
     * @return {@link Job#WINE_FINISH} 가 돌고 있으면 true
     */
    public boolean wineFinishing() { return wine.finishing(); }

    /**
     * Wine 이 깔렸는데 Windows 프로그램 준비가 안 됐고 지금 돌지도 않는지: 그러면 '다시 시도' 를 권한다 (안 됨·망 없음·이 판에서 그만둠).
     *
     * @return 권할 때면 true
     */
    public boolean wineFinishNeeded() { return wine.needed(); }

    // ================= 도구 =================
    private interface UsersCall { void call(GuestUsers u); }

    /** 달린 {@link GuestUsers} 를 메인 스레드에서 부르고 끝나기를 기다린다 (5초까지) */
    private void onMain(UsersCall c, String what) {
        GuestUsers u = users;
        if (u == null) return;
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                c.call(u);
            } catch (RuntimeException e) {
                Log.w(TAG, "게스트 쓰는 쪽 부르기 실패", e);
            } finally {
                done.countDown();
            }
        });
        try {
            boolean ok = done.await(5, java.util.concurrent.TimeUnit.SECONDS);
            if (what == null) return;
            line("   " + (ok ? what : Texts.get(R.string.install_users_no_answer, what)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** @param r 줄 밖에서 할 일 (받기). 설치 일과 같은 Executor 에서 돈다 */
    void spawn(Runnable r) { worker.execute(r); }

    /** 도는 일 안에서 받는다: 진행률이 보이고 멈출 수 있다. @param what 단계의 이름 */
    void fetch(GuestManifest.Pin pin, File dest, ShownText what) throws IOException {
        step(what);
        total = pin.size;
        Fetch.download(pin, dest, this::progress, () -> stop, 3000);
        line("   " + Texts.get(R.string.install_got, pin.name, pin.size));
    }

    /** 게스트 스크립트를 돌리고 나오는 글을 로그로. "== " 로 시작하는 줄은 단계 이름이 된다. 돌기 시작하면 그만둘 수 없다 */
    private void guest(String script, String... args) throws IOException {
        guest(true, script, args);
    }

    /** @param commit 거짓이면 그만두기를 막지 않는다: 끊겨도 되는 짧은 일 */
    private void guest(boolean commit, String script, String... args) throws IOException {
        int code = guestCode(commit, script, args);
        if (code != 0) throw new ScriptFailed(script, code);
    }

    /** 게스트 스크립트가 0 이 아닌 값으로 끝났다. 글을 번호로 쥐어 꺼내는 쪽의 언어로 보인다 ({@link #error}) */
    static final class ScriptFailed extends ShownFailure {
        ScriptFailed(String script, int code) { super(() -> Texts.get(R.string.install_script_failed, script.substring(script.lastIndexOf('/') + 1), code)); }
    }

    /**
     * {@link #guest} 와 같되 끝 코드를 돌려준다
     * @param commit 거짓이면 그만두기를 막지 않는다
     * @param script 게스트의 스크립트 경로
     * @param args 스크립트에 줄 인자
     * @return 스크립트의 끝 코드
     */
    int guestCode(boolean commit, String script, String... args) throws IOException {
        String[] argv = new String[args.length + 1];
        argv[0] = script;
        System.arraycopy(args, 0, argv, 1, args.length);
        ProcessBuilder pb = port.script(argv);
        pb.redirectErrorStream(true);
        pb.redirectInput(ProcessBuilder.Redirect.from(new File("/dev/null")));
        if (commit) noReturn();
        else checkStop();
        changed();
        Process p = pb.start();
        guestProcess = p;
        total = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) {
                if (l.startsWith("== ")) stepLine(l.substring(3));
                else line(l);
            }
        }
        try {
            return waitFor(p);
        } finally {
            guestProcess = null;
        }
    }

    private int waitFor(Process p) throws IOException {
        try {
            return p.waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            p.destroy();
            throw new IOException("기다리다 끊김");
        }
    }

    private void needFree(long need) throws IOException {
        long free = freeBytes();
        if (free < need) throw new ShownFailure(() -> Texts.get(R.string.install_no_space, need >> 20, free >> 20));
    }

    private void checkStop() throws IOException { if (stop) throw new Fetch.Cancelled(); }

    private GuestFiles.Source assets() { return port::asset; }

    static void mkdirs(File d) throws IOException {
        if (!d.isDirectory() && !d.mkdirs()) throw new IOException("폴더를 만들지 못함: " + d);
    }

    /**
     * 심링크를 따라가지 않고 폴더째 지운다 (rootfs 안의 링크는 /sdcard 같은 호스트를 가리킬 수 있다). 쓰기 권한 없는 폴더(0555) 안도.
     * 셸의 find·chmod·rm 으로 ({@link Trees}): rootfs 에는 이름이 UTF-8 이 아닌 파일이 있어 Java 로 돌면 abort 하거나 그 이름을 잃는다 (F-30)
     */
    static void deleteTree(File f) throws IOException { Trees.removeTree(f); }

    /** @param s 지금부터 하는 단계의 이름. 화면과 설치 로그에 보인다 */
    void step(ShownText s) { step(s::get); }

    /** @param s 설치 스크립트가 낸 단계 줄 ({@code == } 뒤). 두 언어 줄이면 꺼내는 스레드가 고른다 */
    private void stepLine(String s) {
        step = () -> shown(s);
        done = total = 0;
        Log.i(TAG, s.replace(SEP, '|'));
        line("== " + s.replace(String.valueOf(SEP), SEP + "== "));
    }

    private void step(Supplier<String> s) {
        step = s;
        done = total = 0;
        Log.i(TAG, s.get());
        line("== " + both(s));
    }

    private void progress(long d, long t) {
        done = d;
        total = t;
        changed();
    }

    /** @param l 로그 칸의 한 줄. 두 언어 줄({@link #SEP})이면 그대로 쥐고, 파일에는 폰의 언어 쪽만 쓴다 */
    synchronized void line(String l) {
        log.addLast(l);
        while (log.size() > LOG_LINES) log.removeFirst();
        PrintWriter w = logFile;
        if (w != null) w.println(Texts.onPhone(() -> shown(l)));
        changed();
    }

    void changed() { for (Listener l : listeners) l.onChanged(); }

    /** 압축 파일에서 읽은 바이트 수 (푸는 진행률). 푸는 동안에도 멈출 수 있게 읽을 때마다 본다 */
    private final class CountingStream extends FilterInputStream {
        volatile long count;
        CountingStream(InputStream in) { super(in); }
        @Override public int read() throws IOException { int b = super.read(); if (b >= 0) count++; return b; }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            checkStop();
            int n = super.read(b, off, len);
            if (n > 0) count += n;
            return n;
        }
    }
}
