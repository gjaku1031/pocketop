package io.github.gjaku1031.pocketop.childlimit;

import android.content.Context;
import android.content.pm.PackageManager;
import android.provider.Settings;
import android.util.Log;

import io.github.gjaku1031.pocketop.capability.Api;
import io.github.gjaku1031.pocketop.pacesetter.Monitor;
import io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.pacesetter.PhoneCommand;
import io.github.gjaku1031.pocketop.pacesetter.SecureSettingsGrant;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 안드로이드의 자식 프로세스 한도를 푼다 ({@link ChildProcessLimit}). 받아 둔 {@code WRITE_SECURE_SETTINGS} 가 있으면 앱이 직접 쓰고,
 * 없으면 Pocketop 의 셸 권한({@link PhoneCommand}, 무선 디버깅)으로 쓴다 ({@link ChildProcessLimit#lift}).
 * 언제: 모니터가 꽂힐 때(데스크탑이 뜨기 전)와 셸 길이 막 됐을 때(페어링 직후, 기준 화면이 걸린 뒤). 설정은 폰에 남으므로 한 번 풀리면
 * 그 뒤로는 앱이 값을 읽어 보고 끝낸다 (셸에 붙지 않는다). 둘 다 안 되면 조르지 않고 로그 한 줄로 건너뛴다.
 * <p>
 * 본체와 닿는 곳은 {@link #follow} 하나 ({@code PocketopService} 가 부른다). 프로세스에 하나 ({@link #of}), 메인 프로세스에서만.
 * 일은 스레드 하나("pocketop-child-limit")에서 한다. 로그 태그 {@value #TAG}.
 */
public final class ChildProcessLimitKeeper {
    public static final String TAG = "PocketopChildLimit";
    /** 셸 전체 (adb 붙기 + 설정 쓰기·읽기) 상한: 메모리 정리와 같은 길이라 같은 값 */
    static final long SHELL_MS = 30_000;
    /** 계기: 모니터가 꽂힘 */
    private static final String MONITOR = "MONITOR";

    private static ChildProcessLimitKeeper instance;

    /**
     * 프로세스에 하나인 한도 지킴이를 꺼낸다 (처음 부를 때 만든다).
     *
     * @param c 아무 Context (앱 Context 를 쥔다)
     * @return 한도 지킴이
     */
    public static synchronized ChildProcessLimitKeeper of(Context c) {
        if (instance == null) instance = new ChildProcessLimitKeeper(c);
        return instance;
    }

    private final Context app;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pocketop-child-limit");
        t.setDaemon(true);
        return t;
    });
    private boolean following;
    private boolean attached;
    private PacesetterStatus seen;

    private ChildProcessLimitKeeper(Context c) { app = c.getApplicationContext(); }

    /**
     * 모니터와 기준 화면 일꾼을 듣기 시작한다 (메인 스레드, 여러 번 불러도 한 번).
     *
     * @param m 모니터 module: 꽂히면 한도를 푼다
     * @param p 기준 화면 일꾼: 셸 길이 막 열리면 한도를 푼다
     */
    public void follow(Monitor m, MonitorPacesetter p) {
        if (following) return;
        following = true;
        seen = p.status();
        m.listen(() -> monitor(m.connected()));
        p.addObserver(() -> {
            PacesetterStatus now = p.status();
            boolean opened = ChildProcessLimit.shellOpened(seen, now);
            seen = now;
            if (opened) check(now.name());
        });
        monitor(m.connected());
    }

    /** 메인 스레드 (모니터 module 의 알림). 꽂힌 채로 다시 오는 알림(모드 바뀜 등)에는 하지 않는다 */
    private void monitor(boolean now) {
        if (now == attached) return;
        attached = now;
        if (now) check(MONITOR);
    }

    /** @param why 로그에 적는 계기: {@link #MONITOR} 나 기준 화면 일꾼의 상태 이름 (PAIRED·APPLIED) */
    private void check(String why) { worker.execute(() -> unlimit(why)); }

    /** @return 지금 폰의 한도 값 (아무 스레드). 설정을 읽지 못하면 값이 없는 것으로 본다 */
    public ChildProcessLimit.Status status() {
        String global = null;
        try {
            global = Settings.Global.getString(app.getContentResolver(), ChildProcessLimit.SETTING);
        } catch (RuntimeException e) {
            // 숨은 이름이라 읽기를 막는 폰이 있을 수 있다: 값이 없는 것으로 보고 셸에서 풀며 확인한다
            Log.w(TAG, "설정을 읽지 못함", e);
        }
        return ChildProcessLimit.status(Api.level(), global, property(ChildProcessLimit.OVERRIDE_PROPERTY));
    }

    /** 숨은 SystemProperties.get: 공개 API 에 속성 읽기가 없다. 못 읽으면 null */
    @android.annotation.SuppressLint("PrivateApi")   // 속성을 읽는 공개 API 가 없다 (위)
    private static String property(String name) {
        try {
            return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, name);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** 뒷 스레드. 길은 {@link ChildProcessLimit#lift}: 받아 둔 권한이 있으면 셸에 붙지 않는다 */
    @NotShown("로그 한 줄")
    private void unlimit(String why) {
        try {
            ChildProcessLimit.Lift r = ChildProcessLimit.lift(Api.level(), phone);
            String line = r.log() + " (계기 " + why + ")";
            if (r.way() == ChildProcessLimit.Way.FAILED) Log.w(TAG, line);
            else Log.i(TAG, line);
        } catch (RuntimeException e) {
            // 일꾼 스레드가 죽으면 다음 때에도 풀지 못한다: 삼키고 로그만
            Log.w(TAG, "자식 프로세스 한도 풀기 실패 (계기 " + why + ")", e);
        }
    }

    @NotShown("로그에 붙는 까닭")
    private final ChildProcessLimit.Phone phone = new ChildProcessLimit.Phone() {
        @Override public ChildProcessLimit.Status read() { return status(); }

        @Override public boolean granted() {
            return app.checkSelfPermission(SecureSettingsGrant.PERMISSION) == PackageManager.PERMISSION_GRANTED;
        }

        @Override public String writeDirect() {
            try {
                return Settings.Global.putString(app.getContentResolver(), ChildProcessLimit.SETTING, "false") ? null : "putString 이 false";
            } catch (RuntimeException e) {
                // 권한을 받은 뒤 빼앗겼거나 제조사가 막았다: 원문은 여기 남기고 셸 길로 넘어간다
                Log.w(TAG, "설정을 직접 쓰지 못함", e);
                return "예외 (바로 위 로그)";
            }
        }

        @Override public ChildProcessLimit.Shell shell(String command) {
            // 일꾼 상주가 살아 있으면 그에게 (같은 명령, 같은 출력): 무선 디버깅에 붙지 않는다
            PhoneCommand.Result r = io.github.gjaku1031.pocketop.shellworker.ShellWorker.of(app).orShell(
                    io.github.gjaku1031.pocketop.shellworker.WorkerVerb.CHILD_LIMIT, command, SHELL_MS);
            return new ChildProcessLimit.Shell(r.ran(), r.ran() ? r.out() : "", r.ran() ? "" : r.why());
        }
    };
}
