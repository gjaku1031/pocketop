package io.github.gjaku1031.pocketop.guest;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.system.ErrnoException;
import android.system.Os;

import io.github.gjaku1031.pocketop.capability.Capabilities;
import io.github.gjaku1031.pocketop.capability.Capability;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.vm.Net;
import io.github.gjaku1031.pocketop.vm.VmFacts;

import java.io.File;
import java.util.function.Supplier;

/** {@link AvfSetup.Phone} 을 이 폰에서 한다 */
final class AndroidSetupPhone implements AvfSetup.Phone {
    private final Context app;
    private final Supplier<String> video;
    private VmFacts.Size size;

    AndroidSetupPhone(Context app, Supplier<String> video) {
        this.app = app;
        this.video = video;
    }

    @Override public void keepAlive() { ((UbuntuSetup.Host) app.getApplicationContext()).keepAlive(); }

    @Override public void main(Runnable r) { new Handler(Looper.getMainLooper()).post(r); }

    @Override public Net net() { return Net.now(app); }

    @Override public void clearNotice() { VmFacts.clearNotice(app); }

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

    @Override public String videoUnable() { return Capabilities.of(app).unsupported(Capability.VIDEO_DECODE); }

    @Override public boolean videoWanted() {
        return "on".equals(app.getSharedPreferences("pocketop", Context.MODE_PRIVATE).getString(PocketopSettings.VIDEO_DECODE, "off"));
    }

    @Override public String video() { return video.get(); }
}
