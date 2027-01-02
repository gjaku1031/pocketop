package io.github.gjaku1031.pocketop.vm;

import android.annotation.SuppressLint;
import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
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
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.GuestLanguage;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileReader;
import java.io.IOException;
import java.util.function.BooleanSupplier;

/** {@link VmPhone} 을 이 폰에서 읽는다 */
final class AndroidVmPhone implements VmPhone {
    private static final String TAG = "PocketopVm";
    static final String FEATURE = "android.software.virtualization_framework";
    /** 리눅스의 {@code F_SETLEASE}. {@link OsConstants} 에 없다 */
    private static final int F_SETLEASE = 1024;

    private final Context app;
    private final AvfHypervisor avf;
    private final int limitMb;
    private final boolean halla;
    /** {@code ApplicationExitInfo.REASON_MEMORY_LIMITER}. 안드로이드 17 의 처음 두 판은 까닭 대신 설명 글에 적는다 */
    private static final int MEMORY_LIMITER = 17;
    /** 안드로이드가 앱의 메모리에 한도를 건다 */
    private volatile boolean limited;
    private volatile BooleanSupplier roomMaker;

    /** @return 이 폰의 가상 머신의 한도 (MB) */
    static int limit() { return Chip.limitMb(soc(), property("ro.boot.hypervisor.version")); }

    /** @return 칩 이름. 안드로이드 11 이면 null */
    static String soc() { return Api.android12() ? Build.SOC_MODEL : null; }

    AndroidVmPhone(Context app, AvfHypervisor avf) {
        this.app = app;
        this.avf = avf;
        String soc = soc(), hypervisor = property("ro.boot.hypervisor.version");
        limitMb = Chip.limitMb(soc, hypervisor);
        halla = Chip.halla(soc, hypervisor);
        limited = wasLimited(app);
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

    /**
     * 메인 프로세스가 셸로 읽어, 안드로이드가 앱의 메모리에 한도를 거는지 알려 왔다.
     *
     * @param on 거는지
     */
    void limited(boolean on) { limited = on; }

    /**
     * 셸이 말하지 않았으면, 이 앱이 그 한도 때문에 끝난 적이 있을 때만 있다고 본다. 한도를 켜고 파는 폰을 아직 보지 못했고(플립7, S26 모두 꺼짐), 있다고 보면
     * 스왑이 1GB 남짓으로 준다.
     */
    @Override public int appLimitMb() { return Api.android17() && limited ? SwapPlan.APP_MB : Integer.MAX_VALUE; }

    @SuppressLint("WrongConstant")   // MEMORY_LIMITER 는 짓는 SDK 에 아직 없는 값이다
    private static boolean wasLimited(Context app) {
        if (!Api.android17()) return false;
        try {
            for (ApplicationExitInfo i : app.getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(null, 0, 0)) {
                String said = i.getDescription();
                if (i.getReason() != MEMORY_LIMITER && (said == null || !said.contains("MemoryLimiter"))) continue;
                Log.w(TAG, "앱이 메모리 한도 때문에 끝난 적이 있음: 스왑을 적게 담음");
                return true;
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "앱이 끝난 까닭들을 읽지 못함", e);
        }
        return false;
    }

    /** 언어는 메인 프로세스가 바꾸고 이 프로세스는 그 전부터 떠 있다: 글의 언어부터 다시 맞춘다 */
    @Override public String lang() {
        Texts.init(app, PocketopSettings.languageNow(app));
        return GuestLanguage.lang();
    }

    @Override public int pageBytes() { return (int) Os.sysconf(OsConstants._SC_PAGESIZE); }

    /** Halla 의 것만 본다: 하이퍼바이저의 자리가 넘쳐 폰이 멎는 칩이다. 안드로이드가 앱에게 이 파일을 가려 두었으면 -1 */
    @Override public long pinnedMb() {
        if (!halla) return -1;
        long pages = 0;
        int found = 0;
        try (BufferedReader in = new BufferedReader(new FileReader("/proc/vmstat"))) {
            for (String l; (l = in.readLine()) != null; ) {
                int sign = l.startsWith("nr_foll_pin_acquired ") ? 1 : l.startsWith("nr_foll_pin_released ") ? -1 : 0;
                if (sign == 0) continue;
                pages += sign * Long.parseLong(l.substring(l.indexOf(' ') + 1).trim());
                found++;
            }
        } catch (IOException | NumberFormatException e) {
            return -1;
        }
        return found == 2 ? pages * Os.sysconf(OsConstants._SC_PAGESIZE) >> 20 : -1;
    }

    @Override public void caught(Throwable e) { VmService.caught(e); }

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

    @Override public long zramFreeMb() { return memory().swapFreeMb(); }

    @Override public PhoneMemory memory() { return PhoneMemory.read(); }

    @Override public boolean makeRoom() {
        BooleanSupplier r = roomMaker;
        return r != null && r.getAsBoolean();
    }

    /** @param r 쉬는 앱을 정리할 쪽(메인 프로세스)에 말하는 길. 말했으면 참 */
    void roomMaker(BooleanSupplier r) { roomMaker = r; }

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
