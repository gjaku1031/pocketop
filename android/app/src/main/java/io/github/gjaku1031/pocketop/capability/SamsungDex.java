package io.github.gjaku1031.pocketop.capability;

import android.annotation.SuppressLint;
import android.content.Context;
import android.provider.Settings;
import android.util.Log;

import io.github.gjaku1031.pocketop.capability.Readings.Found;

/**
 * 삼성 DeX 가 있는지, 켜져 있는지. 삼성 SDK 를 들이지 않고 이름으로 부른다. 무엇이 무엇을 뜻하는지는 {@link DexSigns}.
 * 옛 DeX 의 길은 developer.samsung.com/samsung-dex/modify-optimizing.html 의 DeX 3.0 방식이다.
 */
final class SamsungDex {
    private SamsungDex() { }

    static boolean present(Context c) { return DexSigns.present(service(c) != null, modes()); }

    /** 옛 서비스가 없는 새 DeX 다 */
    static boolean renewed(Context c) { return service(c) == null && present(c); }

    @SuppressLint("WrongConstant")   // 삼성이 더한 서비스 이름
    private static Object service(Context c) { return c.getApplicationContext().getSystemService("desktopmode"); }

    /** 삼성의 기능 목록에 적힌 DeX 의 종류. 다른 회사 폰이거나 읽지 못하면 null */
    @SuppressLint("PrivateApi")   // 삼성의 API 다. 다른 폰에는 클래스가 없다
    static String modes() {
        try {
            Class<?> k = Class.forName("com.samsung.android.feature.SemFloatingFeature");
            return (String) k.getMethod("getString", String.class).invoke(k.getMethod("getInstance").invoke(null), DexSigns.FEATURE);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    /** 지금 켜져 있는가. 앱이 읽을 수 없으면 모름 */
    static Found on(Context c) {
        Object s = service(c);
        if (s != null) return enabled(s);
        if (!present(c)) return Found.NO;
        try {
            return DexSigns.on(Settings.System.getString(c.getContentResolver(), DexSigns.SETTING));
        } catch (SecurityException e) {
            return Found.UNKNOWN;   // 삼성이 앱에 열지 않은 설정값이다 (@Readable 이 없음)
        }
    }

    private static Found enabled(Object s) {
        try {
            Object state = s.getClass().getDeclaredMethod("getDesktopModeState").invoke(s);
            if (state == null) return Found.UNKNOWN;
            Class<?> k = state.getClass();
            return k.getDeclaredField("ENABLED").getInt(null) == (int) k.getDeclaredMethod("getEnabled").invoke(state) ? Found.YES : Found.NO;
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w(Capabilities.TAG, "DeX 상태를 읽지 못함", e);
            return Found.UNKNOWN;
        }
    }
}
