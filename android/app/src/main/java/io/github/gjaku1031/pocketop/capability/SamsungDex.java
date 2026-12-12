package io.github.gjaku1031.pocketop.capability;

import android.annotation.SuppressLint;
import android.content.Context;
import android.util.Log;

/**
 * 삼성 DeX 가 켜져 있는지 (developer.samsung.com/samsung-dex/modify-optimizing.html 의 DeX 3.0 방식).
 * 삼성 SDK 를 들이지 않고 이름으로 부른다. 다른 회사 폰에는 서비스가 없다.
 */
final class SamsungDex {
    private SamsungDex() { }

    static boolean present(Context c) { return service(c) != null; }

    @SuppressLint("WrongConstant")   // 삼성이 더한 서비스 이름
    private static Object service(Context c) { return c.getApplicationContext().getSystemService("desktopmode"); }

    /** 읽지 못하면 꺼진 것으로 본다: 알림은 확실할 때만 */
    static boolean on(Context c) {
        Object s = service(c);
        if (s == null) return false;
        try {
            Object state = s.getClass().getDeclaredMethod("getDesktopModeState").invoke(s);
            if (state == null) return false;
            Class<?> k = state.getClass();
            return k.getDeclaredField("ENABLED").getInt(null) == (int) k.getDeclaredMethod("getEnabled").invoke(state);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w(Capabilities.TAG, "DeX 상태를 읽지 못함", e);
            return false;
        }
    }
}
