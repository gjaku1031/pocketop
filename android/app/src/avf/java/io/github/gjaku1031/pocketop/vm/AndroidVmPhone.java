package io.github.gjaku1031.pocketop.vm;

import android.annotation.SuppressLint;
import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import io.github.gjaku1031.pocketop.capability.Api;

import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;

/** {@link VmPhone} 을 이 폰에서 읽는다 */
final class AndroidVmPhone implements VmPhone {
    private static final String TAG = "PocketopVm";
    static final String FEATURE = "android.software.virtualization_framework";
    /** 리눅스의 {@code F_SETLEASE}. {@link OsConstants} 에 없다 */
    private static final int F_SETLEASE = 1024;

    private final Context app;
    private final AvfHypervisor avf;
    private final int limitMb;

    /** @return 칩 이름. 안드로이드 11 이면 null */
    static String soc() { return Api.android12() ? Build.SOC_MODEL : null; }

    AndroidVmPhone(Context app, AvfHypervisor avf) {
        this.app = app;
        this.avf = avf;
        String soc = soc(), hypervisor = property("ro.boot.hypervisor.version");
        limitMb = Chip.limitMb(soc, hypervisor);
        Log.i(TAG, "칩 " + soc + ", 하이퍼바이저 " + hypervisor + ": 한도 " + limitMb + "MB");
    }

    @SuppressLint("PrivateApi")   // 속성을 읽는 공개 API 가 없다
    static String property(String name) {
        try {
            return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, name);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w(TAG, "속성을 읽지 못함: " + name, e);
            return null;
        }
    }

    @Override public VmWhy refusal() {
        if (!app.getPackageManager().hasSystemFeature(FEATURE)) return VmWhy.of(VmWhy.Kind.UNSUPPORTED);
        for (String p : VmFacts.PERMISSIONS)
            if (app.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return VmWhy.of(VmWhy.Kind.PERMISSION);
        if (OtherPocketop.on()) return VmWhy.of(VmWhy.Kind.OTHER_APP);
        try {
            return avf.supported() ? null : VmWhy.of(VmWhy.Kind.UNSUPPORTED);
        } catch (IOException e) {
            Log.w(TAG, "AVF 에 묻지 못함", e);
            return VmWhy.of(VmWhy.Kind.NO_API, e instanceof AvfHypervisor.Absent a ? a.name : "VirtualMachineManager");
        }
    }

    @Override public Net net() { return Net.now(app); }

    @Override public int limitMb() { return limitMb; }

    @Override public int boots() { return Settings.Global.getInt(app.getContentResolver(), Settings.Global.BOOT_COUNT, -1); }

    @Override public long upMs() { return SystemClock.elapsedRealtime(); }

    @Override public int cores() { return Runtime.getRuntime().availableProcessors(); }

    @Override public long availableMb() {
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        app.getSystemService(ActivityManager.class).getMemoryInfo(m);
        return m.availMem >> 20;
    }

    @Override public boolean cleared() { return VmFacts.clearedMark(app).exists(); }

    /** 디스크를 늘려 쓰는 것은 앱이 아니라 가상 머신이라, 다른 앱의 캐시를 비워 주는 {@code allocateBytes} 를 거치지 않는다: 지금 빈 것만 센다 */
    @SuppressLint("UsableSpace")
    @Override public long freeMb(File dir) { return dir.getUsableSpace() >> 20; }

    /** 읽기 리스는 쓰려고 연 곳이 있으면 EAGAIN 으로 거절된다. 걸리면 바로 푼다 */
    @Override public Held held(File disk) {
        FileDescriptor fd = null;
        try {
            fd = Os.open(disk.getPath(), OsConstants.O_RDONLY | OsConstants.O_CLOEXEC, 0);
            Os.fcntlInt(fd, F_SETLEASE, OsConstants.F_RDLCK);
            Os.fcntlInt(fd, F_SETLEASE, OsConstants.F_UNLCK);
            return Held.NO;
        } catch (ErrnoException e) {
            if (e.errno == OsConstants.EAGAIN) return Held.YES;
            Log.w(TAG, "디스크를 누가 쥐었는지 알 수 없음: " + disk.getName(), e);
            return Held.UNKNOWN;
        } finally {
            try {
                if (fd != null) Os.close(fd);
            } catch (ErrnoException e) {
                Log.w(TAG, "디스크를 닫지 못함", e);
            }
        }
    }
}
