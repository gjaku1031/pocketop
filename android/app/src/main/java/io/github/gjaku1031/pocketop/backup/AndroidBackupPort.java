package io.github.gjaku1031.pocketop.backup;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import io.github.gjaku1031.pocketop.headline.PhoneHeadline;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.session.Session;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 백업 진행 module({@link BackupRunner})의 Pocketop 쪽: 백업 파일 일({@link Backup}), 데스크탑 내리기·풀기(모니터 앱 module),
 * wake lock, 폰 머리줄. 메인 프로세스에 하나 ({@link #runner}).
 * 세션은 메인 스레드에서만, 이미 있을 때만 쓴다 (T21: 화면 없이 세션을 만들지 않는다).
 */
public final class AndroidBackupPort implements BackupRunner.Port {
    private static final String TAG = "Pocketop";   // 폰 화면(PocketopActivity)과 같은 태그
    /** 머리줄 진행 글의 열쇠 */
    private static final String HEADLINE_KEY = "backup";
    /** 데스크탑 프로그램이 내려갈 시간 (실기에서 잰 값). TODO(#490): 고정 시간 대신 데스크탑이 내려갔다는 신호를 기다린다 */
    private static final long SETTLE_MS = 1500;
    /** 메인 스레드의 답을 기다리는 상한 */
    private static final long MAIN_WAIT_SEC = 30;

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());

    /**
     * Pocketop 쪽 일을 만든다. 운영은 {@link #runner} 하나가 쥔다.
     *
     * @param app 아무 Context (앱의 것으로 바꿔 쓴다)
     */
    public AndroidBackupPort(Context app) { this.app = app.getApplicationContext(); }

    /** 프로세스에 하나인 백업 진행 module ({@link #runner}) */
    private static BackupRunner runner;

    /**
     * 백업 진행 module: 명령·디버그 백업이 모두 여기서 잡는다. 처음 부를 때 만든다. 아무 스레드에서.
     *
     * @param c 아무 Context (앱의 것으로 바꿔 쓴다)
     * @return 프로세스에 하나인 백업 진행 module
     */
    public static synchronized BackupRunner runner(Context c) {
        if (runner == null) runner = new BackupRunner(new AndroidBackupPort(c), io.github.gjaku1031.pocketop.guest.GuestWork.PROCESS);
        return runner;
    }

    /** 화면(PocketopActivity)이 세션에 붙어 있다: 데스크탑을 내리는 길이 거기 있다 */
    @Override public boolean screen() {
        return onMain(() -> {
            Session s = Session.ifMade();
            return s != null && s.hasUi();
        });
    }

    @Override public boolean holdDesktop(int why) {
        return onMain(() -> {
            Session s = Session.ifMade();
            if (s == null || !s.hasUi()) return false;
            s.apps().hold(why, null);
            return true;
        });
    }

    /** 백업 중 화면이 떨어졌어도 푼다 (T16): 모니터 앱 module 은 Activity 가 아니라 세션의 것이다 */
    @Override public void releaseDesktop(int why) {
        onMain(() -> {
            Session s = Session.ifMade();
            if (s != null) s.apps().release(why);
            return null;
        });
    }

    /** 수 분짜리 일: 화면이 꺼지거나 Pocketop 이 배경이어도 CPU 가 잠들지 않게 (실기에서 확인한 일) */
    @Override public Runnable awake(String what) {
        android.os.PowerManager.WakeLock w = Backup.awake(app, what);
        io.github.gjaku1031.pocketop.backup.LastBackup.running(app, true);
        return () -> {
            io.github.gjaku1031.pocketop.backup.LastBackup.running(app, false);
            w.release();
        };
    }

    @Override public void settle() throws InterruptedException { Thread.sleep(SETTLE_MS); }

    @Override public String export(char[] password, String picked, Consumer<String> progress) throws IOException {
        return picked == null ? Backup.export(app, password, progress::accept) : Backup.exportTo(app, Uri.parse(picked), password, progress::accept);
    }

    @Override public BackupRunner.Source picked(String uri) {
        Uri u = Uri.parse(uri);
        return source(u, Backup.displayName(app, u));
    }

    @Override public BackupRunner.Source find(String guestPath) throws IOException {
        if (guestPath.isEmpty()) {
            Uri u = Backup.latestExport(app);
            if (u == null) throw new ShownFailure(() -> Texts.get(R.string.backup_none_found));
            return source(u, Texts.get(R.string.backup_newest));
        }
        File f = io.github.gjaku1031.pocketop.command.GuestPath.hostFile(guestPath);
        // 폰에서 바로 열 수 없는 자리(avf 판의 우분투 안)면 없는 것으로 친다
        Uri u = f == null ? null : io.github.gjaku1031.pocketop.phonefiles.PhoneStorage.readable(app, f);
        if (u == null) throw new ShownFailure(() -> Texts.get(R.string.backup_no_file, guestPath));
        return source(u, guestPath);
    }

    /** 메모리에 없으면(프로세스가 다시 떴거나 다른 길로 내보냄) 다운로드/Pocketop 의 가장 최근 Pocketop 백업 */
    @NotShown("디버그 gui restoretest 의 답")
    @Override public BackupRunner.Source lastExport() {
        Uri u = Backup.lastExport;
        String from = "방금 내보낸 파일";
        if (u == null) { u = Backup.latestExport(app); from = "다운로드/Pocketop 의 최근 백업"; }
        return u == null ? null : source(u, from + " " + u);
    }

    private BackupRunner.Source source(Uri u, String name) {
        return new BackupRunner.Source() {
            @Override public String name() { return name; }
            @Override public boolean encrypted() throws IOException { return Backup.encrypted(app, u); }
            @Override public void needRoom() throws IOException { Backup.needRoom(app, u); }
            @Override public java.util.function.Supplier<String> restore(char[] password, Consumer<String> progress, boolean swap, boolean keepLocked) throws IOException {
                return Backup.restore(app, u, password, progress::accept, swap, keepLocked);
            }
        };
    }

    @Override public void progress(String text) { headline(h -> h.progress(HEADLINE_KEY, text)); }
    @Override public void progressEnd() { headline(h -> h.progressEnd(HEADLINE_KEY)); }
    @Override public void info(String text) { toast(PhoneHeadline.Toast.INFO, text); }
    @Override public void warn(String text) { toast(PhoneHeadline.Toast.WARN, text); }
    @Override public void log(String line) { Log.i(TAG, line); }

    private void toast(PhoneHeadline.Toast kind, String text) {
        Log.i(TAG, text);
        headline(h -> h.toast(kind, text));
    }

    /** 머리줄은 세션이 있을 때만, 메인 스레드에서 (보낸 차례대로 닿는다) */
    private void headline(Consumer<PhoneHeadline> c) {
        main.post(() -> {
            Session s = Session.ifMade();
            if (s != null) c.accept(s.headline());
        });
    }

    /**
     * 메인 스레드에서 돌리고 답을 기다린다 (메인 스레드에서 부르면 바로). 기다리는 사이 온 취소(interrupt)로는 돌아가지 않는다:
     * 데스크탑을 내렸는지 모른 채 돌아가면 풀지 못한다. interrupt 는 다시 세워 다음 기다림(settle)이 받는다
     */
    private <T> T onMain(Callable<T> c) {
        try {
            if (Looper.myLooper() == Looper.getMainLooper()) return c.call();
            FutureTask<T> f = new FutureTask<>(c);
            main.post(f);
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(MAIN_WAIT_SEC);
            boolean interrupted = false;
            try {
                for (;;) {
                    try { return f.get(end - System.nanoTime(), TimeUnit.NANOSECONDS); }
                    catch (InterruptedException e) { interrupted = true; }
                }
            } finally {
                if (interrupted) Thread.currentThread().interrupt();
            }
        } catch (Exception e) {
            throw new IllegalStateException("메인 스레드의 일이 실패", e);
        }
    }
}
