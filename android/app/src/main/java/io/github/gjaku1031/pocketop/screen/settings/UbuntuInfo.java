package io.github.gjaku1031.pocketop.screen.settings;

import android.content.Context;

import io.github.gjaku1031.pocketop.PocketopApp;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.backup.BackupRunner;
import io.github.gjaku1031.pocketop.guest.GuestInstall;
import io.github.gjaku1031.pocketop.guest.GuestSize;
import io.github.gjaku1031.pocketop.guest.GuestState;
import io.github.gjaku1031.pocketop.guest.GuestWork;
import io.github.gjaku1031.pocketop.backup.LastBackup;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.session.QuitLater;
import io.github.gjaku1031.pocketop.text.Texts;

import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 설정의 우분투 묶음이 읽는 값 (#17). 도는 일과 설치 표시는 그때그때 읽고, 오래 걸리는 용량과 마지막 백업은 뒷 스레드에서 재어 둔다.
 * 메인 프로세스에 하나
 */
public final class UbuntuInfo {
    /** 쓰는 동안에도 용량이 바뀐다: 이보다 오래된 값은 보일 때 다시 잰다 (ms) */
    private static final long FRESH_MS = 5 * 60_000;
    private static final Pattern VERSION = Pattern.compile("\\d+\\.\\d+(\\.\\d+)?");
    @android.annotation.SuppressLint("StaticFieldLeak")   // 앱 Context 만 쥔다
    private static UbuntuInfo instance;

    public static synchronized UbuntuInfo of(Context c) {
        if (instance == null) instance = new UbuntuInfo(c.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final List<Runnable> observers = new CopyOnWriteArrayList<>();
    private GuestSize size;
    private long lastBackup, measuredAt;
    private boolean measuring;

    private UbuntuInfo(Context app) {
        this.app = app;
        // 일이 시작되고 끝날 때. 끝나면 용량과 마지막 백업이 달라졌다
        GuestWork.PROCESS.addObserver(() -> {
            synchronized (this) { measuredAt = 0; }
            changed();
        });
    }

    public void addObserver(Runnable r) { observers.add(r); }
    public void removeObserver(Runnable r) { observers.remove(r); }
    public void changed() { for (Runnable r : observers) r.run(); }

    public SettingsUbuntu.Ubuntu read() {
        GuestState g = GuestState.read();
        GuestInstall gi = GuestInstall.get(app);
        BackupRunner backups = ((PocketopApp) app).backups();
        String doing = gi.running() ? gi.job().title() + " · " + gi.progress() : backups.now();
        GuestWork.Failure f = GuestWork.PROCESS.failed();
        String failed = f == null ? null : f.title() + ": " + f.why();
        Matcher m = g.base == null ? null : VERSION.matcher(g.base);
        GuestSize s;
        long at;
        synchronized (this) {
            if (doing == null && !measuring && System.currentTimeMillis() - measuredAt > FRESH_MS) measure();
            s = size;
            at = lastBackup;
        }
        return new SettingsUbuntu.Ubuntu(g.installed, m != null && m.find() ? m.group() : "", g.rev, g.stage1Interrupted() || g.refreshNeeded(), g.desktopUnpacked,
                g.desktopUsable(), g.desktopRemovable, g.wine, doing, gi.replaceStoppable(), failed, s,
                // 처음 재는 동안 백업이 없다고 하지 않게
                s == null ? Texts.get(R.string.settings_ubuntu_measuring) : LastBackup.text(at, System.currentTimeMillis(), ZoneId.systemDefault()), QuitLater.of(app).command());
    }

    /** this 잠금 안에서 */
    private void measure() {
        measuring = true;
        new Thread(() -> {
            GuestSize s = null;
            long at = 0;
            try {
                at = LastBackup.at(app);
                s = GuestSize.measure(LinuxRuntime.root(), GuestInstall.get(app).freeBytes());
            } finally {
                synchronized (this) {
                    size = s;
                    lastBackup = at;
                    measuredAt = System.currentTimeMillis();
                    measuring = false;
                }
            }
            changed();
        }, "pocketop-ubuntu-info").start();
    }
}
