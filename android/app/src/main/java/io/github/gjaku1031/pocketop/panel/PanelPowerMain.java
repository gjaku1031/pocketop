package io.github.gjaku1031.pocketop.panel;

import android.annotation.SuppressLint;
import android.os.IBinder;
import android.system.Os;

import io.github.gjaku1031.pocketop.capability.Api;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * 폰 패널의 전원을 한 번 바꾸고 끝나는 짧은 프로세스 (셸 uid, {@code app_process … PanelPowerMain on|off}).
 * 안드로이드의 전원 상태는 그대로다: SurfaceFlinger 의 패널 전원만 바꾼다.
 * <p>
 * <b>상주나 지킴이에서 {@link #set} 을 부르지 않는다.</b> 안드로이드 14 부터 화면 토큰을 얻는 코드가 시스템 서버의 것({@code services.jar} 와
 * {@code libandroid_servers})이라, 폰에 따라 라이브러리를 불러오다 프로세스가 통째로 죽는다. 자바의 예외로 잡히지 않는다.
 * <p>
 * 화면은 안드로이드의 0번 화면이고 내장(INTERNAL)일 때만 바꾼다. 모르면 하지 않는다: 모니터를 끄지 않게.
 * 토큰을 얻는 길은 scrcpy 의 {@code DisplayControl}·{@code SurfaceControl}(Apache-2.0)에서, 따로 띄우는 꼴과 "모르면 하지 않는다" 는 OpalDesk 의
 * {@code IsolatedDisplayControl}(MIT)에서 옮겼다 ({@code docs/third-party.md}).
 */
@NotShown("셸 프로세스의 표준 출력")
public final class PanelPowerMain {
    static final String ON = "on", OFF = "off";
    /** 해냈다는 줄. 종료 값만으로는 띄우다 실패한 것과 가르지 못한다 */
    static final String DONE = "POCKETOP_PANEL_DONE";
    /** {@code SurfaceControl.POWER_MODE_OFF}·{@code POWER_MODE_NORMAL} */
    private static final int MODE_OFF = 0, MODE_NORMAL = 2;
    /** {@code Display.TYPE_INTERNAL} */
    static final int TYPE_INTERNAL = 1;

    private PanelPowerMain() { }

    /**
     * {@code app_process} 가 부르는 진입점.
     *
     * @param args {@code on} 이나 {@code off} 하나
     */
    public static void main(String[] args) {
        if (args.length != 1 || !(args[0].equals(ON) || args[0].equals(OFF))) System.exit(2);
        try {
            set(args[0].equals(ON));
            System.out.println(DONE);
            System.exit(0);
        } catch (Throwable t) {
            Throwable c = t instanceof InvocationTargetException && t.getCause() != null ? t.getCause() : t;
            System.out.println("실패: " + c.getClass().getSimpleName() + " " + c.getMessage());
            System.exit(1);
        }
    }

    // 숨은 API 다: 셸 uid 의 app_process 에는 숨은 API 제한이 없다
    @SuppressLint({"PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi"})
    private static void set(boolean on) throws ReflectiveOperationException {
        Class<?> sc = Class.forName("android.view.SurfaceControl");
        IBinder token = (IBinder) tokens(sc).invoke(null, physicalId());
        if (token == null) throw new IllegalStateException("no display token");
        sc.getMethod("setDisplayPowerMode", IBinder.class, int.class).invoke(null, token, on ? MODE_NORMAL : MODE_OFF);
    }

    /** {@code getPhysicalDisplayToken(long)}. 안드로이드 13 까지는 SurfaceControl 에, 14 부터는 시스템 서버에 있다 */
    @SuppressLint({"PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi"})
    private static Method tokens(Class<?> surfaceControl) throws ReflectiveOperationException {
        if (!Api.android14()) return surfaceControl.getMethod("getPhysicalDisplayToken", long.class);
        String jars = Os.getenv("SYSTEMSERVERCLASSPATH");
        if (jars == null || jars.isEmpty()) jars = "/system/framework/services.jar";
        ClassLoader server = (ClassLoader) Class.forName("com.android.internal.os.ClassLoaderFactory")
                .getDeclaredMethod("createClassLoader", String.class, String.class, String.class, ClassLoader.class, int.class, boolean.class, String.class)
                .invoke(null, jars, null, null, ClassLoader.getSystemClassLoader(), 0, true, null);
        if (server == null) throw new IllegalStateException("no server class loader");
        Class<?> control = server.loadClass("com.android.server.display.DisplayControl");
        Method load = Runtime.class.getDeclaredMethod("loadLibrary0", Class.class, String.class);
        load.setAccessible(true);
        load.invoke(Runtime.getRuntime(), control, "android_servers");
        return control.getMethod("getPhysicalDisplayToken", long.class);
    }

    /** 0번 화면의 물리 id. 내장 패널이 아니면 던진다 */
    private static long physicalId() throws ReflectiveOperationException {
        Object info = PanelHands.displayInfo(0);
        if (info == null || PanelHands.type(info) != TYPE_INTERNAL) throw new IllegalStateException("display 0 is not the built-in panel");
        Object address = info.getClass().getField("address").get(info);
        if (address == null) throw new IllegalStateException("no display address");
        Method id = address.getClass().getMethod("getPhysicalDisplayId");
        id.setAccessible(true);
        Object v = id.invoke(address);
        if (!(v instanceof Long)) throw new IllegalStateException("no physical display id");
        return (Long) v;
    }
}
