package io.github.gjaku1031.pocketop.update;

import android.content.Context;
import android.util.Log;

import io.github.gjaku1031.pocketop.settings.PocketopSettings;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 자체 업데이트: 고른 채널({@link Channel})의 최신 GitHub Release 확인 → APK 받기 → PackageInstaller 로 설치.
 * Pocketop 이 켜질 때(PocketopService 시작)와 그 뒤 한 시간마다 확인하고, 새 버전은 {@link UpdateOffer} 가 Pocketop 알림으로 묻는다.
 * 설치가 끝나면 이 프로세스는 내려가고, 새 버전의 PocketopService 는 AutoStartReceiver 가 띄운다.
 *
 * 여기엔 진행 규칙만 둔다 (busy 잠금, 같은 버전 한 번만 알리기, 설치 시간 초과, 지난 세션 결과 무시 …).
 * 바깥 일은 seam 셋 뒤에: 릴리스 읽기 {@link ReleaseSource}, APK 설치 {@link ApkInstaller}, 실행 {@link Runner} (시험은 가짜로 바꾼다).
 * 상태는 메인 스레드에서만 바꾼다. 네트워크·파일 일은 뒷 스레드에서 하고 결과를 메인으로 넘긴다.
 * Context 는 이 필드에 두지 않는다 (static 싱글턴이라 누수 경고): 필요한 곳에서 받는다. 결과 PendingIntent 용 application context 만 SystemInstaller 가 든다.
 */
public final class Updater {
    static final String TAG = "PocketopUpdate";
    /** 주기 확인 간격 */
    static final long PERIOD_MS = 60 * 60 * 1000L;
    /**
     * 설치 세션을 보낸 뒤 결과가 이만큼 오지 않으면 세션을 버리고 설치 대기로 되돌린다.
     * 시스템 설치 창이 다른 앱에 가려져 버려지면 결과가 안 오고, 그동안 busy 라 주기 확인도 멈추기 때문.
     */
    static final long INSTALL_TIMEOUT_MS = 10 * 60 * 1000L;

    private static Updater instance;

    /**
     * 프로세스에 하나인 것을 꺼낸다. 처음 부를 때 GitHub·PackageInstaller·메인 Handler 로 만든다.
     *
     * @param c 아무 Context (쥐지 않는다)
     * @return 늘 같은 것
     */
    public static synchronized Updater get(Context c) {
        if (instance == null) {
            Context app = c.getApplicationContext();
            ApkCache apks = new ApkCache(new java.io.File(app.getCacheDir(), "update"));
            instance = new Updater(
                    new GitHubSource(app.getSharedPreferences("pocketop-update", Context.MODE_PRIVATE),
                            () -> Channel.of(PocketopSettings.updateChannel(app)), app.getPackageManager(), app.getPackageName(), apks),
                    new SystemInstaller(app, apks),
                    new MainRunner());
        }
        return instance;
    }

    private final ReleaseSource source;
    private final ApkInstaller installer;
    private final Runner runner;
    private final List<Runnable> observers = new ArrayList<>();
    private volatile UpdateState state = UpdateState.IDLE;
    /** 확인·받기·설치 중 하나가 돌고 있음 (메인 스레드에서만) */
    private boolean busy;
    /** 결과를 기다리는 설치 세션 (-1 = 없음). 뒷 스레드가 commit 전에 쓰고 메인이 읽는다 */
    private volatile int installSession = -1;
    /** 그 세션의 시스템 설치 확인 창 (타일을 다시 누르면 새 세션 대신 이것을 다시 띄운다) */
    private Consumer<Context> installConfirm;
    /** 확인·받기 도중에 채널이 바뀌었다: 그 결과는 옛 채널의 것이다 */
    private boolean stale;
    /** {@link #installed()} 가 처음 읽은 값 (메인 스레드에서만) */
    private volatile Installed installed;

    /** 테스트는 가짜 seam 으로 직접 만든다. 운영은 {@link #get} */
    Updater(ReleaseSource source, ApkInstaller installer, Runner run) {
        this.source = source;
        this.installer = installer;
        this.runner = run;
    }

    // ================= 상태 =================
    /**
     * 지금 상태. 아무 스레드에서나 읽어도 된다 (바꾸지 않는 값).
     *
     * @return 지금 상태 (null 아님)
     */
    public UpdateState state() { return state; }

