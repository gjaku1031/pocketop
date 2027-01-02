package io.github.gjaku1031.pocketop.capability;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import io.github.gjaku1031.pocketop.capability.Readings.Found;

/** 앱 권한으로 바로 읽는 것들. 몇 ms 안에 끝난다 */
final class AndroidReadings {
    private AndroidReadings() { }

    static Readings read(Context c) {
        return new Readings(file("/system/bin/sfdo"), Found.UNKNOWN, kgsl(), metaKey(), SamsungDex.present(c),
                c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_WIFI), Api.android13(), !VideoChip.codecs().isEmpty(), LocalNetwork.allowed(c));
    }

    static Found kgsl() { return file("/dev/kgsl-3d0"); }

    /** 없는 것(ENOENT)과 앱이 볼 수 없는 것(EACCES)을 가른다: {@code File.exists} 는 둘 다 false 다 */
    private static Found file(String path) {
        try {
            Os.stat(path);
            return Found.YES;
        } catch (ErrnoException e) {
            return e.errno == OsConstants.ENOENT ? Found.NO : Found.UNKNOWN;
        }
    }

    /** {@code AndroidKeyGrab.Samsung} 이 부르는 메서드 */
    @SuppressLint("PrivateApi")   // 삼성의 API 다. 다른 폰에는 클래스가 없다
    private static boolean metaKey() {
        try {
            Class.forName("com.samsung.android.view.SemWindowManager").getDeclaredMethod("requestMetaKeyEvent", android.content.ComponentName.class, boolean.class);
            return true;
        } catch (ReflectiveOperationException | LinkageError e) {
            return false;
        }
    }
}
