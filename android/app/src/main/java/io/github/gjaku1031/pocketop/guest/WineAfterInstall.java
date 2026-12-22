package io.github.gjaku1031.pocketop.guest;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.ShownText;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;

/**
 * 데스크탑이 있는데 Wine 이 없거나 모자란 폰에서 마저 깐다 (메인 결정 12-20, 화면 이름 'Windows 프로그램 준비'). 할지는 {@link WineFinish},
 * 무엇을 기다리는지는 {@link WineFinishState} 가 안다. 데스크탑을 처음 깔 때 함께 까는 것({@link #withDesktop})도 여기다.
 * <p>
 * 감싸개 {@code /usr/local/bin/wine} 이 없거나, 어느 FEX 인지 적힌 것이 없거나, 앞 판에서 공식 FEX 를 받지 못해 Hangover 의 FEX 로 둔 채면
 * {@code pocketop-wine-install --finish} 를 돌린다. 받는 것은 FEX(2 MB)와 없는 패키지(나눔 글꼴)뿐이고 깔린 패키지는 올리지 않는다.
 * Hangover 를 다시 받아야 하면 스크립트가 하지 않고 3 으로 끝난다.
 * 도는 동안 데스크탑은 내린 채다 ({@link GuestInstall.DesktopGate}). 이미 떠 있으면 닫지 않고 다음 데스크탑 시작 전으로 미룬다.
 * 망이 없거나 다른 일이 돌면 세지 않고 다음 실행에. 실패하면 앱의 판마다 {@link WineFinish#MOST} 번까지
 */
final class WineAfterInstall implements AfterInstall {
    private static final String TAG = "PocketopGuestInstall";   // 설치의 로그와 한 이름
    private static final String SCRIPT = "/usr/local/sbin/pocketop-wine-install";
    private static final String FEX = "var/lib/pocketop/wine-fex";
    /** 앞서 마저 깔기가 "할 수 없음"(깔린 Hangover 의 판이 다름)으로 끝났다: 다음에는 처음부터 깐다 */
    private static final String CANNOT = "cannot";

    private final GuestInstall install;
    private final Context app;
    private final InstallPort port;
    private final DesktopHold hold = GuestInstall.holdFor(GuestInstall.Job.WINE_FINISH);
    /** 이 프로세스에서 기다리는 것 (못 함·다른 일 뒤·데스크탑 시작 전) */
    private final WineFinishState state = new WineFinishState();
    /** 마지막으로 본 "Hangover 가 깔려 있다" (뒷 스레드에서 dpkg 상태로). 아직 보지 않았으면 null */
    private volatile Boolean hangoverSeen;

    WineAfterInstall(GuestInstall install, Context app, InstallPort port) {
        this.install = install;
        this.app = app;
        this.port = port;
    }

    @Override public GuestInstall.Job job() { return GuestInstall.Job.WINE_FINISH; }

    private SharedPreferences prefs() { return app.getSharedPreferences("wine-finish", Context.MODE_PRIVATE); }

    @Override public void check() {
        String why = start(false, true);
        if (why != null && !why.isEmpty()) Log.i(TAG, "Windows 프로그램 준비: " + why);
    }

    /** 데스크탑은 방금 꺼졌으므로 떠 있는지는 다시 보지 않는다. 메인 스레드라 dpkg 상태도 다시 읽지 않고 미룰 때 본 것을 쓴다 */
    @Override public boolean beforeDesktop() { return state.desktopStarting() && start(false, false) == null; }

    @Override public void release() { hold.end(); }

    @Override public void jobEnded(GuestInstall.Job ended) {
        if (state.jobEnded(ended == job())) port.thread(this::check, "pocketop-wine-finish");
    }

    /** @return {@link GuestInstall#wineFinishRetry} */
    String retry() { return start(true, true); }

    /** @return {@link GuestInstall#wineFinishLater} */
    boolean later() {
        if (!holding()) return false;
        hold.end();
        return true;
    }

    /** @return {@link GuestInstall#wineFinishHolding} */
    boolean holding() { return finishing() && hold.held(); }