    /**
     * 상태가 바뀌면 부를 것을 단다. 메인 스레드에서 단다.
     *
     * @param r 메인 스레드에서 불린다
     */
    public void addObserver(Runnable r) { observers.add(r); }
    /**
     * {@link #addObserver} 로 단 것을 뗀다.
     *
     * @param r 단 것과 같은 객체
     */
    public void removeObserver(Runnable r) { observers.remove(r); }

    private void set(UpdateState s) {
        state = s;
        for (Runnable r : new ArrayList<>(observers)) r.run();
    }

    /**
     * 토큰 만료까지 남은 날.
     *
     * @return 다 채운 날 수 (지났으면 음수). 만료를 모르면(토큰 없음·classic 토큰) null
     */
    public Long tokenDaysLeft() {
        Instant e = source.tokenExpiry();
        return e == null ? null : TokenExpiry.daysLeft(e, Instant.now());
    }

    /**
     * 토큰 만료 시각 (마지막 응답 머리에서 읽은 것).
     *
     * @return 만료 시각. 모르면 null
     */
    public Instant tokenExpiry() { return source.tokenExpiry(); }

    /**
     * 저장된 토큰이 있는지 (풀어 보지는 않는다, 메인 스레드용).
     *
     * @return 있으면 true
     */
    public boolean hasToken() { return source.hasToken(); }

    /**
     * 저장된 토큰이 있는데 저장소가 공개돼 더 쓰지 않는지.
     *
     * @return 그렇다면 true ({@link TokenOffer} 가 지울지 묻는다)
     */
    public boolean tokenUnneeded() { return source.tokenUnneeded(); }

    /**
     * 시험용 debug 종류가 깔려 있는지 ({@link Installed#devBuild}).
     *
     * @return debug 빌드면 true
     */
    public boolean devBuild() { return installed().devBuild; }

    /**
     * 깔린 Pocketop 의 번호.
     *
     * @return versionCode (프로세스 동안 바뀌지 않는다)
     */
    public int installedCode() { return installed().versionCode; }

    /**
     * 깔린 Pocketop (번호, 개발 빌드인지). 처음 한 번만 읽어 둔다: 설치되면 이 프로세스가 내려가므로
     * 프로세스 수명 동안 바뀌지 않고, 타일을 그릴 때마다 메인 스레드에서 PackageManager 를 부르지 않게.
     */
    Installed installed() {
        if (installed == null) installed = installer.installed();
        return installed;
    }

    /**
     * 업데이트 타일 글자: 지금 상태 + 토큰 만료 + 개발 빌드면 배지 없음.
     *
     * @return 그릴 글자
     */
    public UpdateState.Tile tile() { return state.tile(tokenDaysLeft(), installed().devBuild); }

    /**
     * 상태 한 줄 (설정 화면, pocketop_status). 아무 스레드에서나 불러도 된다: 바꾸지 않는 값만 읽는다.
     *
     * @return "윗줄 · 아랫줄" 꼴 (앱의 언어)
     */
    public String line() {
        UpdateState.Tile t = tile();
        return t.label + (t.sub == null || t.sub.isEmpty() ? "" : " · " + t.sub);
    }

    /** 뒷 스레드에서 난 예외를 이유 하나로 (UpdateFailure 가 아니면 fallback) */
    private static UpdateFailure asFailure(Exception e, UpdateFailure.Reason fallback) {
        if (e instanceof UpdateFailure) return (UpdateFailure) e;
        if (e instanceof java.io.IOException) return UpdateFailure.fromIo((java.io.IOException) e);
        return new UpdateFailure(fallback, "예상 밖 예외", e);
    }

    // ================= 토큰 =================
    /**
     * 붙여 넣은 토큰을 뒷 스레드에서 암호화해 저장하고(Keystore), 끝나면 메인에서 onSaved 또는 onError 를 부른 뒤 확인한다.
     *
     * @param t       붙여 넣은 토큰 (앞뒤 빈칸은 뗀다)
     * @param onSaved 저장했을 때 (메인 스레드, 그 뒤 곧 확인)
     * @param onError 저장하지 못했을 때 (메인 스레드)
     */
    public void setToken(String t, Runnable onSaved, Runnable onError) {
        String trimmed = t.trim();
        runner.background("pocketop-update-token", () -> {
            try {
                source.saveToken(trimmed);
                runner.post(() -> { onSaved.run(); check(); });
            } catch (Exception e) {
                Log.w(TAG, "토큰 저장 실패: " + e.getClass().getSimpleName());
                runner.post(onError);
            }
        });
    }

