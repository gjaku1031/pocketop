package io.github.gjaku1031.pocketop.connectrace;

import android.annotation.SuppressLint;
import android.content.ClipData;
import android.os.IBinder;
import android.os.PersistableBundle;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * 셸 uid 의 상주에서 폰 클립보드에 넣는다 (#407, {@link ClipDoor}). <b>Pocketop 앱 프로세스에서 부르지 않는다</b>.
 * {@code IClipboard.setPrimaryClip} 을 출처 {@code com.android.shell} 로 부르고 {@link #SUPPRESS} 를 붙인다: 삼성 SystemUI
 * ({@code ClipboardListener.shouldSuppressOverlay}, AOSP 와 같다)는 출처가 셸·SystemUI 이고 이 표시가 있을 때만 '복사했어요'
 * 팝업 없이 지나간다. 메서드 모양은 안드로이드 판마다 다르다 (scrcpy {@code wrappers/ClipboardManager} 와 같은 갈래):
 * <ul>
 * <li>(ClipData, String 패키지) — 9 까지</li>
 * <li>(ClipData, String 패키지, int 사용자) — 10·11</li>
 * <li>(ClipData, String 패키지, String attributionTag, int 사용자) — 12·13</li>
 * <li>(ClipData, String 패키지, String attributionTag, int 사용자, int 기기) — 14 부터</li>
 * </ul>
 * app_process 로 바로 띄운 프로세스라 숨은 API 제한이 없다 (ADR-0030 결정 3).
 */
@NotShown("셸 프로세스의 로그와 디버그 인텐트의 답")
final class ShellClipboard implements ClipDoor.Setter {
    static final String PACKAGE = "com.android.shell";
    /** SystemUI 의 ClipboardListener.EXTRA_SUPPRESS_OVERLAY */
    static final String SUPPRESS = "com.android.systemui.SUPPRESS_CLIPBOARD_OVERLAY";
    /** 클립 라벨: 앱이 넣던 것과 같다 (#87) */
    static final String LABEL = "pocketop";

    private Object clipboard;
    private Method set;

    @Override public String set(String text, boolean secret) {
        try {
            if (set == null) find();
            ClipData clip = ClipData.newPlainText(LABEL, text);
            PersistableBundle extras = new PersistableBundle();
            extras.putBoolean(SUPPRESS, true);
            if (secret) extras.putBoolean(ClipDoor.SENSITIVE, true);
            clip.getDescription().setExtras(extras);
            int user = android.os.Process.myUid() / 100_000;   // 셸은 사용자 0 (UserHandle.getUserId 와 같은 셈)
            switch (set.getParameterCount()) {
                case 2: set.invoke(clipboard, clip, PACKAGE); break;
                case 3: set.invoke(clipboard, clip, PACKAGE, user); break;
                case 4: set.invoke(clipboard, clip, PACKAGE, null, user); break;
                default: set.invoke(clipboard, clip, PACKAGE, null, user, 0); break;   // 0 = Context.DEVICE_ID_DEFAULT
            }
            return null;
        } catch (InvocationTargetException e) {
            set = null;   // 클립보드 서비스가 다시 떴을 수 있다: 다음엔 새로 찾는다
            Throwable c = e.getCause() == null ? e : e.getCause();
            return "setPrimaryClip 이 " + c.getClass().getSimpleName() + " 를 던짐";
        } catch (ReflectiveOperationException | RuntimeException e) {
            set = null;
            return "IClipboard 를 찾지 못함 (" + e.getClass().getSimpleName() + ")";
        }
    }

    @SuppressLint({"PrivateApi", "DiscouragedPrivateApi"})   // 셸 uid 의 app_process 에서만 돈다 (위)
    private void find() throws ReflectiveOperationException {
        Class<?> sm = Class.forName("android.os.ServiceManager");
        IBinder b = (IBinder) sm.getMethod("getService", String.class).invoke(null, "clipboard");
        if (b == null) throw new ClassNotFoundException("clipboard 서비스 없음");
        clipboard = Class.forName("android.content.IClipboard$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
        Method best = null;
        for (Method m : Class.forName("android.content.IClipboard").getMethods()) {
            if (!m.getName().equals("setPrimaryClip") || !shapeOk(m.getParameterTypes())) continue;
            if (best == null || m.getParameterCount() > best.getParameterCount()) best = m;
        }
        if (best == null) throw new NoSuchMethodException("setPrimaryClip 의 아는 모양이 없음");
        set = best;
    }

    /** 위 네 모양 중 하나인가 */
    static boolean shapeOk(Class<?>[] p) {
        if (p.length < 2 || p.length > 5 || p[0] != ClipData.class || p[1] != String.class) return false;
        switch (p.length) {
            case 2: return true;
            case 3: return p[2] == int.class;
            case 4: return p[2] == String.class && p[3] == int.class;
            default: return p[2] == String.class && p[3] == int.class && p[4] == int.class;
        }
    }
}
