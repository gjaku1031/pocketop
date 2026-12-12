package io.github.gjaku1031.pocketop.update;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.function.IntConsumer;

/**
 * {@link ApkInstaller} 의 운영 adapter: PackageInstaller 세션. targetSdk 28 이라 시스템 설치 확인 창이 늘 한 번 뜬다.
 * 결과 Intent 는 {@link #result} 로 푼다 ({@link InstallResultReceiver}).
 */
final class SystemInstaller implements ApkInstaller {
    /** 결과 PendingIntent 용 application context (Activity 가 아니라 들고 있어도 새지 않는다) */
    private final Context app;
    private final PackageManager pm;
    private final String pkg;
    private final ApkCache apks;

    SystemInstaller(Context app, ApkCache apks) {
        this.app = app.getApplicationContext();
        PackageManager pm = this.app.getPackageManager();
        String pkg = this.app.getPackageName();
        this.pm = pm;
        this.pkg = pkg;
        this.apks = apks;
    }

    @Override public Installed installed() {
        int code;
        try { code = (int) pm.getPackageInfo(pkg, 0).getLongVersionCode(); }
        catch (PackageManager.NameNotFoundException e) { code = 0; }
        // getInstallSourceInfo 는 API 30 (minSdk 30). targetSdk 28 이어도 런타임 API 로 부를 수 있다.
        // 못 읽으면 개발 빌드로 본다: 배지가 빠질 뿐이고, 시험 빌드를 덮어쓰는 쪽보다 안전하다 (#109)
        String installing;
        try { installing = pm.getInstallSourceInfo(pkg).getInstallingPackageName(); }
        catch (PackageManager.NameNotFoundException e) { installing = null; }
        return Installed.of(code, installing, pkg);
    }

    @Override public void install(Release r, IntConsumer committing) throws Exception {
        File f = apks.file(r);
        PackageInstaller pi = pm.getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(pkg);
        params.setSize(f.length());
        int id = pi.createSession(params);
        boolean handedOver = false;
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (InputStream in = new FileInputStream(f); OutputStream out = s.openWrite("deck.apk", 0, f.length())) {
                byte[] buf = new byte[256 * 1024];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                s.fsync(out);
            }
            // 결과는 시스템이 EXTRA_STATUS 를 채워 보낸다 → 채울 수 있게 MUTABLE (API 31+ 에서 필요)
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? PendingIntent.FLAG_MUTABLE : 0);
            PendingIntent done = PendingIntent.getBroadcast(app, id, new Intent(app, InstallResultReceiver.class), flags);
            committing.accept(id);
            handedOver = true;
            s.commit(done.getIntentSender());
        } catch (Exception e) {
            // 번호를 넘기기 전이면 Updater 가 이 세션을 모르니 여기서 버린다 (넘긴 뒤면 Updater 가 버린다)
            if (!handedOver) abandon(id);
            throw e;
        }
    }

    @Override public void abandon(int session) {
        if (session < 0) return;
        try { pm.getPackageInstaller().abandonSession(session); }
        catch (Exception e) { Log.d(Updater.TAG, "세션 " + session + " 은 이미 끝남: " + e.getClass().getSimpleName()); }
    }

    /** 시스템이 보낸 세션 결과 Intent 를 푼다 */
    static InstallResult result(Intent result) {
        int id = result.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1);
        int status = result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String msg = result.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        @SuppressWarnings("deprecation") // getParcelableExtra(String, Class) 는 API 33+, minSdk 30
        Intent confirm = status == PackageInstaller.STATUS_PENDING_USER_ACTION ? result.getParcelableExtra(Intent.EXTRA_INTENT) : null;
        return new InstallResult(id, status, msg, confirm == null ? null
                : c -> c.startActivity(new Intent(confirm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
    }
}