    /** 토큰을 지운다. 그 뒤로는 토큰 없이 확인한다 (비공개 저장소면 다음 확인이 '토큰 필요' 로 실패) */
    public void clearToken() {
        source.clearToken();
        check();
    }

    // ================= 주기 확인 =================
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            check();
            runner.postDelayed(this, PERIOD_MS);
        }
    };

    /** PocketopService 가 살아 있는 동안 지금 한 번, 그 뒤 한 시간마다 */
    public void startPeriodic() {
        runner.cancel(tick);
        runner.post(tick);
    }

    /** 주기 확인을 멈춘다 (PocketopService 가 내려갈 때) */
    public void stopPeriodic() { runner.cancel(tick); }

    // ================= 채널 =================
    /**
     * 채널이 바뀌었다 (메인 스레드): 알던 새 버전과 받아 둔 APK 를 버리고 새 채널을 확인한다. 돌고 있는 일이 있으면 끝난 뒤에.
     * 깔린 것보다 낮은 번호는 받지 않으니, 개발판에서 안정판으로 바꾸면 다음 안정판부터 받는다
     */
    public void channelChanged() {
        if (busy) { stale = true; return; }
        stale = false;
        source.clearApks();
        state = UpdateState.IDLE;
        check();
    }

    /** 돌던 일이 끝난 자리에서: 그새 채널이 바뀌었으면 결과를 버리고 다시 확인한다 */
    private boolean dropStale() {
        if (!stale) return false;
        channelChanged();
        return true;
    }

    // ================= 확인 =================
    /** 최신 릴리스를 본다. 받는 중·설치 중이면 건너뛴다. 실패해도 알던 새 버전·받아 둔 APK 는 지킨다 */
    public void check() {
        if (busy) return;
        busy = true;
        set(state.checking());
        Installed installed = installed();
        runner.background("pocketop-update-check", () -> {
            try {
                Release r = source.latest();
                runner.post(() -> {
                    busy = false;
                    if (dropStale()) return;
                    boolean downloaded = state.phase == UpdateState.Phase.READY && source.hasApk(state.release);
                    UpdateState s = state.checkSucceeded(installed.versionCode, r, downloaded);
                    if (s.phase == UpdateState.Phase.LATEST) source.clearApks();
                    // 새 버전은 업데이트 타일이 보여 준다. 로그는 처음 찾았을 때만
                    if (s.phase == UpdateState.Phase.AVAILABLE && state.phase != UpdateState.Phase.AVAILABLE) {
                        Log.i(TAG, "새 버전 " + r.versionCode + " (깔린 것 " + installed.versionCode + (installed.devBuild ? ", 개발 빌드라 배지 없음" : "") + ")");
                    }
                    set(s);
                });
            } catch (Exception e) {
                UpdateFailure f = asFailure(e, UpdateFailure.Reason.SERVER);
                Log.w(TAG, "확인 실패 " + f.reason + ": " + f.getMessage(), f.getCause());
                runner.post(() -> { busy = false; if (!dropStale()) set(state.checkFailed(f)); });
            }
        });
    }

    // ================= 받기 =================
    /**
     * 새 버전 APK 를 앱 캐시에 받고 확인한 뒤 onReady 를 부른다 (메인 스레드). 다른 일이 돌거나 알던 새 버전이 없으면 아무것도 하지 않는다.
     *
     * @param onReady 받았을 때 (메인 스레드, 보통 곧 {@link #install})
     */
    public void download(Runnable onReady) {
        Release r = state.release;
        if (busy || r == null) return;
        busy = true;
        set(UpdateState.downloading(r, 0));
        runner.background("pocketop-update-download", () -> {
            try {
                source.fetchApk(r, p -> runner.post(() -> { if (state.phase == UpdateState.Phase.DOWNLOADING) set(UpdateState.downloading(r, p)); }));
                runner.post(() -> { busy = false; if (dropStale()) return; set(UpdateState.ready(r)); onReady.run(); });
            } catch (Exception e) {
                UpdateFailure fail = asFailure(e, UpdateFailure.Reason.DOWNLOAD_FAILED);
                Log.w(TAG, "받기 실패 " + fail.reason + ": " + fail.getMessage(), fail.getCause());
                runner.post(() -> { busy = false; if (!dropStale()) set(UpdateState.failed(fail, r)); });
            }
        });
    }

    // ================= 설치 =================
    private final Runnable installTimeout = () -> {
        if (state.phase != UpdateState.Phase.INSTALLING) return;
        Log.w(TAG, "설치 결과가 " + INSTALL_TIMEOUT_MS / 60000 + "분 동안 안 옴 → 세션 " + installSession + " 버리고 설치 대기로");
        endInstall();
        if (!dropStale()) set(UpdateState.ready(state.release));
    };

    /** 설치 세션을 끝낸다 (버린다). 그 세션의 결과가 늦게 와도 installSession 이 달라 무시된다 */
    private void endInstall() {
        runner.cancel(installTimeout);
        if (installSession >= 0) installer.abandon(installSession);
        installSession = -1;
        installConfirm = null;
        busy = false;
    }

    /** 받아 둔 APK 를 설치 세션으로 설치한다. targetSdk 28 이라 시스템 설치 확인 창이 늘 한 번 뜬다 */
    public void install() {
        Release r = state.release;
        if (busy || state.phase != UpdateState.Phase.READY) return;
        busy = true;
        set(UpdateState.installing(r));
        runner.postDelayed(installTimeout, INSTALL_TIMEOUT_MS);
        runner.background("pocketop-update-install", () -> {
            try {
                // 결과가 commit 직후에 올 수 있으니 세션 번호를 먼저 적는다
                installer.install(r, id -> {
                    installSession = id;
                    Log.i(TAG, "설치 세션 " + id + " 보냄 (" + r.versionCode + ")");
                });
            } catch (Exception e) {
                Log.w(TAG, "설치 세션 실패", e);
                runner.post(() -> {
                    endInstall(); // 번호를 받은 세션이면 버린다 (받기 전이면 installer 가 버렸다)
                    if (dropStale()) return;
                    set(UpdateState.failed(asFailure(e, UpdateFailure.Reason.INSTALL_FAILED), r));
                });
            }
        });
    }

    /**
     * 설치 중에 타일을 다시 눌렀을 때: 새 세션을 만들지 않고 그 세션의 시스템 확인 창을 다시 띄운다
     * (확인 창이 다른 앱에 가려진 경우). 아직 세션을 쓰는 중이면 아무것도 하지 않는다.
     *
     * @param c 확인 창을 띄울 Context (앞에 있는 Activity)
     */
    public void reopenInstall(Context c) {
        if (state.phase != UpdateState.Phase.INSTALLING || installConfirm == null) return;
        installConfirm.accept(c);
    }

    /** InstallResultReceiver 가 넘겨준 세션 결과 (메인 스레드) */
    void onInstallResult(Context c, InstallResult result) {
        Log.i(TAG, "설치 결과 세션 " + result.session + " 상태 " + result.status + " " + result.message);
        if (result.session != installSession) { Log.i(TAG, "지난 세션 결과라 무시 (지금 " + installSession + ")"); return; }
        if (result.status == android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION && result.confirm != null) {
            // 시스템 설치 확인 창. 사용자가 방금 타일·확인창을 눌러 Pocketop 이 앞에 있으므로 띄울 수 있다
            installConfirm = result.confirm;
            result.confirm.accept(c);
            return;
        }
        if (result.status == android.content.pm.PackageInstaller.STATUS_SUCCESS) return; // 곧 프로세스가 내려가고 새 버전이 뜬다
        Release r = state.release;
        endInstall();
        if (dropStale()) return;
        UpdateFailure f = UpdateFailure.fromInstallStatus(result.status, result.message);
        // 취소만 했으면 받아 둔 APK 는 남겨 다시 누르면 바로 설치 확인
        set(f.reason == UpdateFailure.Reason.CANCELLED && r != null ? UpdateState.ready(r) : UpdateState.failed(f, r));
    }
}
