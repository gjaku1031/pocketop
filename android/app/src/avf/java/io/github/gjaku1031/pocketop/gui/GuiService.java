package io.github.gjaku1031.pocketop.gui;

import static io.github.gjaku1031.pocketop.gui.DesktopCodes.*;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;

/**
 * avf 판의 데스크탑 서비스: 가상 머신이 그린 화면을 모니터에 내고 입력과 소리를 넘긴다. 아직 없음: 메인이 보내는 것({@link DesktopCodes})을 받기만 하고,
 * 붙은 메인에는 데스크탑을 띄우지 못했다고 알린다
 */
public class GuiService extends Service {
    private final Binder binder = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code < FIRST_CALL_TRANSACTION || code > LAST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags);
            if (code == T_CURSOR_WATCH) tellGaveUp(data.readStrongBinder());
            return true;
        }
    };

    @Override public IBinder onBind(Intent intent) { return binder; }

    private static void tellGaveUp(IBinder main) {
        if (main == null) return;
        Parcel d = Parcel.obtain();
        try {
            d.writeInt(DESKTOP_GAVE_UP);
            main.transact(T_DESKTOP_STATE, d, null, IBinder.FLAG_ONEWAY);
        } catch (RemoteException e) {
            Log.w(TAG, "데스크탑 상태를 알리지 못함", e);
        } finally {
            d.recycle();
        }
    }
}
