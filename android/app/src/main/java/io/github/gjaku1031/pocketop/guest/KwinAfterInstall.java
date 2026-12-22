package io.github.gjaku1031.pocketop.guest;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.text.ShownText;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * 깔린 KWin 이 화면 버퍼를 잃어버리는 판이면 고친 꾸러미로 바꾼다 (ADR-0084, F-181). 할지는 {@link KwinUpdate} 가 정한다.
 * 받기(2.4 MB, 옛 팩으로 깐 폰은 11 MB)는 줄 밖에서 하고, 깔기만 데스크탑을 붙잡고 한다: 반쯤 바뀐 KWin 으로 뜨지 않게.
 * 데스크탑이 떠 있으면 닫지 않는다: 꺼 둔 데스크탑을 다시 띄울 때({@link #beforeDesktop})나 다음에 앱이 뜰 때 한다.
 * 안 되면 지금 KWin 을 그대로 쓰고 이유를 로그와 상태에 남긴다
 */
final class KwinAfterInstall implements AfterInstall {
    private static final String TAG = "PocketopGuestInstall";   // 설치의 로그와 한 이름
    /** 앱의 판 하나에서 해 보는 수의 상한: 깔리지 않는 꾸러미로 데스크탑을 켤 때마다 붙잡지 않게 */
    private static final int MOST = 3;
    /** 막 끈 데스크탑의 프로세스가 끝나기를 볼 횟수와 간격(밀리초): 15초까지. 넘으면 데스크탑을 열고 다음에 켤 때 다시 한다 */
    private static final int LOOKS = 30, LOOK_MS = 500;
    /** pocketop-kwin-install 의 끝 코드: 다른 apt 가 잠금을 쥐고 있어 아무것도 하지 못했다 */
    private static final int LOCKED = 75;

    /** 깔 때를 기다리는 까닭 */
    private enum Wait { NONE, /** 다른 우분투 일이 끝나기를 */ JOB, /** 꺼 둔 데스크탑을 다시 띄우기를 */ DESKTOP }

    private final GuestInstall install;
    private final Context app;
    private final InstallPort port;
    private final AtomicReference<Wait> wait = new AtomicReference<>(Wait.NONE);
    /** 고친 KWin 을 아직 넣지 못한 이유. 넣었거나 넣을 것이 없으면 null */
    private volatile Supplier<String> note;
    private final AtomicBoolean fetching = new AtomicBoolean();
    /** 바꾸는 동안 데스크탑을 붙잡는 짝. 한도는 Windows 프로그램 준비와 같다 */
    private final DesktopHold hold = GuestInstall.holdFor(GuestInstall.Job.KWIN);

    KwinAfterInstall(GuestInstall install, Context app, InstallPort port) {
        this.install = install;
        this.app = app;
        this.port = port;
    }

    @Override public GuestInstall.Job job() { return GuestInstall.Job.KWIN; }

    @Override public String note() { Supplier<String> n = note; return n == null ? null : n.get(); }

    /** 받은 deb 를 두는 곳. 드라이버처럼 2단계가 받는 자리와 따로 둔다 */
    private File debs() { return new File(install.downloads(), "kwin"); }

    private SharedPreferences prefs() { return app.getSharedPreferences("kwin-update", Context.MODE_PRIVATE); }

    @Override public void check() {
        if (!LinuxRuntime.available()) return;
        Map<String, DpkgStatus.Entry> have = KwinUpdate.installed(LinuxRuntime.root());
        boolean cut = KwinUpdate.interrupted(LinuxRuntime.root());
        KwinUpdate.Plan plan = KwinUpdate.plan(have, GuestState.read().desktopUsable(), cut);
        if (!plan.todo()) {
            if (plan == KwinUpdate.Plan.LEAVE) Log.i(TAG, "KWin 은 그대로 둠: 우리가 아는 판이 아님 " + have);
            note = null;
            dropDebs();
            return;
        }
        // 까는 도중에 끊긴 것은 세지 않는다: 반쯤 바뀐 채로 그만두면 우분투의 apt 도 막힌다
        if (!cut && prefs().getInt(GuestInstall.triesKey(), 0) >= MOST) {
            note = ShownText.of(R.string.kwin_gave_up)::get;
            Log.w(TAG, "고친 KWin 을 이 판에서 " + MOST + "번 깔지 못해 그만둠: " + have);
            return;
        }
        if (!fetching.compareAndSet(false, true)) return;
        install.spawn(() -> {
            try {
                Fetch.prune(debs(), GuestManifest.KWIN);
                for (GuestManifest.Pin p : KwinUpdate.needed(have)) Fetch.download(p, Fetch.file(debs(), p, ".deb"), null, null, 3000);
                File root = LinuxRuntime.root();
                if (!KwinUpdate.plan(KwinUpdate.installed(root), true, KwinUpdate.interrupted(root)).todo()) {
                    note = null;   // 그새 이어서 한 일이 바꿨다
                } else if (port.desktopRunning()) {
                    toDesktop(R.string.kwin_wait_desktop);
                } else {
                    start();
                }
            } catch (IOException | RuntimeException e) {
                failed(e);
            } finally {
                fetching.set(false);
            }
        });
    }

    /** 데스크탑을 붙잡고 깔기를 시작한다. 다른 일이 줄을 잡고 있으면 그 일이 끝난 뒤로 미룬다. @return 시작했다 */
    private boolean start() {
        if (!install.running()) {
            holdDesktop();
            if (install.start(new JobRecord(job(), false, 1))) return true;
            hold.end();
        }
        waits(Wait.JOB, R.string.kwin_busy);
        return false;
    }

    private void holdDesktop() {
        if (hold.held()) return;
        hold.begin(port.now());
        hold.watch(port, job());
    }

    private void waits(Wait what, int why) {
        wait.set(what);
        note = ShownText.of(why)::get;
        Log.i(TAG, "고친 KWin 을 받아 둠, 까는 것은 나중에: " + what);
    }

    /** 꺼 둔 데스크탑을 다시 띄울 때 한다 ({@link #beforeDesktop}). @param why 상태에 보일 까닭 */
    private void toDesktop(int why) {
        waits(Wait.DESKTOP, why);
        GuestInstall.deferToDesktop();
    }

    @Override public boolean beforeDesktop() { return wait.compareAndSet(Wait.DESKTOP, Wait.NONE) && start(); }

    @Override public void run() throws IOException {
        holdDesktop();   // 앱이 죽었다 이어서 하는 것이면 아직 붙잡지 않았다
        try {
            replace(false);
        } catch (IOException | RuntimeException e) {
            failed(e);
            throw e;
        }
    }

    @Override public void release() { hold.end(); }

    /** 자신이 끝난 것이면 다시 하지 않는다 */
    @Override public void jobEnded(GuestInstall.Job ended) {
        if (ended != job() && wait.compareAndSet(Wait.JOB, Wait.NONE)) port.thread(this::check, "pocketop-kwin-check");
    }

    /** 2단계와 '우분투 갱신' 끝에: 안 돼도 그 일은 된 것이다 (지금 KWin 으로 뜬다). 다음에 앱이 뜰 때 다시 한다 */
    void along() {
        try {
            replace(true);
        } catch (IOException | RuntimeException e) {
            failed(e);
            install.line("   " + note());
        }
    }

    /**
     * 깔린 것을 다시 보고, 바꿔야 하고 데스크탑이 돌지 않으면 깐다. 스크립트가 깔기 전에 새 KWin 이 뜨는지 보고, 안 되면 아무것도 바꾸지 않는다.
     *
     * @param fetch 거짓이면 받아 둔 deb 만 쓴다 ({@link #check} 가 받았다). 없으면 아무것도 하지 않는다
     */
    private void replace(boolean fetch) throws IOException {
        File root = LinuxRuntime.root();
        Map<String, DpkgStatus.Entry> have = KwinUpdate.installed(root);
        KwinUpdate.Plan plan = KwinUpdate.plan(have, GuestState.read().desktopUsable(), KwinUpdate.interrupted(root));
        if (!plan.todo()) return;
        if (plan == KwinUpdate.Plan.HOLD) {
            if (script("--holds")) done();
            return;
        }
        // 제 일(fetch 거짓)이면 데스크탑을 막 내리고 붙잡은 채다: 프로세스가 끝나기를 잠깐 기다린다. 다른 일의 끝에서는 데스크탑이 정말 돌고 있을 수 있다
        if (!KwinUpdate.closed(port::desktopRunning, fetch ? 0 : LOOKS, () -> port.sleep(LOOK_MS))) {
            // 다른 일의 끝이면 아직 받지 않았다: 그 일이 끝나면 check 가 받아 두고 데스크탑을 기다린다
            if (fetch) waits(Wait.JOB, R.string.kwin_wait_desktop);
            else toDesktop(R.string.kwin_wait_desktop);
            return;
        }
        List<String> debs = new ArrayList<>();
        for (GuestManifest.Pin p : KwinUpdate.needed(have)) {
            File deb = Fetch.file(debs(), p, ".deb");
            if (fetch) install.fetch(p, deb, ShownText.of(R.string.install_get_kwin));
            else if (!deb.isFile()) return;   // 끊긴 일을 이어서 하는데 받은 것이 없다: 이어지는 check 가 받는다
            debs.add(deb.getPath());
        }
        install.step(ShownText.of(R.string.notice_kwin_updating));
        SharedPreferences prefs = prefs();
        int tries = prefs.getInt(GuestInstall.triesKey(), 0);
        prefs.edit().putInt(GuestInstall.triesKey(), tries + 1).apply();
        if (!script(debs.toArray(new String[0]))) {
            prefs.edit().putInt(GuestInstall.triesKey(), tries).apply();
            return;
        }
        prefs.edit().remove(GuestInstall.triesKey()).apply();
        done();
    }

    /**
     * @param args pocketop-kwin-install 의 인자
     * @return 됐다. 다른 apt 가 잠금을 쥐고 있으면 데스크탑을 다시 띄울 때로 미루고 false
     * @throws IOException 다른 까닭으로 안 됐다
     */
    private boolean script(String... args) throws IOException {
        String script = "/usr/local/sbin/pocketop-kwin-install";
        int code = install.guestCode(true, script, args);
        if (code == 0) return true;
        if (code != LOCKED) throw new GuestInstall.ScriptFailed(script, code);
        toDesktop(R.string.kwin_busy);
        return false;
    }

    private void done() {
        note = null;
        dropDebs();
        Log.i(TAG, "고친 KWin 을 깔았음: " + KwinUpdate.installed(LinuxRuntime.root()));
    }

    private void failed(Exception e) {
        String why = FailureText.text(e);
        note = ShownText.of(R.string.kwin_failed, why)::get;
        Log.w(TAG, "고친 KWin 을 넣지 못함: 지금 것으로 쓰고 다음에 다시", e);
    }

    private void dropDebs() {
        try {
            GuestInstall.deleteTree(debs());
        } catch (IOException e) {
            Log.w(TAG, "받아 둔 KWin deb 를 지우지 못함", e);
        }
    }
}