    /** @return {@link GuestInstall#wineFinishing} */
    boolean finishing() { return install.running() && install.job() == job(); }

    /** @return {@link GuestInstall#wineFinishNeeded} */
    boolean needed() { return state.needed() && !finishing(); }

    /**
     * @param asked 사람이 시켰다 (횟수·'나중에' 를 따지지 않는다)
     * @param checkDesktop 데스크탑이 떠 있는지 본다 (떠 있으면 닫지 않고 미룬다)
     * @return 시작하지 못한 까닭 (사람에게 보일 글, 로그에만 남긴 것이면 빈 글), 시작했으면 null
     */
    private String start(boolean asked, boolean checkDesktop) {
        if (!LinuxRuntime.available()) return Texts.get(R.string.notice_no_ubuntu);
        if (!asked && !state.auto()) {
            Log.i(TAG, "Windows 프로그램 준비: 이 실행에서는 못 한 뒤라 저절로 다시 하지 않음 ('다시 시도' 를 기다림)");
            return "";
        }
        File root = LinuxRuntime.root();
        GuestState g = GuestState.read();
        // 감싸개는 게스트 경로를 가리키는 링크라 폰에서는 끊겨 보인다: 링크 자체를 본다
        boolean wrapper = Files.exists(new File(root, "usr/local/bin/wine").toPath(), LinkOption.NOFOLLOW_LINKS);
        SharedPreferences prefs = prefs();
        int tries = prefs.getInt(GuestInstall.triesKey(), 0);
        boolean fexNow = new File(root, FEX).lastModified() >= port.installedAt();
        boolean busy = install.running(), net = port.online();
        // 표시 파일이 아니라 지금 깔린 Hangover 로 본다 (dpkg 상태): 0.5.5 의 확장이 깐 것도(앱의 표시가 없다).
        // 앱이 깐 표시가 있는데 Hangover 가 없으면 사람이 지운 것이다 (apt remove): 저절로 다시 깔지도, 권하지도 않는다 (리뷰 12-20)
        // 데스크탑을 다시 띄우기 직전(checkDesktop 이 false, 메인 스레드)에는 수 MB 의 dpkg 상태를 읽지 않고, 미룰 때 뒷 스레드에서 본 것을 쓴다
        Boolean seen = hangoverSeen;
        boolean hangover = !checkDesktop && seen != null ? seen : GuestState.hangoverInstalled(root);
        hangoverSeen = hangover;
        boolean removed = !asked && WineFinish.removed(g.wine, hangover);
        boolean cannot = prefs.getBoolean(CANNOT, false);
        // 모바일 데이터라도 사람이 '다시 시도' 를 눌렀으면 받는다
        boolean metered = !asked && port.metered();
        boolean desktop = g.desktopUsable();
        WineFinish.Plan plan = WineFinish.plan(desktop, hangover, removed, cannot, wrapper, g.wineFex, fexNow, busy, net, metered, asked ? 0 : tries, false);
        // 데스크탑이 떠 있는지는 돌릴 때만 본다 (/proc 을 훑는다)
        if (plan == WineFinish.Plan.RUN && checkDesktop && port.desktopRunning())
            plan = WineFinish.plan(desktop, hangover, removed, cannot, wrapper, g.wineFex, fexNow, busy, net, metered, asked ? 0 : tries, true);
        Log.i(TAG, "Windows 프로그램 준비: " + plan + (WineFinish.full(hangover, cannot) ? " (처음부터)" : "") + " (표시 " + g.wine + ", Hangover " + hangover
                + (removed ? " 사람이 지움" : "") + ", 감싸개 " + wrapper + ", 번역기 " + g.wineFex + ", 해 본 수 " + tries + ", 다른 일 " + busy + ", 망 " + net
                + (metered ? " 데이터" : "") + (asked ? ", 사람이 시킴" : "") + ")");
        state.planned(plan, busy);
        install.changed();
        switch (plan) {
            case NONE: return Texts.get(R.string.wine_finish_nothing);
            case GAVE_UP: return "";
            case METERED: return Texts.get(R.string.wine_finish_metered);
            case LATER:
                return busy ? Texts.get(R.string.ubuntu_busy, install.status()) : Texts.get(R.string.wine_finish_offline);
            case DESKTOP_RUNNING:
                GuestInstall.deferToDesktop();
                return Texts.get(R.string.wine_finish_desktop_open);
            default: break;
        }
        prefs.edit().putInt(GuestInstall.triesKey(), tries + 1).apply();
        hold.begin(port.now());
        if (!install.start(new JobRecord(job(), false, 1))) {
            hold.end();
            prefs.edit().putInt(GuestInstall.triesKey(), tries).apply();
            state.refused();
            return Texts.get(R.string.ubuntu_busy, install.status());
        }
        hold.watch(port, job());
        return null;
    }

