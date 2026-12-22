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
import java.io.OutputStream;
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
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 게스트 설치를 앱 안에서 한다 (ADR-0024). adb 가 필요 없다.
 * <ul>
 * <li>1단계 {@link Job#BASE}: 공식 Ubuntu base 받기 → linuxfs.new 에 풀기 → glibc 패치 → Pocketop 게스트 파일 → linuxfs 로 바꿔 넣기
 *     → 게스트 안에서 pocketop-guest-setup.</li>
 * <li>{@link Job#REFRESH}: pocketop-guest-setup 만 다시 (1단계가 끊겼거나 게스트 판이 올랐을 때).</li>
 * <li>2단계 {@link Job#DESKTOP}: 데스크탑 팩·DD-Turnip 받기 → 게스트 zstd 의 출력을 {@link TarExtract} 로 풀기 → pocketop-desktop-install
 *     → Wine (pocketop-wine-install). Wine 은 데스크탑의 일부다: 안 돼도 데스크탑 설치는 끝나고 'Windows 프로그램 준비 못 함 · 다시 시도' 만 남는다.</li>
 * <li>{@link Job#WINE_FINISH} ('Windows 프로그램 준비'): 데스크탑이 있는데 Wine 이 없거나 모자라면 깐다 ({@link #wineFinishCheck}, {@link WineFinish}).
 *     Wine 이 없던 폰·0.5.5 의 확장이 깐 폰·앞 판에서 스위치로 켠 폰이 올라왔을 때.
 * <li>{@link Job#DRIVER}: 깔린 DD-Turnip 이 앱에 박힌 판과 다르면 드라이버만 갈아 끼운다 ({@link #driverCheck}, {@link TurnipUpdate}).
 *     '우분투 갱신'({@link Job#REFRESH})도 끝에 같은 일을 한다.</li>
 * <li>{@link Job#KWIN}: 깔린 KWin 이 화면 버퍼를 잃어버리는 판이면 고친 꾸러미로 바꾼다 ({@link #kwinCheck}, {@link KwinUpdate}, ADR-0084).
 *     2단계와 '우분투 갱신' 도 끝에 같은 일을 한다.</li>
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
        KWIN(R.string.job_name_kwin);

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
    private PrintWriter logFile;
    private volatile GuestUsers users;

    /** @param keepAlive 긴 일을 시작할 때 한 번 (앱에서는 {@link Host#keepAlive}) · @param worker 일 하나를 돌리는 Executor (앱에서는 새 스레드)
     * · @param ubuntuOff 우분투의 프로그램을 모두 끝낸 뒤 ({@link #stopGuest}): 다시 띄우면 우분투가 새로 켜진 것이다 */
    GuestInstall(Context app, Runnable keepAlive, Executor worker, GuestWork work, Runnable ubuntuOff) {
        this.app = app;
        this.keepAlive = keepAlive;
        this.worker = worker;
        this.work = work;
        this.ubuntuOff = ubuntuOff;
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

    private void recoverInterruptedSwap() {
        // 지난번 '다시 설치'가 rootfs 를 바꿔 넣다 끊겼으면, 화면이 상태를 읽기 전에 옛 rootfs·홈을 제자리로 (이름 바꾸기만, 지우기는 다음 일에서)
        try {
            Recovered r = recoverSwap(app.getFilesDir(), false);
            if (r != Recovered.NONE) Log.w(TAG, "끊긴 바꿔 넣기 복구: " + r);
            if (r == Recovered.RESTORED) LinuxRuntime.rootReplaced();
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
    private File downloads() { return new File(app.getFilesDir(), "guest-dl"); }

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
        driverCheck();
        kwinCheck();
        wineFinishCheck();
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

    private synchronized boolean start(JobRecord rec) {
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
        worker.execute(() -> run(rec));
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
    private String status() {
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
        Supplier<String> note = driverNote, kwin = kwinNote;
        if (note != null) sb.append('\n').append(note.get());
        if (kwin != null) sb.append('\n').append(kwin.get());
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

    private void run(JobRecord rec) {
        Job j = rec.job();
        try (PrintWriter w = new PrintWriter(new FileOutputStream(logFile(), false), true)) {
            logFile = w;
            rec.write(app.getFilesDir());
            line("== " + Texts.get(R.string.install_begin, j, io.github.gjaku1031.pocketop.BuildConfig.VERSION_NAME));
            Recovered r = recoverSwap(app.getFilesDir(), true);
            if (r != Recovered.NONE) line("   " + Texts.get(R.string.install_recovered, r));
            List<String> stale = Fetch.prune(downloads(), GuestManifest.BASE, GuestManifest.DESKTOP, GuestManifest.TURNIP);
            if (!stale.isEmpty()) line("   " + Texts.get(R.string.install_pruned, stale));
            if (r == Recovered.RESTORED) {
                LinuxRuntime.rootReplaced();
                // 화면은 rootfs 가 없는 것을 보고 이 일을 골랐다: 되돌린 rootfs 위에 그대로 하면 그것을 지울 수 있다 ('우분투 설치'는 홈을 남기지 않는다)
                throw new ShownFailure(Texts.get(R.string.install_restored));
            }
            switch (j) {
                case BASE: base(rec); break;
                case REFRESH:
                    guestSetup();
                    driverAfterRefresh();
                    kwinAlong();
                    break;
                case DESKTOP:
                    desktop();
                    kwinAlong();
                    wineWithDesktop();
                    break;
                case DRIVER: driver(false); break;
                case KWIN:
                    holdForKwin();   // 앱이 죽었다 이어서 하는 것이면 아직 붙잡지 않았다
                    try {
                        kwin(false);
                    } catch (IOException | RuntimeException e) {
                        kwinFailed(e);
                        throw e;
                    }
                    break;
                case DESKTOP_REMOVE:
                    step(ShownText.of(R.string.install_removing_desktop));
                    guest("/usr/local/sbin/pocketop-desktop-remove");
                    break;
                case WINE_FINISH: wineFinish(); break;
            }
            finishedOk = true;
            line("== " + both(ShownText.of(R.string.install_end)::get));
            onMain(GuestUsers::installed, null);
        } catch (Fetch.Cancelled e) {
            error = ShownText.of(R.string.install_stopped)::get;
            line("== " + both(error));
        } catch (Exception e) {
            // 화면 글은 사용자 말로, 예외 원문은 로그와 아래 설치 로그 줄에만
            error = stop ? ShownText.of(R.string.install_stopped)::get : e instanceof ScriptFailed f ? f.text::get : () -> FailureText.text(e);
            Log.e(TAG, j + " 실패", e);
            line("!! " + both(error));   // 이 로그 칸·guest-install.log 도 화면에 보인다: 사용자 글로, 원문은 위 Log.e 에
        } finally {
            if (j == Job.WINE_FINISH) wineHold.end();
            if (j == Job.KWIN) kwinHold.end();
            if (j == Job.BASE && !finishedOk) dropFresh();
            JobRecord.clear(app.getFilesDir());
            logFile = null;
            guestProcess = null;
            step = NO_STEP;
            total = 0;
            active = false;
            if (error != null) work.fail(j.title(), error());
            work.free();
            changed();
            // 이 일 때문에 미룬 Windows 프로그램 준비 (드라이버 갈아 끼우기와 같은 실행에 왔다)
            if (wineState.jobEnded(j == Job.WINE_FINISH)) new Thread(this::wineFinishCheck, "pocketop-wine-finish").start();
            // 이 일 때문에 미룬 KWin 바꾸기. 자신이 끝난 것이면 다시 하지 않는다
            if (j != Job.KWIN && kwinWait.compareAndSet(KwinWait.JOB, KwinWait.NONE)) new Thread(this::kwinCheck, "pocketop-kwin-check").start();
        }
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
        // run() 의 recoverSwap 이 끊긴 바꿔 넣기를 마무리했으니 남은 linuxfs.install-old 는 표시 없는 찌꺼기다. 표시가 남았으면 지우지 않는다
        if (!new File(files, SWAP_MARK).exists()) deleteTree(old);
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
        if (patched == 0) throw new ShownFailure(Texts.get(R.string.install_patch_failed));
        line("   " + Texts.get(R.string.install_patched, patched));
        List<String> put = GuestFiles.sync(assets(), fresh, null);
        line("   " + Texts.get(R.string.install_files_put, put.size()));
        if (!new File(fresh, LinuxRuntime.HOOK).isFile()) throw new ShownFailure(Texts.get(R.string.install_no_hook));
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
                Files.write(mark.toPath(), (keepHome ? KEEP_HOME : WIPE).getBytes(StandardCharsets.UTF_8));
                if (!root.renameTo(old)) {
                    Files.delete(mark.toPath());
                    throw new ShownFailure(Texts.get(R.string.install_move_old_failed));
                }
            }
            if (!fresh.renameTo(root)) {
                if (hadOld) recoverSwap(files, false);   // 옛 rootfs 를 바로 되돌린다
                throw new ShownFailure(Texts.get(R.string.install_put_failed));
            }
            if (hadOld) {
                if (keepHome && moveHome(old, root)) line("   " + Texts.get(R.string.install_home_moved));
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
            throw new ShownFailure(Texts.get(R.string.install_guest_alive, left.size()));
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
    enum Recovered { NONE, RESTORED, HOME_MOVED, FINISHED }

    /**
     * 바꿔 넣기(1단계의 '제자리에 넣는 중')가 끊긴 자리를 정리한다. 표시({@link #SWAP_MARK})가 없으면 아무것도 하지 않는다.
     * <ul>
     * <li>새 rootfs 가 아직 제자리에 없다 → 옛 rootfs(linuxfs.install-old)를 linuxfs 로 되돌린다 ({@link Recovered#RESTORED}).</li>
     * <li>새 rootfs 가 들어갔고 '홈 유지'였다 → 옛 홈을 새 rootfs 로 옮긴다. {@code finish} 면 옛 rootfs 를 지우고 표시도 지운다.</li>
     * </ul>
     * 이름 바꾸기는 같은 폴더(files/) 안이라 바로 끝난다. 지우기(수 GB)는 {@code finish} 일 때만 — 설치 스레드에서.
     */
    static Recovered recoverSwap(File files, boolean finish) throws IOException {
        File mark = new File(files, SWAP_MARK), root = new File(files, "linuxfs"), old = new File(files, OLD);
        if (!mark.isFile()) return Recovered.NONE;
        boolean keepHome = KEEP_HOME.equals(new String(Files.readAllBytes(mark.toPath()), StandardCharsets.UTF_8).trim());
        boolean hasOld = Files.exists(old.toPath(), LinkOption.NOFOLLOW_LINKS);
        if (!Files.exists(root.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            if (hasOld && !old.renameTo(root)) throw new ShownFailure(Texts.get(R.string.install_put_back_failed));
            Files.delete(mark.toPath());
            return hasOld ? Recovered.RESTORED : Recovered.FINISHED;
        }
        boolean moved = hasOld && keepHome && moveHome(old, root);
        if (!finish) return moved ? Recovered.HOME_MOVED : Recovered.NONE;
        if (hasOld) deleteTree(old);
        Files.delete(mark.toPath());
        return moved ? Recovered.HOME_MOVED : Recovered.FINISHED;
    }

    /** 옛 rootfs 의 /home/ubuntu 를 새 rootfs 로 (새 rootfs 의 홈은 방금 만든 빈 폴더다). 옛 홈이 없으면(이미 옮김) false */
    private static boolean moveHome(File oldRoot, File newRoot) throws IOException {
        File oldHome = new File(oldRoot, "home/" + LinuxRuntime.USER), home = new File(newRoot, "home/" + LinuxRuntime.USER);
        if (!oldHome.isDirectory()) return false;
        deleteTree(home);
        mkdirs(home.getParentFile());
        if (!oldHome.renameTo(home)) throw new ShownFailure(Texts.get(R.string.install_move_home_failed));
        return true;
    }

    /** 게스트 안에서 pocketop-guest-setup (패키지·로캘). 여러 번 돌려도 된다 */
    private void guestSetup() throws IOException {
        if (!LinuxRuntime.available()) throw new ShownFailure(Texts.get(R.string.install_need_ubuntu));
        step(ShownText.of(R.string.install_packages));
        guest("/usr/local/sbin/pocketop-guest-setup");
        LinuxRuntime.reset();
    }

    /**
     * 데스크탑 설치의 끝: Wine (데스크탑의 일부, 메인 결정 12-20). 같은 진행 표시 안에서 단계가 이어진다.
     * 안 돼도 데스크탑 설치는 끝난다: 데스크탑을 못 쓰게 되면 안 된다. 'Windows 프로그램 준비 못 함 · 다시 시도' 만 남는다 ({@link #wineFinishNeeded})
     */
    private void wineWithDesktop() {
        int code = -1;
        try {
            step(ShownText.of(R.string.notice_wine_preparing));
            code = guestCode(true, "/usr/local/sbin/pocketop-wine-install");
        } catch (IOException e) {
            Log.w(TAG, "데스크탑과 함께 까는 Wine 이 안 됨", e);
        }
        wineState.finished(code == 0);
        if (code != 0) {
            Log.w(TAG, "데스크탑과 함께 까는 Wine 이 안 됨: 끝 코드 " + code + " (데스크탑 설치는 끝남)");
            line("!! " + Texts.get(R.string.wine_finish_failed));
        }
    }

    // ================= 2단계 =================
    private void desktop() throws IOException {
        if (!GuestState.read().stage1Done()) throw new ShownFailure(Texts.get(R.string.install_need_stage1));
        File root = LinuxRuntime.root();
        File pack = Fetch.file(downloads(), GuestManifest.DESKTOP, ".tar.zst"), turnip = Fetch.file(downloads(), GuestManifest.TURNIP, ".zip");
        needFree(desktopFree());
        fetch(GuestManifest.TURNIP, turnip, ShownText.of(R.string.install_get_gpu));
        fetch(GuestManifest.DESKTOP, pack, ShownText.of(R.string.install_get_desktop));

        // 깔린 데스크탑에서 사람이 손으로 지운 앱을 팩을 풀기 전에 적는다 (결정 104): 풀고 나면 비었던 자리가 다시 차서 알 수 없다
        guest(false, "/usr/local/sbin/pocketop-removed-apps", "sync");
        step(ShownText.of(R.string.install_unpack_desktop));
        DesktopPack.clearAside(root);
        // zstd 는 Java 에 없다: 1단계가 깐 게스트 zstd 가 풀어 주는 tar 를 앱이 읽는다 (게스트는 files/ 를 같은 경로로 본다)
        ProcessBuilder pb = LinuxRuntime.process("/usr/bin/zstd", "-dc", pack.getPath());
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

        step(ShownText.of(R.string.install_put_gpu));
        try (InputStream icd = app.getAssets().open(TURNIP_ICD_ASSET)) {
            for (String left : installTurnip(turnip, root, icd)) line("   " + Texts.get(R.string.install_old_gpu_left, left));
        }

        step(ShownText.of(R.string.install_finish_desktop));
        guest("/usr/local/sbin/pocketop-desktop-install", GuestManifest.DESKTOP.name);
        pack.delete();
        turnip.delete();
    }

    /** DD-Turnip 의 Vulkan ICD 파일: 원본은 저장소 guest/assets/turnip/ (assets 에 묶임), 게스트 안 자리는 아래 */
    static final String TURNIP_ICD_ASSET = "turnip/ddturnip1_icd.json", TURNIP_ICD = "usr/local/share/vulkan/icd.d/ddturnip1_icd.json";
    /**
     * 게스트 안 DD-Turnip 드라이버 자리. 폴더 이름에 판을 넣지 않는다: 판은 {@link GuestManifest#TURNIP} 한 곳에만 두고,
     * 판을 올려도 ICD(guest/assets/turnip/, library_path 가 이 자리)와 폴더를 다시 바꾸지 않게.
     * 깔린 판은 함께 넣는 usr/share/licenses/dd-turnip/linux/meta.json 의 driverVersion 으로 본다
     */
    static final String TURNIP_LIB = "usr/local/lib/dd-turnip/libvulkan_freedreno.so";
    /** 예전 판이 쓰던 드라이버 폴더: 새 드라이버와 ICD 를 넣은 뒤 지운다 (1.0 은 판이 든 이름이었다) */
    static final String[] TURNIP_OLD_DIRS = {"usr/local/lib/dd-turnip-1.0"};

    /**
     * DD-Turnip zip 에서 리눅스(glibc)용 드라이버와 라이선스만 꺼내고, 그 드라이버를 가리키는 ICD 파일을 넣는다 (ADR-0006).
     * ICD 는 드라이버와 함께만 넣는다: 1단계 rootfs 에 ICD 만 있으면 pocketop-desktop.sh 가 없는 드라이버를 고른다.
     * 이미 깐 게스트(2단계 다시)에서도 늘 덮어쓴다 — 판을 비교하지 않는다: 받은 zip 은 고정 sha256 을 거친 이번 판뿐이다.
     * 순서는 드라이버 → ICD → 판 표시(linux/meta.json) → 옛 폴더 지우기: 중간에 끊겨도 ICD 는 늘 있는 드라이버를 가리키고,
     * 표시가 옛 판이면 {@link TurnipUpdate} 가 다음에 다시 넣는다.
     * @return 지우지 못한 옛 폴더 (root 기준). 아무도 가리키지 않으니 2단계를 실패로 만들지 않는다
     */
    static List<String> installTurnip(File zip, File root, InputStream icdAsset) throws IOException {
        File lib = new File(root, TURNIP_LIB);
        File licenses = new File(root, "usr/share/licenses/dd-turnip");
        File meta = new File(root, TurnipUpdate.META), metaNew = null;
        boolean found = false;
        try (ZipInputStream z = new ZipInputStream(new FileInputStream(zip))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                if (e.isDirectory()) continue;
                String name = TarExtract.clean(e.getName());
                File to;
                if (name.equals("linux/libvulkan_freedreno.so")) { to = lib; found = true; }
                else if (name.equals("NOTICE") || name.equals("linux/meta.json") || name.startsWith("LICENSES/")) to = new File(licenses, name);
                else continue;
                mkdirs(to.getParentFile());
                File tmp = new File(to.getParentFile(), "." + to.getName() + ".pocketop-new");
                try (OutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[1 << 16];
                    for (int n; (n = z.read(buf)) > 0; ) out.write(buf, 0, n);
                }
                if (to == lib) tmp.setExecutable(true, false);
                if (to.equals(meta)) { metaNew = tmp; continue; }   // 판 표시는 맨 끝에 (아래)
                if (!tmp.renameTo(to)) throw new IOException("넣지 못함: " + to);
            }
        }
        if (!found) {
            if (metaNew != null) metaNew.delete();
            throw new ShownFailure(Texts.get(R.string.install_gpu_empty));
        }
        File icd = new File(root, TURNIP_ICD);
        mkdirs(icd.getParentFile());
        File tmp = new File(icd.getParentFile(), "." + icd.getName() + ".pocketop-new");
        Files.copy(icdAsset, tmp.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        if (!tmp.renameTo(icd)) throw new IOException("넣지 못함: " + icd);
        // 깔린 판의 표시({@link TurnipUpdate#installed})는 드라이버와 ICD 를 다 넣은 뒤에 바꾼다: 도중에 끊기면 옛 판으로 읽혀 다음에 다시 한다
        if (metaNew != null && !metaNew.renameTo(meta)) throw new IOException("넣지 못함: " + meta);
        // 이제 아무도 가리키지 않는 옛 판: 남겨 두면 어느 판이 도는지 헷갈린다 (돌던 프로그램은 지운 파일을 그대로 쥐고 돈다)
        List<String> left = new ArrayList<>();
        for (String old : TURNIP_OLD_DIRS) {
            try {
                deleteTree(new File(root, old));
            } catch (IOException e) {
                Log.w(TAG, "옛 DD-Turnip 폴더를 지우지 못함: " + old, e);
                left.add(old);
            }
        }
        return left;
    }

    // ================= 드라이버만 갈아 끼우기 =================
    /** 드라이버만 받는 곳: 2단계가 받는 자리(guest-dl 바로 밑)와 따로 둔다. 2단계와 같은 .part 를 둘이 함께 쓰지 않게 */
    private File driverZip() { return Fetch.file(new File(downloads(), "driver"), GuestManifest.TURNIP, ".zip"); }

    /** 새 드라이버를 아직 넣지 못한 이유 (상태 글에 붙는다). 넣었거나 넣을 것이 없으면 null */
    private volatile Supplier<String> driverNote;
    private final java.util.concurrent.atomic.AtomicBoolean driverFetching = new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * 깔린 DD-Turnip 이 앱에 박힌 판({@link GuestManifest#TURNIP})과 다르면 드라이버 zip 만 받아 갈아 끼운다 (메인 결정 12-20, {@link TurnipUpdate}).
     * 앱이 뜰 때 한 번 부른다 (앱을 올린 뒤도 여기로 온다). 받기는 우분투 일의 자리 밖에서 한다: 망이 느리거나 없어도 데스크톱을 막지 않게.
     * 다 받아 sha256·크기를 확인한 뒤 갈아 끼우기만 {@link Job#DRIVER} 로 한다. 안 되면 옛 드라이버를 그대로 쓰고 이유를 로그와 상태에 남긴다.
     * 다음에 앱이 뜰 때나 '우분투 갱신' 때 다시 한다
     */
    private void driverCheck() {
        if (!LinuxRuntime.available()) return;
        TurnipUpdate.Plan plan = driverPlan();
        if (plan == TurnipUpdate.Plan.CURRENT || plan == TurnipUpdate.Plan.NO_DESKTOP) driverZip().delete();   // 2단계가 새 판을 넣었으면 받아 둔 것은 필요 없다
        if (plan != TurnipUpdate.Plan.REPLACE) return;
        if (!driverFetching.compareAndSet(false, true)) return;
        worker.execute(() -> {
            try {
                File zip = driverZip();
                Fetch.prune(zip.getParentFile(), GuestManifest.TURNIP);
                Fetch.download(GuestManifest.TURNIP, zip, null, null, 3000);
                if (!start(new JobRecord(Job.DRIVER, false, 1))) {
                    driverNote = ShownText.of(R.string.driver_busy)::get;
                    Log.i(TAG, "새 DD-Turnip 을 받았지만 다른 일이 돌아 다음에 넣음");
                }
            } catch (IOException | RuntimeException e) {
                driverFailed(e);
            } finally {
                driverFetching.set(false);
            }
        });
    }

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

    /** 데스크탑을 붙잡고 푸는 짝. 끝·실패·나중에·시간 한도 가운데 먼저 온 것이 푼다 */
    private final DesktopHold wineHold = new DesktopHold(() -> gate.close(Job.WINE_FINISH), () -> gate.open(Job.WINE_FINISH));
    /** 이 프로세스에서 기다리는 것 (못 함·다른 일 뒤·데스크탑 시작 전) */
    private final WineFinishState wineState = new WineFinishState();
    /** 마지막으로 본 "Hangover 가 깔려 있다" (뒷 스레드에서 dpkg 상태로). 아직 보지 않았으면 null */
    private volatile Boolean wineHangover;
    /** 시간 한도를 볼 간격 (밀리초). 잠든 동안 멈추는 Handler 시계가 아니라 elapsedRealtime 과 견주므로 깨어난 뒤 첫 확인에 푼다 */
    private static final long WINE_LIMIT_LOOK_MS = 10_000;

    /**
     * 이미 Wine 을 켠 폰에서 새 판의 설치를 마저 한다 (메인 결정 12-20, {@link WineFinish}). 앱이 뜰 때 부른다.
     * 감싸개 {@code /usr/local/bin/wine} 이 없거나, 어느 FEX 인지 적힌 것이 없거나, 앞 판에서 공식 FEX 를 받지 못해 Hangover 의 FEX 로 둔 채면
     * {@code pocketop-wine-install --finish} 를 {@link Job#WINE_FINISH} 로 돌린다: 다른 우분투 일과 같은 줄·같은 잠금이고, 진행은 상시 알림·데스크탑 타일에 보인다.
     * 도는 동안 데스크탑은 'Windows 프로그램 준비 중' 으로 내린 채다 ({@link DesktopGate}). 데스크탑이 이미 떠 있으면 닫지 않고 다음 데스크탑 시작 전으로 미룬다.
     * 받는 것은 FEX(2 MB)와 없는 패키지(나눔 글꼴)뿐이고 깔린 패키지는 올리지 않는다. Hangover 를 다시 받아야 하면 스크립트가 하지 않고 3 으로 끝난다.
     * 망이 없거나 다른 일이 돌면 세지 않고 다음 실행에. 실패하면 앱의 판마다 {@link WineFinish#MOST} 번까지. 결과는 로그 한 줄
     */
    private void wineFinishCheck() {
        String why = wineFinishStart(false, true);
        if (why != null && !why.isEmpty()) Log.i(TAG, "Windows 프로그램 준비: " + why);
    }

    /**
     * 사람이 '다시 시도' 를 눌렀다 (상시 알림·명령 {@code wine finish}): 이 판의 횟수와 '나중에' 를 따지지 않는다
     * @return 시작하지 못한 까닭 (사람에게 보일 글), 시작했으면 null
     */
    public String wineFinishRetry() {
        return wineFinishStart(true, true);
    }

    /**
     * 꺼 둔 데스크탑을 다시 띄우기 직전 (모니터 앱 module 의 open, 메인 스레드): 미뤄 둔 KWin 바꾸기나 마무리가 있으면 지금 시작해 데스크탑을 붙잡는다.
     * 둘 다 있으면 KWin 이 먼저다 (받아 두어 짧다). 남은 하나는 다음에 띄울 때 한다.
     * 데스크탑은 방금 꺼졌으므로 떠 있는지는 다시 보지 않는다 (메인 스레드에서 /proc 을 훑지 않는다)
     * @return 시작했다 (데스크탑은 끝난 뒤 열린다)
     */
    public boolean beforeDesktop() {
        if (kwinWait.compareAndSet(KwinWait.DESKTOP, KwinWait.NONE) && kwinStart()) return true;
        if (!wineState.desktopStarting()) return false;
        return wineFinishStart(false, false) == null;   // 메인 스레드: dpkg 상태를 다시 읽지 않고 미룰 때 본 것을 쓴다
    }

    /**
     * '나중에' (상시 알림·명령 {@code wine later}): 데스크탑을 바로 연다. 도는 스크립트는 끊지 않고 끝까지 간다
     * (apt·dpkg 를 중간에 끊으면 잠금과 반쯤 깐 패키지가 사람의 apt 에 남는다: 우분투 갱신·데스크톱 설치를 화면에서 멈추지 않는 것과 같은 까닭).
     * @return 붙잡고 있던 데스크탑을 열었다
     */
    public boolean wineFinishLater() {
        if (!wineFinishing() || !wineHold.held()) return false;
        wineHold.end();
        return true;
    }

    /** @return Windows 프로그램 준비가 돌며 데스크탑을 붙잡고 있다 ('나중에' 를 누를 수 있다) */
    public boolean wineFinishHolding() { return wineFinishing() && wineHold.held(); }

    /**
     * Windows 프로그램 준비가 지금 도는지.
     *
     * @return {@link Job#WINE_FINISH} 가 돌고 있으면 true
     */
    public boolean wineFinishing() { return active && job == Job.WINE_FINISH; }

    /**
     * Wine 이 깔렸는데 Windows 프로그램 준비가 안 됐고 지금 돌지도 않는지: 그러면 '다시 시도' 를 권한다 (안 됨·망 없음·이 판에서 그만둠).
     *
     * @return 권할 때면 true
     */
    public boolean wineFinishNeeded() { return wineState.needed() && !wineFinishing(); }

    /**
     * @param asked 사람이 시켰다 (횟수·'나중에' 를 따지지 않는다)
     * @param checkDesktop 데스크탑이 떠 있는지 본다 (떠 있으면 닫지 않고 미룬다)
     * @return 시작하지 못한 까닭 (사람에게 보일 글, 로그에만 남긴 것이면 빈 글), 시작했으면 null
     */
    private String wineFinishStart(boolean asked, boolean checkDesktop) {
        if (!LinuxRuntime.available()) return Texts.get(R.string.notice_no_ubuntu);
        if (!asked && !wineState.auto()) {
            Log.i(TAG, "Windows 프로그램 준비: 이 실행에서는 못 한 뒤라 저절로 다시 하지 않음 ('다시 시도' 를 기다림)");
            return "";
        }
        File root = LinuxRuntime.root();
        GuestState g = GuestState.read();
        // 감싸개는 게스트 경로를 가리키는 링크라 폰에서는 끊겨 보인다: 링크 자체를 본다
        boolean wrapper = java.nio.file.Files.exists(new File(root, "usr/local/bin/wine").toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS);
        android.content.SharedPreferences prefs = wineFinishPrefs();
        int tries = prefs.getInt(triesKey(), 0);
        boolean fexNow = new File(root, WINE_FEX).lastModified() >= installedAt();
        boolean busy = running(), net = online();
        // 표시 파일이 아니라 지금 깔린 Hangover 로 본다 (dpkg 상태): 0.5.5 의 확장이 깐 것도(앱의 표시가 없다).
        // 앱이 깐 표시가 있는데 Hangover 가 없으면 사람이 지운 것이다 (apt remove): 저절로 다시 깔지도, 권하지도 않는다 (리뷰 12-20)
        // 데스크탑을 다시 띄우기 직전(checkDesktop 이 false, 메인 스레드)에는 수 MB 의 dpkg 상태를 읽지 않고, 미룰 때 뒷 스레드에서 본 것을 쓴다
        Boolean seen = wineHangover;
        boolean hangover = !checkDesktop && seen != null ? seen : GuestState.hangoverInstalled(root);
        wineHangover = hangover;
        boolean removed = !asked && WineFinish.removed(g.wine, hangover);
        boolean cannot = prefs.getBoolean(WINE_CANNOT, false);
        // 모바일 데이터라도 사람이 '다시 시도' 를 눌렀으면 받는다
        boolean metered = !asked && metered();
        boolean desktop = g.desktopUsable();
        WineFinish.Plan plan = WineFinish.plan(desktop, hangover, removed, cannot, wrapper, g.wineFex, fexNow, busy, net, metered, asked ? 0 : tries, false);
        // 데스크탑이 떠 있는지는 돌릴 때만 본다 (/proc 을 훑는다)
        if (plan == WineFinish.Plan.RUN && checkDesktop && DesktopRunning.look(java.nio.file.Paths.get("/proc"), root))
            plan = WineFinish.plan(desktop, hangover, removed, cannot, wrapper, g.wineFex, fexNow, busy, net, metered, asked ? 0 : tries, true);
        Log.i(TAG, "Windows 프로그램 준비: " + plan + (WineFinish.full(hangover, cannot) ? " (처음부터)" : "") + " (표시 " + g.wine + ", Hangover " + hangover
                + (removed ? " 사람이 지움" : "") + ", 감싸개 " + wrapper + ", 번역기 " + g.wineFex + ", 해 본 수 " + tries + ", 다른 일 " + busy + ", 망 " + net
                + (metered ? " 데이터" : "") + (asked ? ", 사람이 시킴" : "") + ")");
        wineState.planned(plan, busy);
        changed();
        switch (plan) {
            case NONE: return Texts.get(R.string.wine_finish_nothing);
            case GAVE_UP: return "";
            case METERED: return Texts.get(R.string.wine_finish_metered);
            case LATER:
                return busy ? Texts.get(R.string.ubuntu_busy, status()) : Texts.get(R.string.wine_finish_offline);
            case DESKTOP_RUNNING:
                gate.deferToDesktop();
                return Texts.get(R.string.wine_finish_desktop_open);
            default: break;
        }
        prefs.edit().putInt(triesKey(), tries + 1).apply();
        wineHold.begin(android.os.SystemClock.elapsedRealtime());
        if (!start(new JobRecord(Job.WINE_FINISH, false, 1))) {
            wineHold.end();
            prefs.edit().putInt(triesKey(), tries).apply();
            wineState.refused();
            return Texts.get(R.string.ubuntu_busy, status());
        }
        lookAtLimit(wineHold, Job.WINE_FINISH);
        return null;
    }

    /** 갇히지 않게: 시간 한도가 지나면 데스크탑을 연다 (일은 이어진다). 붙잡은 동안 몇 초마다 본다 */
    private void lookAtLimit(DesktopHold hold, Job j) {
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            if (!hold.held()) return;
            if (hold.expire(android.os.SystemClock.elapsedRealtime()))
                Log.w(TAG, j + " 이 " + WineFinish.LIMIT_MS / 60_000 + "분을 넘음: 데스크탑을 엶 (일은 이어진다)");
            else lookAtLimit(hold, j);
        }, WINE_LIMIT_LOOK_MS);
    }

    private static final String WINE_FEX = "var/lib/pocketop/wine-fex";
    /** 앞서 마저 깔기가 "할 수 없음"(깔린 Hangover 의 판이 다름)으로 끝났다: 다음에는 처음부터 깐다 */
    private static final String WINE_CANNOT = "cannot";

    private android.content.SharedPreferences wineFinishPrefs() { return app.getSharedPreferences("wine-finish", Context.MODE_PRIVATE); }

    /** 앱의 판 하나에서 해 본 수의 열쇠: Windows 프로그램 준비와 KWin 바꾸기가 저마다의 파일에 적는다 */
    private static String triesKey() { return "tries-" + io.github.gjaku1031.pocketop.BuildConfig.VERSION_CODE; }

    /** 이 판의 앱이 깔린 때 (밀리초). 모르면 0 */
    private long installedAt() {
        try {
            return app.getPackageManager().getPackageInfo(app.getPackageName(), 0).lastUpdateTime;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    /**
     * {@link Job#WINE_FINISH}. 멈추지 않는다 ('나중에' 는 데스크탑만 연다, {@link #wineFinishLater}).
     * 안 되면 상시 알림·데스크탑 타일에 보이고 '다시 시도' 를 기다린다. 할 수 없는 상태였으면 이 판에서는 그만둔다
     */
    private void wineFinish() throws IOException {
        step(ShownText.of(R.string.notice_wine_preparing));
        android.content.SharedPreferences prefs = wineFinishPrefs();
        // Hangover 가 없으면(Wine 이 없던 폰) 처음부터: 약 310 MB 를 받는다. 있으면 없는 것만 (--finish, Hangover 는 받지 않음)
        boolean full = WineFinish.full(GuestState.hangoverInstalled(LinuxRuntime.root()), prefs.getBoolean(WINE_CANNOT, false));
        int code = full ? guestCode(true, "/usr/local/sbin/pocketop-wine-install") : guestCode(true, "/usr/local/sbin/pocketop-wine-install", "--finish");
        if (code == 0 && full) prefs.edit().remove(WINE_CANNOT).apply();
        if (code == WineFinish.CANNOT && !full) prefs.edit().putBoolean(WINE_CANNOT, true).apply();
        int tries = prefs.getInt(triesKey(), 1);
        prefs.edit().putInt(triesKey(), WineFinish.after(tries, code)).apply();
        Log.i(TAG, "Windows 프로그램 준비 (" + tries + "/" + WineFinish.MOST + "): 끝 코드 " + code + ", x86 번역기 "
                + GuestState.read().wineFex);
        wineState.finished(code == 0);
        if (code == 0) return;
        // 안 됐다: 상시 알림·홈 타일에 보이고, 이 실행에서는 사람이 '다시 시도' 를 누를 때까지 다시 돌지 않는다
        // 3: 깔린 Hangover 의 판이 다름 (0.5.5 의 확장이 깐 것 등). '다시 시도' 는 처음부터 깔아 맞는 판을 받는다
        if (code == WineFinish.CANNOT && !full) throw new ShownFailure(Texts.get(R.string.wine_finish_switch));
        throw new ShownFailure(Texts.get(R.string.install_script_failed, "pocketop-wine-install", code));
    }

    /** 받는 양을 세는 망이다 (모바일 데이터 등) */
    private boolean metered() {
        try {
            return app.getSystemService(android.net.ConnectivityManager.class).isActiveNetworkMetered();
        } catch (RuntimeException e) {
            return true;
        }
    }

    /** 인터넷에 닿는 망이 있다 */
    private boolean online() {
        try {
            android.net.ConnectivityManager cm = app.getSystemService(android.net.ConnectivityManager.class);
            android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
            return caps != null && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** 지금 할 일. 데스크톱이 도는지는 판이 다를 때만 본다 (/proc 을 훑는다) */
    private TurnipUpdate.Plan driverPlan() {
        File root = LinuxRuntime.root();
        String have = TurnipUpdate.installed(root), want = GuestManifest.TURNIP.name;
        boolean desktop = GuestState.read().desktopUsable();
        boolean running = desktop && !want.equals(have) && DesktopRunning.look(java.nio.file.Paths.get("/proc"), root);
        TurnipUpdate.Plan plan = TurnipUpdate.plan(have, want, desktop, running);
        if (plan == TurnipUpdate.Plan.DESKTOP_RUNNING) {
            driverNote = ShownText.of(R.string.driver_wait_desktop)::get;
            Log.i(TAG, "DD-Turnip " + have + " → " + want + ": 데스크톱이 돌고 있어 다음에");
        } else if (plan != TurnipUpdate.Plan.REPLACE) {
            driverNote = null;
        }
        return plan;
    }

    /**
     * 판이 다르고 데스크톱이 돌지 않으면 드라이버만 갈아 끼운다 ({@link #installTurnip}: 새 파일을 다 놓은 뒤 바꾸고, 판 표시는 맨 끝).
     * @param fetch 거짓이면 받아 둔 zip 만 쓴다 ({@link Job#DRIVER}: {@link #driverCheck} 가 받았다). 없으면 아무것도 하지 않는다
     */
    private void driver(boolean fetch) throws IOException {
        File root = LinuxRuntime.root();
        String from = TurnipUpdate.installed(root);
        TurnipUpdate.Plan plan = driverPlan();
        if (plan == TurnipUpdate.Plan.DESKTOP_RUNNING) line("   " + driverNote.get());
        if (plan != TurnipUpdate.Plan.REPLACE) return;
        File zip = driverZip();
        if (fetch) fetch(GuestManifest.TURNIP, zip, ShownText.of(R.string.install_get_gpu));
        else if (!zip.isFile()) return;   // 끊긴 일을 이어서 하는데 받은 것이 없다: 다음에 driverCheck 가 받는다
        step(ShownText.of(R.string.install_put_gpu));
        try (InputStream icd = app.getAssets().open(TURNIP_ICD_ASSET)) {
            for (String left : installTurnip(zip, root, icd)) line("   " + Texts.get(R.string.install_old_gpu_left, left));
        }
        zip.delete();
        driverNote = null;
        String was = from == null ? "?" : from;
        Log.i(TAG, "DD-Turnip 갈아 끼움: " + was + " → " + GuestManifest.TURNIP.name);
        line("   " + Texts.get(R.string.driver_updated, was, GuestManifest.TURNIP.name));
    }

    /** '우분투 갱신' 끝에: 드라이버가 안 돼도 갱신은 된 것이다 (옛 드라이버로 뜬다) */
    private void driverAfterRefresh() {
        try {
            driver(true);
        } catch (IOException | RuntimeException e) {
            driverFailed(e);
            line("   " + driverNote.get());
        }
    }

    private void driverFailed(Exception e) {
        String why = FailureText.text(e);
        driverNote = ShownText.of(R.string.driver_failed, why)::get;
        Log.w(TAG, "새 DD-Turnip 을 넣지 못함: 옛 드라이버로 쓰고 다음에 다시", e);
    }

    // ================= KWin 바꾸기 (ADR-0084) =================
    /** 고친 KWin 을 깔 때를 기다리는 까닭 */
    private enum KwinWait { NONE, /** 다른 우분투 일이 끝나기를 */ JOB, /** 꺼 둔 데스크탑을 다시 띄우기를 */ DESKTOP }

    private final java.util.concurrent.atomic.AtomicReference<KwinWait> kwinWait = new java.util.concurrent.atomic.AtomicReference<>(KwinWait.NONE);
    /** 고친 KWin 을 아직 넣지 못한 이유 (상태 글에 붙는다). 넣었거나 넣을 것이 없으면 null */
    private volatile Supplier<String> kwinNote;
    private final java.util.concurrent.atomic.AtomicBoolean kwinFetching = new java.util.concurrent.atomic.AtomicBoolean();
    /** 바꾸는 동안 데스크탑을 붙잡는 짝. 한도는 Windows 프로그램 준비와 같다 */
    private final DesktopHold kwinHold = new DesktopHold(() -> gate.close(Job.KWIN), () -> gate.open(Job.KWIN));
    /** 앱의 판 하나에서 해 보는 수의 상한: 깔리지 않는 꾸러미로 데스크탑을 켤 때마다 붙잡지 않게 */
    private static final int KWIN_MOST = 3;
    /** 막 끈 데스크탑의 프로세스가 끝나기를 볼 횟수와 간격(밀리초): 15초까지. 넘으면 데스크탑을 열고 다음에 켤 때 다시 한다 */
    private static final int KWIN_LOOKS = 30, KWIN_LOOK_MS = 500;
    /** pocketop-kwin-install 의 끝 코드: 다른 apt 가 잠금을 쥐고 있어 아무것도 하지 못했다 */
    private static final int KWIN_LOCKED = 75;

    /** 받은 deb 를 두는 곳. 드라이버처럼 2단계가 받는 자리와 따로 둔다 */
    private File kwinDebs() { return new File(downloads(), "kwin"); }

    /**
     * 깔린 KWin 이 화면 버퍼를 잃어버리는 판이면 고친 꾸러미로 바꾼다 ({@link KwinUpdate}, F-181). 앱이 뜰 때 한 번, 뒷 스레드에서.
     * 받기(2.4 MB, 옛 팩으로 깐 폰은 11 MB)는 우분투 일의 자리 밖에서 하고, 깔기만 {@link Job#KWIN} 으로 데스크탑을 붙잡고 한다.
     * 데스크탑이 떠 있으면 닫지 않는다: 꺼 둔 데스크탑을 다시 띄울 때({@link #beforeDesktop})나 다음에 앱이 뜰 때 한다.
     * 안 되면 지금 KWin 을 그대로 쓰고 이유를 로그와 상태에 남긴다
     */
    private void kwinCheck() {
        if (!LinuxRuntime.available()) return;
        java.util.Map<String, DpkgStatus.Entry> have = KwinUpdate.installed(LinuxRuntime.root());
        boolean cut = KwinUpdate.interrupted(LinuxRuntime.root());
        KwinUpdate.Plan plan = KwinUpdate.plan(have, GuestState.read().desktopUsable(), cut);
        if (!plan.todo()) {
            if (plan == KwinUpdate.Plan.LEAVE) Log.i(TAG, "KWin 은 그대로 둠: 우리가 아는 판이 아님 " + have);
            kwinNote = null;
            dropKwinDebs();
            return;
        }
        // 까는 도중에 끊긴 것은 세지 않는다: 반쯤 바뀐 채로 그만두면 우분투의 apt 도 막힌다
        if (!cut && kwinPrefs().getInt(triesKey(), 0) >= KWIN_MOST) {
            kwinNote = ShownText.of(R.string.kwin_gave_up)::get;
            Log.w(TAG, "고친 KWin 을 이 판에서 " + KWIN_MOST + "번 깔지 못해 그만둠: " + have);
            return;
        }
        if (!kwinFetching.compareAndSet(false, true)) return;
        worker.execute(() -> {
            try {
                Fetch.prune(kwinDebs(), GuestManifest.KWIN);
                for (GuestManifest.Pin p : KwinUpdate.needed(have)) Fetch.download(p, Fetch.file(kwinDebs(), p, ".deb"), null, null, 3000);
                File root = LinuxRuntime.root();
                if (!KwinUpdate.plan(KwinUpdate.installed(root), true, KwinUpdate.interrupted(root)).todo()) {
                    kwinNote = null;   // 그새 이어서 한 일이 바꿨다
                } else if (DesktopRunning.look(java.nio.file.Paths.get("/proc"), root)) {
                    kwinToDesktop(R.string.kwin_wait_desktop);
                } else {
                    kwinStart();
                }
            } catch (IOException | RuntimeException e) {
                kwinFailed(e);
            } finally {
                kwinFetching.set(false);
            }
        });
    }

    /** 데스크탑을 붙잡고 깔기를 시작한다. 다른 일이 줄을 잡고 있으면 그 일이 끝난 뒤로 미룬다. @return 시작했다 */
    private boolean kwinStart() {
        if (!running()) {
            holdForKwin();
            if (start(new JobRecord(Job.KWIN, false, 1))) return true;
            kwinHold.end();
        }
        kwinWaits(KwinWait.JOB, R.string.kwin_busy);
        return false;
    }

    private void holdForKwin() {
        if (kwinHold.held()) return;
        kwinHold.begin(android.os.SystemClock.elapsedRealtime());
        lookAtLimit(kwinHold, Job.KWIN);
    }

    private void kwinWaits(KwinWait what, int why) {
        kwinWait.set(what);
        kwinNote = ShownText.of(why)::get;
        Log.i(TAG, "고친 KWin 을 받아 둠, 까는 것은 나중에: " + what);
    }

    /** 꺼 둔 데스크탑을 다시 띄울 때 한다 ({@link #beforeDesktop}). @param why 상태에 보일 까닭 */
    private void kwinToDesktop(int why) {
        kwinWaits(KwinWait.DESKTOP, why);
        gate.deferToDesktop();
    }

    /**
     * 깔린 것을 다시 보고, 바꿔야 하고 데스크탑이 돌지 않으면 깐다. 스크립트가 깔기 전에 새 KWin 이 뜨는지 보고, 안 되면 아무것도 바꾸지 않는다.
     *
     * @param fetch 거짓이면 받아 둔 deb 만 쓴다 ({@link Job#KWIN}: {@link #kwinCheck} 가 받았다). 없으면 아무것도 하지 않는다
     */
    private void kwin(boolean fetch) throws IOException {
        File root = LinuxRuntime.root();
        java.util.Map<String, DpkgStatus.Entry> have = KwinUpdate.installed(root);
        KwinUpdate.Plan plan = KwinUpdate.plan(have, GuestState.read().desktopUsable(), KwinUpdate.interrupted(root));
        if (!plan.todo()) return;
        if (plan == KwinUpdate.Plan.HOLD) {
            if (kwinScript("--holds")) kwinDone();
            return;
        }
        // KWIN 은 데스크탑을 막 내리고 붙잡은 채다: 프로세스가 끝나기를 잠깐 기다린다. 다른 일의 끝에서는 데스크탑이 정말 돌고 있을 수 있다
        if (!KwinUpdate.closed(() -> DesktopRunning.look(java.nio.file.Paths.get("/proc"), root), fetch ? 0 : KWIN_LOOKS,
                () -> android.os.SystemClock.sleep(KWIN_LOOK_MS))) {
            // 다른 일의 끝이면 아직 받지 않았다: 그 일이 끝나면 kwinCheck 가 받아 두고 데스크탑을 기다린다
            if (fetch) kwinWaits(KwinWait.JOB, R.string.kwin_wait_desktop);
            else kwinToDesktop(R.string.kwin_wait_desktop);
            return;
        }
        List<String> debs = new ArrayList<>();
        for (GuestManifest.Pin p : KwinUpdate.needed(have)) {
            File deb = Fetch.file(kwinDebs(), p, ".deb");
            if (fetch) fetch(p, deb, ShownText.of(R.string.install_get_kwin));
            else if (!deb.isFile()) return;   // 끊긴 일을 이어서 하는데 받은 것이 없다: 이어지는 kwinCheck 가 받는다
            debs.add(deb.getPath());
        }
        step(ShownText.of(R.string.notice_kwin_updating));
        android.content.SharedPreferences prefs = kwinPrefs();
        int tries = prefs.getInt(triesKey(), 0);
        prefs.edit().putInt(triesKey(), tries + 1).apply();
        if (!kwinScript(debs.toArray(new String[0]))) {
            prefs.edit().putInt(triesKey(), tries).apply();
            return;
        }
        prefs.edit().remove(triesKey()).apply();
        kwinDone();
    }

    /**
     * @param args pocketop-kwin-install 의 인자
     * @return 됐다. 다른 apt 가 잠금을 쥐고 있으면 데스크탑을 다시 띄울 때로 미루고 false
     * @throws IOException 다른 까닭으로 안 됐다
     */
    private boolean kwinScript(String... args) throws IOException {
        String script = "/usr/local/sbin/pocketop-kwin-install";
        int code = guestCode(true, script, args);
        if (code == 0) return true;
        if (code != KWIN_LOCKED) throw new ScriptFailed(ShownText.of(R.string.install_script_failed, script.substring(script.lastIndexOf('/') + 1), code));
        kwinToDesktop(R.string.kwin_busy);
        return false;
    }

    private void kwinDone() {
        kwinNote = null;
        dropKwinDebs();
        Log.i(TAG, "고친 KWin 을 깔았음: " + KwinUpdate.installed(LinuxRuntime.root()));
    }

    /** 2단계와 '우분투 갱신' 끝에: 안 돼도 그 일은 된 것이다 (지금 KWin 으로 뜬다). 다음에 앱이 뜰 때 다시 한다 */
    private void kwinAlong() {
        try {
            kwin(true);
        } catch (IOException | RuntimeException e) {
            kwinFailed(e);
            line("   " + kwinNote.get());
        }
    }

    private void kwinFailed(Exception e) {
        String why = FailureText.text(e);
        kwinNote = ShownText.of(R.string.kwin_failed, why)::get;
        Log.w(TAG, "고친 KWin 을 넣지 못함: 지금 것으로 쓰고 다음에 다시", e);
    }

    private void dropKwinDebs() {
        try {
            deleteTree(kwinDebs());
        } catch (IOException e) {
            Log.w(TAG, "받아 둔 KWin deb 를 지우지 못함", e);
        }
    }

    private android.content.SharedPreferences kwinPrefs() { return app.getSharedPreferences("kwin-update", Context.MODE_PRIVATE); }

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

    private void fetch(GuestManifest.Pin pin, File dest, ShownText what) throws IOException {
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
        if (code != 0) throw new ScriptFailed(ShownText.of(R.string.install_script_failed, script.substring(script.lastIndexOf('/') + 1), code));
    }

    /** 게스트 스크립트가 0 이 아닌 값으로 끝났다. 글을 번호로 쥐어 꺼내는 쪽의 언어로 보인다 ({@link #error}) */
    private static final class ScriptFailed extends ShownFailure {
        final transient ShownText text;
        ScriptFailed(ShownText text) { super(text.get()); this.text = text; }
    }

    /**
     * {@link #guest} 와 같되 끝 코드를 돌려준다
     * @param commit 거짓이면 그만두기를 막지 않는다
     * @param script 게스트의 스크립트 경로
     * @param args 스크립트에 줄 인자
     * @return 스크립트의 끝 코드
     */
    private int guestCode(boolean commit, String script, String... args) throws IOException {
        String[] argv = new String[args.length + 1];
        argv[0] = script;
        System.arraycopy(args, 0, argv, 1, args.length);
        ProcessBuilder pb = LinuxRuntime.process("/usr/bin/bash", argv);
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
        if (free < need) throw new ShownFailure(Texts.get(R.string.install_no_space, need >> 20, free >> 20));
    }

    private void checkStop() throws IOException { if (stop) throw new Fetch.Cancelled(); }

    private GuestFiles.Source assets() { return path -> app.getAssets().open(path); }

    private static void mkdirs(File d) throws IOException {
        if (!d.isDirectory() && !d.mkdirs()) throw new IOException("폴더를 만들지 못함: " + d);
    }

    /**
     * 심링크를 따라가지 않고 폴더째 지운다 (rootfs 안의 링크는 /sdcard 같은 호스트를 가리킬 수 있다). 쓰기 권한 없는 폴더(0555) 안도.
     * 셸의 find·chmod·rm 으로 ({@link Trees}): rootfs 에는 이름이 UTF-8 이 아닌 파일이 있어 Java 로 돌면 abort 하거나 그 이름을 잃는다 (F-30)
     */
    static void deleteTree(File f) throws IOException { Trees.removeTree(f); }

    private void step(ShownText s) { step(s::get); }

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
    private synchronized void line(String l) {
        log.addLast(l);
        while (log.size() > LOG_LINES) log.removeFirst();
        PrintWriter w = logFile;
        if (w != null) w.println(Texts.onPhone(() -> shown(l)));
        changed();
    }

    private void changed() { for (Listener l : listeners) l.onChanged(); }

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
