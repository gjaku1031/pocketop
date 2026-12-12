package io.github.gjaku1031.pocketop.connectrace;

import android.annotation.SuppressLint;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;

import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 퀄컴 디스플레이 HAL 의 AIDL 서비스 {@value #SERVICE} 를 바인더로 바로 부른다 (#271, 조사 3.5·4.2).
 * <b>셸 uid 에서만 된다</b>: 일반 앱은 이 서비스를 찾지 못한다 (sepolicy). 그래서 이 클래스는 상주 프로세스에서만 쓴다.
 * <p>
 * 메서드 번호는 {@code IDisplayConfig.aidl} 의 순서다. 안정 AIDL 이라 판이 올라도 앞쪽 번호는 그대로다 (v1 과 v11 이 같다).
 * 12-05 폰 실측 (SM-S928N, 안드로이드 17): 셸의 {@code service call} 로 1·4·5·6·7 이 된다.
 * 답은 상태(0 = 정상) 뒤에 값이 온다. AIDL 로 만든 stub 대신 손으로 쓴다: 벤더 AIDL 을 빌드에 들이지 않고 다섯 메서드만 쓴다.
 */
@NotShown("셸 프로세스의 로그와 디버그 인텐트의 답")
final class QtiDisplayConfig implements Hal {
    static final String SERVICE = "vendor.qti.hardware.display.config.IDisplayConfig/default";
    static final String DESCRIPTOR = "vendor.qti.hardware.display.config.IDisplayConfig";
    /** {@code DisplayType.aidl} */
    static final int PRIMARY = 0, EXTERNAL = 2;
    private static final int IS_DISPLAY_CONNECTED = 1, GET_CONFIG_COUNT = 4, GET_ACTIVE_CONFIG = 5, SET_ACTIVE_CONFIG = 6,
            GET_DISPLAY_ATTRIBUTES = 7;

    private final int display;
    private IBinder binder;
    private String lastWarned;

    /** @param display {@link #EXTERNAL} (걸 화면) 또는 {@link #PRIMARY} (읽기만: 예열) */
    QtiDisplayConfig(int display) { this.display = display; }

    /**
     * 서비스 바인더. {@code android.os.ServiceManager} 는 숨은 API 인데, app_process 로 바로 띄운 프로세스에는
     * 숨은 API 제한이 걸리지 않는다 (제한은 zygote 가 앱에 건다).
     */
    @SuppressLint({"PrivateApi", "DiscouragedPrivateApi"})   // 셸 uid 의 app_process 에서만 돈다 (위)
    private IBinder find() throws HalFailure {
        Object b;
        try {
            b = Class.forName("android.os.ServiceManager").getMethod("checkService", String.class).invoke(null, SERVICE);
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw failed("ServiceManager.checkService 를 부르지 못함", e);
        }
        if (!(b instanceof IBinder)) throw new HalFailure("디스플레이 HAL 서비스가 없음 (셸 uid 가 아니거나 이 폰에 없음)");
        return (IBinder) b;
    }

    @Override public boolean connected() throws HalFailure {
        Parcel reply = call(IS_DISPLAY_CONNECTED, display, 0, 1);
        try { return reply.readInt() != 0; } finally { reply.recycle(); }
    }

    @Override public int configCount() throws HalFailure {
        Parcel reply = call(GET_CONFIG_COUNT, display, 0, 1);
        try { return reply.readInt(); } finally { reply.recycle(); }
    }

    @Override public int activeConfig() throws HalFailure {
        Parcel reply = call(GET_ACTIVE_CONFIG, display, 0, 1);
        try { return reply.readInt(); } finally { reply.recycle(); }
    }

    @Override public void setActiveConfig(int index) throws HalFailure {
        if (display != EXTERNAL) throw new HalFailure("외부 화면에만 건다");
        call(SET_ACTIVE_CONFIG, display, index, 2).recycle();
    }

    /**
     * {@code getDisplayAttributes(configIndex, dpy)} → {@code Attributes}: null 아님(1), 크기, vsyncPeriod(ns), xRes, yRes,
     * xDpi, yDpi, panelType, isYuv. 크기·값이 이 모양이 아니면 실패로 본다 (엉뚱한 값을 모드로 믿지 않게).
     */
    @Override public HalMode mode(int index) throws HalFailure {
        Parcel reply = call(GET_DISPLAY_ATTRIBUTES, index, display, 2);
        try {
            if (reply.readInt() == 0) return null;
            int size = reply.readInt();
            if (size < 4 * 8 || reply.dataAvail() < size - 4) throw new HalFailure("getDisplayAttributes 의 답 크기가 다름 (" + size + ")");
            int vsyncNs = reply.readInt(), w = reply.readInt(), h = reply.readInt();
            reply.readFloat();
            reply.readFloat();
            reply.readInt();
            boolean yuv = reply.readInt() != 0;
            // 1Hz~1000Hz, 16384 px 까지: 그 밖이면 답을 잘못 읽은 것이다
            if (w <= 0 || h <= 0 || w > 16384 || h > 16384 || vsyncNs < 1_000_000 || vsyncNs > 1_000_000_000)
                throw new HalFailure("getDisplayAttributes 의 값이 모드가 아님 (" + w + "x" + h + ", " + vsyncNs + "ns)");
            return new HalMode(w, h, vsyncNs, yuv);
        } finally {
            reply.recycle();
        }
    }

    /** 정수 인자 n 개(1·2)로 부르고, 상태를 읽은 답을 돌려준다 (부른 쪽이 recycle) */
    private Parcel call(int code, int a, int b, int n) throws HalFailure {
        if (binder == null) binder = find();
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        boolean ok = false;
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(a);
            if (n > 1) data.writeInt(b);
            if (!binder.transact(code, data, reply, 0)) throw new HalFailure("HAL 이 메서드 " + code + " 를 모름");
            reply.readException();
            ok = true;
            lastWarned = null;
            return reply;
        } catch (RemoteException e) {
            // composer 가 죽었다 (다시 뜨면 새 바인더): 다음 호출에서 다시 찾는다
            binder = null;
            throw failed("HAL 바인더가 끊김 (메서드 " + code + ")", e);
        } catch (RuntimeException e) {
            // readException 이 던진 것: HAL 이 거절 (화면이 없을 때의 읽기 등)
            throw failed("HAL 이 메서드 " + code + " 를 거절", e);
        } finally {
            data.recycle();
            if (!ok) reply.recycle();
        }
    }

    /** 원래 예외는 로그에. 같은 실패가 이어지는 동안은 한 번만 (폴링 고리가 1초에 수백 번 부른다) */
    private HalFailure failed(String why, Exception e) {
        if (!why.equals(lastWarned)) Log.w(ConnectRaceMain.TAG, why, e);
        lastWarned = why;
        return new HalFailure(why);
    }
}
