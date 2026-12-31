package io.github.gjaku1031.pocketop.vm;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;

/**
 * 설정 '화면 꺼져도 세션 유지' 를 가상 머신을 쥔 프로세스에 전한다 ({@link VmAwake}). 그 프로세스가 떠 있을 때만 붙는다: 전하려고 띄우지 않는다.
 * 메인 프로세스의 메인 스레드에서만 부른다.
 */
public final class VmKeepAwake {
    private final Context app;
    private IBinder service;
    /** 전할 것. 아직 모르면 null */
    private Boolean keep;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder b) {
            service = b;
            send();
        }

        @Override public void onServiceDisconnected(ComponentName name) { service = null; }

        /** 서비스가 할 일을 마치고 내려갔다: 다음에 뜰 것에 붙으려면 새로 묶어야 한다 */
        @Override public void onBindingDied(ComponentName name) {
            service = null;
            app.unbindService(this);
            bind();
        }
    };

    /**
     * 가상 머신의 서비스가 뜨면 붙게 해 둔다.
     *
     * @param app 앱
     */
    public VmKeepAwake(Context app) {
        this.app = app;
        bind();
    }

    private void bind() { app.bindService(new Intent(app, VmService.class), connection, 0); }

    /**
     * 설정을 전한다. 서비스가 없으면 뜰 때 전한다.
     *
     * @param on 모니터가 없어도 깨워 둘지
     */
    public void set(boolean on) {
        if (keep != null && keep == on) return;
        keep = on;
        send();
    }

    private void send() {
        if (service == null || keep == null) return;
        Parcel p = Parcel.obtain();
        try {
            p.writeInt(keep ? 1 : 0);
            service.transact(VmWire.AWAKE, p, null, IBinder.FLAG_ONEWAY);
        } catch (RemoteException e) {
            Log.i("PocketopVm", "깨워 둘지 전하는 사이 프로세스가 죽음: 다시 뜨면 전함");
        } finally {
            p.recycle();
        }
    }
}
