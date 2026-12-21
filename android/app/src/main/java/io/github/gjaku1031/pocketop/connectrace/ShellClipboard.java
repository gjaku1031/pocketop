package io.github.gjaku1031.pocketop.connectrace;

import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipDescription;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.PersistableBundle;
import android.os.RemoteException;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * 셸 uid 의 상주에서 폰 클립보드에 넣는다 ({@link ClipDoor}). <b>Pocketop 앱 프로세스에서 부르지 않는다</b>.
 * {@code IClipboard.setPrimaryClip} 을 출처 {@code com.android.shell} 로 부르고 {@link #SUPPRESS} 를 붙인다: 삼성 SystemUI
 * ({@code ClipboardListener.shouldSuppressOverlay}, AOSP 와 같다)는 출처가 셸·SystemUI 이고 이 표시가 있을 때만 '복사했어요'
 * 팝업 없이 지나간다. 메서드 모양은 안드로이드 판마다 다르다 (scrcpy {@code wrappers/ClipboardManager} 와 같은 갈래):
 * <ul>
 * <li>(ClipData, String 패키지) — 9 까지</li>
 * <li>(ClipData, String 패키지, int 사용자) — 10·11</li>
 * <li>(ClipData, String 패키지, String attributionTag, int 사용자) — 12·13</li>
 * <li>(ClipData, String 패키지, String attributionTag, int 사용자, int 기기) — 14 부터</li>
 * </ul>
 * 읽기({@code getPrimaryClip}·{@code getPrimaryClipDescription})와 바뀜 듣기({@code add/removePrimaryClipChangedListener})도 패키지 뒤의 모양은 같다.
 * 셸은 {@code READ_CLIPBOARD_IN_BACKGROUND} 를 가져 앞에 있지 않아도 읽는다 (AOSP {@code ClipboardService.clipboardAccessAllowed}, ADR-0079).
 * app_process 로 바로 띄운 프로세스라 숨은 API 제한이 없다 (ADR-0030 결정 3).
 */
@NotShown("셸 프로세스의 로그와 디버그 인텐트의 답")
final class ShellClipboard implements ClipDoor.Setter, ClipWatch.Source {
    static final String PACKAGE = "com.android.shell";
    /** SystemUI 의 ClipboardListener.EXTRA_SUPPRESS_OVERLAY */
    static final String SUPPRESS = "com.android.systemui.SUPPRESS_CLIPBOARD_OVERLAY";
    /** 클립 라벨: 앱이 넣던 것과 같다 */
    static final String LABEL = "pocketop";

    private Object clipboard;
    private Method set;
    /** 듣는 동안 서비스에 넘긴 것 (그치려면 같은 것을 넘겨야 한다). 듣지 않으면 null */
    private Object listener;
    private static final String LISTENER = "android.content.IOnPrimaryClipChangedListener";

    @Override public String set(String text, boolean secret) {
        try {
            if (set == null) find();
            ClipData clip = ClipData.newPlainText(LABEL, text);
            PersistableBundle extras = new PersistableBundle();
            extras.putBoolean(SUPPRESS, true);
            if (secret) extras.putBoolean(ClipDoor.SENSITIVE, true);
            clip.getDescription().setExtras(extras);
            set.invoke(clipboard, args(set, clip));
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

    // ================= 읽기와 듣기 (ClipWatch) =================
    @Override public ClipWatch.Got read() {
        try {
            if (clipboard == null) connect();
            // 설명부터: 비밀로 표시된 글과 글이 아닌 것은 내용을 읽지 않는다 (읽으면 안드로이드가 '붙여넣음' 도 알린다)
            ClipWatch.Kind before = kind((ClipDescription) call("getPrimaryClipDescription", null));
            if (before != ClipWatch.Kind.TEXT) return new ClipWatch.Got(before, null);
            ClipData clip = (ClipData) call("getPrimaryClip", null);
            if (clip == null || clip.getItemCount() == 0) return new ClipWatch.Got(ClipWatch.Kind.OTHER, null);
            ClipWatch.Kind now = kind(clip.getDescription());   // 그사이 다른 것으로 바뀌었을 수 있다
            CharSequence t = clip.getItemAt(0).getText();
            if (now != ClipWatch.Kind.TEXT) return new ClipWatch.Got(now, null);
            return t == null || t.length() == 0 ? new ClipWatch.Got(ClipWatch.Kind.OTHER, null) : new ClipWatch.Got(ClipWatch.Kind.TEXT, t.toString());
        } catch (ReflectiveOperationException | RuntimeException e) {
            return new ClipWatch.Got(ClipWatch.Kind.DENIED, reason("읽기", e));
        }
    }

    private static ClipWatch.Kind kind(ClipDescription d) {
        if (d == null) return ClipWatch.Kind.NONE;
        PersistableBundle extras = d.getExtras();
        if (extras != null && extras.getBoolean(ClipDoor.SENSITIVE)) return ClipWatch.Kind.SECRET;
        return d.hasMimeType("text/*") ? ClipWatch.Kind.TEXT : ClipWatch.Kind.OTHER;
    }

    @SuppressLint("PrivateApi")   // 셸 uid 의 app_process 에서만 돈다 (위)
    @Override public String listen(Runnable changed) {
        try {
            connect();
            // 숨은 AIDL 이라 Stub 을 잇지 못한다: 같은 말(첫 호출 하나, oneway)을 알아듣는 Binder 를 만들어 서비스가 쓰는 꼴로 감싼다
            IBinder ear = new Binder() {
                @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
                    if (code != IBinder.FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags);
                    data.enforceInterface(LISTENER);
                    changed.run();
                    return true;
                }
            };
            Object wrapped = Class.forName(LISTENER + "$Stub").getMethod("asInterface", IBinder.class).invoke(null, ear);
            call("addPrimaryClipChangedListener", wrapped);
            listener = wrapped;
            return null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return reason("듣기", e);
        }
    }

    @Override public void unlisten() {
        if (listener == null) return;
        try { call("removePrimaryClipChangedListener", listener); }
        catch (ReflectiveOperationException | RuntimeException e) { android.util.Log.w(ConnectRaceMain.TAG, reason("듣기 그치기", e)); }
        listener = null;
    }

    private static String reason(@NotShown("로그") String what, Exception e) {
        Throwable c = e instanceof InvocationTargetException && e.getCause() != null ? e.getCause() : e;
        return "클립보드 " + what + "가 안 됨 (" + c.getClass().getSimpleName() + ")";
    }

    /** IClipboard 의 메서드 하나를 셸 이름으로. first 는 패키지 앞에 오는 인자 (없으면 null) */
    @SuppressLint("PrivateApi")   // 셸 uid 의 app_process 에서만 돈다 (위)
    private Object call(String name, Object first) throws ReflectiveOperationException {
        Method m = pick(name, first == null ? null : Class.forName(LISTENER));
        return m.invoke(clipboard, args(m, first));
    }

    /** 모양에 맞춘 인자: [first], 셸 패키지, attributionTag 없음, 사용자, 기본 기기 */
    private static Object[] args(Method m, Object first) {
        java.util.List<Object> a = new java.util.ArrayList<>();
        if (first != null) a.add(first);
        a.add(PACKAGE);
        int left = m.getParameterCount() - a.size();
        if (left >= 2) a.add(null);   // attributionTag
        if (left >= 1) a.add(android.os.Process.myUid() / 100_000);   // 셸은 사용자 0 (UserHandle.getUserId 와 같은 셈)
        if (left >= 3) a.add(0);   // Context.DEVICE_ID_DEFAULT
        return a.toArray();
    }

    @SuppressLint("PrivateApi")   // 셸 uid 의 app_process 에서만 돈다 (위)
    private static Method pick(String name, Class<?> first) throws ReflectiveOperationException {
        Method best = null;
        for (Method m : Class.forName("android.content.IClipboard").getMethods()) {
            if (!m.getName().equals(name) || !shapeOk(first, m.getParameterTypes())) continue;
            if (best == null || m.getParameterCount() > best.getParameterCount()) best = m;
        }
        if (best == null) throw new NoSuchMethodException(name + " 의 아는 모양이 없음");
        return best;
    }

    private void find() throws ReflectiveOperationException {
        connect();
        set = pick("setPrimaryClip", ClipData.class);
    }

    @SuppressLint({"PrivateApi", "DiscouragedPrivateApi"})   // 셸 uid 의 app_process 에서만 돈다 (위)
    private void connect() throws ReflectiveOperationException {
        Class<?> sm = Class.forName("android.os.ServiceManager");
        IBinder b = (IBinder) sm.getMethod("getService", String.class).invoke(null, "clipboard");
        if (b == null) throw new ClassNotFoundException("clipboard 서비스 없음");
        clipboard = Class.forName("android.content.IClipboard$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
    }

    /** 위 네 모양 중 하나인가: 패키지 앞에 first 가 있고(없으면 null), 뒤는 [attributionTag,] 사용자 [, 기기] */
    static boolean shapeOk(Class<?> first, Class<?>[] p) {
        int at = first == null ? 0 : 1, n = p.length - at;
        if (n < 1 || n > 4 || at == 1 && p[0] != first || p[at] != String.class) return false;
        switch (n) {
            case 1: return true;
            case 2: return p[at + 1] == int.class;
            case 3: return p[at + 1] == String.class && p[at + 2] == int.class;
            default: return p[at + 1] == String.class && p[at + 2] == int.class && p[at + 3] == int.class;
        }
    }
}
