package io.github.gjaku1031.pocketop.guest;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.system.ErrnoException;
import android.system.Os;

import io.github.gjaku1031.pocketop.vm.VmFacts;

import java.io.File;

/** {@link AvfSetup.Phone} 을 이 폰에서 한다 */
final class AndroidSetupPhone implements AvfSetup.Phone {
    private final Context app;
    private VmFacts.Size size;

    AndroidSetupPhone(Context app) { this.app = app; }

    @Override public void keepAlive() { ((UbuntuSetup.Host) app.getApplicationContext()).keepAlive(); }

    @Override public void main(Runnable r) { new Handler(Looper.getMainLooper()).post(r); }

    /** {@code isActiveNetworkMetered} 를 쓰지 않는다: 네트워크가 아예 없을 때도 true 라 끊긴 것을 모바일 데이터로 안다 */
    @Override public AvfSetup.Net net() {
        ConnectivityManager m = app.getSystemService(ConnectivityManager.class);
        NetworkCapabilities c = m.getNetworkCapabilities(m.getActiveNetwork());
        return c == null ? AvfSetup.Net.NONE : c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ? AvfSetup.Net.FREE : AvfSetup.Net.METERED;
    }

    /** 디스크를 늘려 쓰는 것은 앱이 아니라 가상 머신이라, 다른 앱의 캐시를 비워 주는 {@code allocateBytes} 를 거치지 않는다 */
    @SuppressLint("UsableSpace")
    @Override public long free() { return app.getFilesDir().getUsableSpace(); }

    @Override public long used(File f) {
        try {
            return Os.stat(f.getPath()).st_blocks * 512;
        } catch (ErrnoException e) {
            return 0;
        }
    }

    @Override public synchronized VmFacts.Size size() {
        if (size == null) size = VmFacts.size(app);
        return size;
    }

    @Override public String unable() { return VmFacts.unable(app); }

    @Override public boolean alone() { return VmFacts.alone(); }
}
