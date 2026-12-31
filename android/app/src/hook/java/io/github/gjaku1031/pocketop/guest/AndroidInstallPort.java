package io.github.gjaku1031.pocketop.guest;

import android.content.Context;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Paths;

/** {@link InstallPort} 의 안드로이드 쪽. 판단은 없다: 묻는 대로 답하고 시키는 대로 한다 */
final class AndroidInstallPort implements InstallPort {
    private final Context app;

    /** @param app 앱 Context */
    AndroidInstallPort(Context app) { this.app = app; }

    @Override public boolean online() {
        try {
            ConnectivityManager cm = app.getSystemService(ConnectivityManager.class);
            NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override public boolean metered() {
        try {
            return app.getSystemService(ConnectivityManager.class).isActiveNetworkMetered();
        } catch (RuntimeException e) {
            return true;
        }
    }

    @Override public long installedAt() {
        try {
            return app.getPackageManager().getPackageInfo(app.getPackageName(), 0).lastUpdateTime;
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    @Override public InputStream asset(String path) throws IOException { return app.getAssets().open(path); }

    @Override public ProcessBuilder script(String... argv) { return LinuxRuntime.process("/usr/bin/bash", argv); }

    @Override public ProcessBuilder unzstd(File packed) { return LinuxRuntime.process("/usr/bin/zstd", "-dc", packed.getPath()); }

    @Override public boolean videoDecode() { return VideoDecode.on(app); }

    @Override public boolean connects(File socket) {
        try (LocalSocket s = new LocalSocket()) {
            s.connect(new LocalSocketAddress(socket.getPath(), LocalSocketAddress.Namespace.FILESYSTEM));
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    @Override public boolean desktopRunning() { return DesktopRunning.look(Paths.get("/proc"), LinuxRuntime.root()); }

    @Override public long now() { return SystemClock.elapsedRealtime(); }

    @Override public void sleep(long ms) { SystemClock.sleep(ms); }

    @Override public void later(Runnable r, long ms) { new Handler(Looper.getMainLooper()).postDelayed(r, ms); }

    @Override public void thread(Runnable r, String name) { new Thread(r, name).start(); }
}