    /**
     * 멈추지 않는다 ('나중에' 는 데스크탑만 연다, {@link #later}).
     * 안 되면 상시 알림·데스크탑 타일에 보이고 '다시 시도' 를 기다린다. 할 수 없는 상태였으면 이 판에서는 그만둔다
     */
    @Override public void run() throws IOException {
        install.step(ShownText.of(R.string.notice_wine_preparing));
        SharedPreferences prefs = prefs();
        // Hangover 가 없으면(Wine 이 없던 폰) 처음부터: 약 310 MB 를 받는다. 있으면 없는 것만 (--finish, Hangover 는 받지 않음)
        boolean full = WineFinish.full(GuestState.hangoverInstalled(LinuxRuntime.root()), prefs.getBoolean(CANNOT, false));
        int code = full ? install.guestCode(true, SCRIPT) : install.guestCode(true, SCRIPT, "--finish");
        if (code == 0 && full) prefs.edit().remove(CANNOT).apply();
        if (code == WineFinish.CANNOT && !full) prefs.edit().putBoolean(CANNOT, true).apply();
        int tries = prefs.getInt(GuestInstall.triesKey(), 1);
        prefs.edit().putInt(GuestInstall.triesKey(), WineFinish.after(tries, code)).apply();
        Log.i(TAG, "Windows 프로그램 준비 (" + tries + "/" + WineFinish.MOST + "): 끝 코드 " + code + ", x86 번역기 "
                + GuestState.read().wineFex);
        state.finished(code == 0);
        if (code == 0) return;
        // 안 됐다: 상시 알림·홈 타일에 보이고, 이 실행에서는 사람이 '다시 시도' 를 누를 때까지 다시 돌지 않는다
        // 3: 깔린 Hangover 의 판이 다름 (0.5.5 의 확장이 깐 것 등). '다시 시도' 는 처음부터 깔아 맞는 판을 받는다
        if (code == WineFinish.CANNOT && !full) throw new ShownFailure(Texts.get(R.string.wine_finish_switch));
        throw new ShownFailure(Texts.get(R.string.install_script_failed, "pocketop-wine-install", code));
    }

    /**
     * 데스크탑 설치의 끝: Wine (데스크탑의 일부, 메인 결정 12-20). 같은 진행 표시 안에서 단계가 이어진다.
     * 안 돼도 데스크탑 설치는 끝난다: 데스크탑을 못 쓰게 되면 안 된다. 'Windows 프로그램 준비 못 함 · 다시 시도' 만 남는다 ({@link #needed})
     */
    void withDesktop() {
        int code = -1;
        try {
            install.step(ShownText.of(R.string.notice_wine_preparing));
            code = install.guestCode(true, SCRIPT);
        } catch (IOException e) {
            Log.w(TAG, "데스크탑과 함께 까는 Wine 이 안 됨", e);
        }
        state.finished(code == 0);
        if (code != 0) {
            Log.w(TAG, "데스크탑과 함께 까는 Wine 이 안 됨: 끝 코드 " + code + " (데스크탑 설치는 끝남)");
            install.line("!! " + Texts.get(R.string.wine_finish_failed));
        }
    }
}
