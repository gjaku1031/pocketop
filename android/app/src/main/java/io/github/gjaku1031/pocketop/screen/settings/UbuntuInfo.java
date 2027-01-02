package io.github.gjaku1031.pocketop.screen.settings;

import android.content.Context;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.backup.BackupRunner;
import io.github.gjaku1031.pocketop.capability.Gpu;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup;
import io.github.gjaku1031.pocketop.guest.CursorBlur;
import io.github.gjaku1031.pocketop.guest.GuestSize;
import io.github.gjaku1031.pocketop.guest.GuestState;
import io.github.gjaku1031.pocketop.guest.GuestWork;
import io.github.gjaku1031.pocketop.backup.LastBackup;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.Texts;

import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 설정의 우분투 묶음이 읽는 값. 도는 일과 설치 표시는 그때그때 읽고, 오래 걸리는 용량과 마지막 백업은 뒷 스레드에서 재어 둔다.
 * 메인 프로세스에 하나
 */
public final class UbuntuInfo {
    /** 쓰는 동안에도 용량이 바뀐다: 이보다 오래된 값은 보일 때 다시 잰다 (ms) */
    private static final long FRESH_MS = 5 * 60_000;
    private static final Pattern VERSION = Pattern.compile("\\d+\\.\\d+(\\.\\d+)?");
    @android.annotation.SuppressLint("StaticFieldLeak")   // 앱 Context 만 쥔다
    private static UbuntuInfo instance;

    /**
     * 프로세스에 하나인 것을 얻는다. 처음 부를 때 만든다.
     *
     * @param c 아무 Context (앱 Context 만 쥔다)
     * @return 하나인 것
     */
    public static synchronized UbuntuInfo of(Context c) {
        if (instance == null) instance = new UbuntuInfo(c.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final List<Runnable> observers = new CopyOnWriteArrayList<>();
    private GuestSize size;
    private long lastBackup, measuredAt;
    private boolean measuring;
    private CursorBlur.State blurSeen;

    private UbuntuInfo(Context app) {
        this.app = app;
        // 일이 시작되고 끝날 때. 끝나면 용량과 마지막 백업이 달라졌다
        GuestWork.PROCESS.addObserver(() -> {
            synchronized (this) { measuredAt = 0; }
            changed();
        });
    }

    /**
     * 값이 바뀔 때 부를 것을 단다. 바꾼 스레드에서 부른다 (뒷 스레드일 수 있다).
     *
     * @param r 부를 것
     */
    public void addObserver(Runnable r) { observers.add(r); }
    /**
     * {@link #addObserver} 로 단 것을 뗀다.
     *
     * @param r 단 것
     */
    public void removeObserver(Runnable r) { observers.remove(r); }
    /** 값이 바뀌었다고 단 것들을 부른다 (미룬 일을 고쳤을 때 따위). */
    public void changed() { for (Runnable r : observers) r.run(); }

    /** 재어 둔 값이 낡았다: 다음에 읽을 때 다시 잰다 */
    public void stale() {
        synchronized (this) { measuredAt = 0; }
        changed();
    }

    /**
     * 지금 값을 읽는다. 잰 용량이 5분보다 오래됐으면 뒷 스레드에서 다시 잰다 (다 재면 단 것들을 부른다).
     *
     * @return 우분투 묶음의 값
     */
    public SettingsUbuntu.Ubuntu read() {
        GuestState g = GuestState.read();
        io.github.gjaku1031.pocketop.appstop.DesktopOnly only = io.github.gjaku1031.pocketop.appstop.DesktopOnly.get();
        UbuntuSetup gi = UbuntuSetup.get(app);
        BackupRunner backups = io.github.gjaku1031.pocketop.backup.AndroidBackupPort.runner(app);
        UbuntuSetup.Job job = gi.job();   // 막 시작하거나 끝나는 사이에는 도는 일이 있어도 이름이 없을 수 있다
        String doing = gi.running() ? (job == null ? "" : job.title() + " · ") + gi.progress() : backups.now();
        GuestWork.Failure f = GuestWork.PROCESS.failed();
        String failed = f == null ? null : f.title() + ": " + f.why();
        Matcher m = g.base == null ? null : VERSION.matcher(g.base);
        GuestSize s;
        long at;
        CursorBlur.State blur;
        synchronized (this) {
            if (doing == null && !measuring && System.currentTimeMillis() - measuredAt > FRESH_MS) measure();
            s = size;
            at = lastBackup;
            if (!PocketopSettings.cursorBlur(app)) blurSeen = null;   // 껐다가 켜면 다시 해 보므로 앞의 까닭은 지난 것이다
            blur = blurSeen;
        }
        return new SettingsUbuntu.Ubuntu(g.installed, m != null && m.find() ? m.group() : "", g.rev, g.stage1Interrupted() || g.refreshNeeded(), g.desktopUnpacked,
                g.desktopUsable(), g.desktopRemovable, doing, gi.replaceStoppable(), failed, s,
                // 처음 재는 동안 백업이 없다고 하지 않게
                s == null ? Texts.get(R.string.settings_ubuntu_measuring) : LastBackup.text(at, System.currentTimeMillis(), ZoneId.systemDefault()), QuitLater.of(app).command(),
                Gpu.videoDecode(), gi.inVm(), only == null ? null : only.look(), gi.cut(), blur);
    }

    /** this 잠금 안에서 */
    private void measure() {
        measuring = true;
        new Thread(() -> {
            GuestSize s = null;
            long at = 0;
            CursorBlur.State blur = CursorBlur.State.CLOSED;
            try {
                at = LastBackup.at(app);
                s = UbuntuSetup.get(app).size();
                if (UbuntuSetup.get(app).inVm() && PocketopSettings.cursorBlur(app)) blur = CursorBlur.now().state();
            } finally {
                synchronized (this) {
                    size = s;
                    lastBackup = at;
                    if (blur != CursorBlur.State.CLOSED && blur != CursorBlur.State.UNKNOWN) blurSeen = blur;   // 데스크탑을 닫아도 본 것은 남는다
                    measuredAt = System.currentTimeMillis();
                    measuring = false;
                }
            }
            changed();
        }, "pocketop-ubuntu-info").start();
    }
}
