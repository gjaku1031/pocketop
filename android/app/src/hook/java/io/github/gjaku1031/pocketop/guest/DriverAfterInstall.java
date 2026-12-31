package io.github.gjaku1031.pocketop.guest;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.text.ShownText;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * 깔린 DD-Turnip 이 앱에 박힌 판({@link GuestManifest#TURNIP})과 다르면 드라이버만 갈아 끼운다 (메인 결정 12-20). 할지는 {@link TurnipUpdate} 가 정한다.
 * 그대로 두는 판({@link TurnipUpdate#KEPT})이면 하지 않는다.
 * 안 되면 옛 드라이버를 그대로 쓰고 이유를 로그와 상태에 남긴다. 다음에 앱이 뜰 때나 '우분투 갱신' 때 다시 한다
 */
final class DriverAfterInstall implements AfterInstall {
    private static final String TAG = "PocketopGuestInstall";   // 설치의 로그와 한 이름

    private final GuestInstall install;
    private final InstallPort port;
    /** 새 드라이버를 아직 넣지 못한 이유. 넣었거나 넣을 것이 없으면 null */
    private volatile Supplier<String> note;
    private final AtomicBoolean fetching = new AtomicBoolean();

    DriverAfterInstall(GuestInstall install, InstallPort port) {
        this.install = install;
        this.port = port;
    }

    @Override public GuestInstall.Job job() { return GuestInstall.Job.DRIVER; }

    @Override public String note() { Supplier<String> n = note; return n == null ? null : n.get(); }

    /** 드라이버만 받는 곳: 2단계가 받는 자리(guest-dl 바로 밑)와 따로 둔다. 2단계와 같은 .part 를 둘이 함께 쓰지 않게 */
    private File zip() { return Fetch.file(new File(install.downloads(), "driver"), GuestManifest.TURNIP, ".zip"); }

    /** 다 받아 sha256·크기를 확인한 뒤 갈아 끼우기만 줄에 세운다 */
    @Override public void check() {
        if (!LinuxRuntime.available()) return;
        TurnipUpdate.Plan plan = plan();
        if (plan == TurnipUpdate.Plan.CURRENT || plan == TurnipUpdate.Plan.NO_DESKTOP) zip().delete();   // 2단계가 새 판을 넣었으면 받아 둔 것은 필요 없다
        if (plan != TurnipUpdate.Plan.REPLACE) return;
        if (!fetching.compareAndSet(false, true)) return;
        install.spawn(() -> {
            try {
                File zip = zip();
                Fetch.prune(zip.getParentFile(), GuestManifest.TURNIP);
                Fetch.download(GuestManifest.TURNIP, zip, null, null, 3000);
                if (!install.start(new JobRecord(job(), false, 1))) {
                    note = ShownText.of(R.string.driver_busy)::get;
                    Log.i(TAG, "새 DD-Turnip 을 받았지만 다른 일이 돌아 다음에 넣음");
                }
            } catch (IOException | RuntimeException e) {
                failed(e);
            } finally {
                fetching.set(false);
            }
        });
    }

    /** 지금 할 일. 데스크톱이 도는지는 판이 다를 때만 본다 (/proc 을 훑는다) */
    private TurnipUpdate.Plan plan() {
        String have = TurnipUpdate.installed(LinuxRuntime.root()), want = GuestManifest.TURNIP.name;
        boolean desktop = GuestState.read().desktopUsable();
        boolean running = desktop && !want.equals(have) && !TurnipUpdate.kept(have) && port.desktopRunning();
        TurnipUpdate.Plan plan = TurnipUpdate.plan(have, want, desktop, running);
        if (plan == TurnipUpdate.Plan.DESKTOP_RUNNING) {
            note = ShownText.of(R.string.driver_wait_desktop)::get;
            Log.i(TAG, "DD-Turnip " + have + " → " + want + ": 데스크톱이 돌고 있어 다음에");
        } else if (plan != TurnipUpdate.Plan.REPLACE) {
            note = null;
        }
        return plan;
    }

    @Override public void run() throws IOException { replace(false); }

    /** '우분투 갱신' 끝에: 드라이버가 안 돼도 갱신은 된 것이다 (옛 드라이버로 뜬다) */
    void afterRefresh() {
        try {
            replace(true);
        } catch (IOException | RuntimeException e) {
            failed(e);
            install.line("   " + note());
        }
    }

    /**
     * 판이 다르고 데스크톱이 돌지 않으면 드라이버만 갈아 끼운다 ({@link TurnipUpdate#install}: 새 파일을 다 놓은 뒤 바꾸고, 판 표시는 맨 끝).
     * @param fetch 거짓이면 받아 둔 zip 만 쓴다 ({@link #check} 가 받았다). 없으면 아무것도 하지 않는다
     */
    private void replace(boolean fetch) throws IOException {
        String from = TurnipUpdate.installed(LinuxRuntime.root());
        TurnipUpdate.Plan plan = plan();
        if (plan == TurnipUpdate.Plan.DESKTOP_RUNNING) install.line("   " + note());
        if (plan != TurnipUpdate.Plan.REPLACE) return;
        File zip = zip();
        if (fetch) install.fetch(GuestManifest.TURNIP, zip, ShownText.of(R.string.install_get_gpu));
        else if (!zip.isFile()) return;   // 끊긴 일을 이어서 하는데 받은 것이 없다: 다음에 check 가 받는다
        put(zip);
        zip.delete();
        note = null;
        String was = from == null ? "?" : from;
        Log.i(TAG, "DD-Turnip 갈아 끼움: " + was + " → " + GuestManifest.TURNIP.name);
        install.line("   " + Texts.get(R.string.driver_updated, was, GuestManifest.TURNIP.name));
    }

    /**
     * 받은 zip 의 드라이버를 우분투에 넣는다. 2단계도 이것으로 처음 넣는다.
     *
     * @param zip 다 받아 확인한 {@link GuestManifest#TURNIP}
     */
    void put(File zip) throws IOException {
        install.step(ShownText.of(R.string.install_put_gpu));
        try (InputStream icd = port.asset(TurnipUpdate.ICD_ASSET)) {
            for (String left : TurnipUpdate.install(zip, LinuxRuntime.root(), icd)) install.line("   " + Texts.get(R.string.install_old_gpu_left, left));
        }
    }

    private void failed(Exception e) {
        String why = FailureText.text(e);
        note = ShownText.of(R.string.driver_failed, why)::get;
        Log.w(TAG, "새 DD-Turnip 을 넣지 못함: 옛 드라이버로 쓰고 다음에 다시", e);
    }
}
