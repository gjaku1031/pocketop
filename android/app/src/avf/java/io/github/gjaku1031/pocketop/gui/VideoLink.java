package io.github.gjaku1031.pocketop.gui;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.util.Log;

import java.io.IOException;

/** 데스크탑이 영상 해독을 쓰고 렌더러가 도는 동안 그 프로세스({@link VideoService})를 묶어 두고 자원을 빌려준다. 그 프로세스가 죽으면 안드로이드가 다시 띄우고 다시 잇는다 */
final class VideoLink implements ServiceConnection, VideoUse.Held {
    private final Context app;
    private final RendererLink renderer;
    private final String codecs;

    /**
     * 묶는다.
     *
     * @param c        아무 Context
     * @param renderer 돌고 있는 렌더러
     * @param codecs   이 데스크탑이 쓰는 코덱 ({@link GuestVideo#settle})
     */
    VideoLink(Context c, RendererLink renderer, String codecs) {
        app = c.getApplicationContext();
        this.renderer = renderer;
        this.codecs = codecs;
        app.bindService(new Intent(app, VideoService.class), Context.BIND_AUTO_CREATE, Runnable::run, this);
    }

    @Override public void onServiceConnected(ComponentName name, IBinder video) {
        Parcel data = Parcel.obtain();
        ParcelFileDescriptor ours = null;
        try {
            ParcelFileDescriptor[] pair = ParcelFileDescriptor.createSocketPair();
            ours = pair[0];
            try (ParcelFileDescriptor theirs = pair[1]) {
                data.writeTypedObject(theirs, 0);
                data.writeString(codecs);
                video.transact(VideoService.SHARE, data, null, IBinder.FLAG_ONEWAY);
            }
        } catch (IOException | RemoteException e) {
            Log.w(DesktopCodes.TAG, "영상 해독과 잇지 못함", e);
            close(ours);
            return;
        } finally {
            data.recycle();
        }
        ParcelFileDescriptor socket = ours;
        new Thread(() -> {
            renderer.lend(socket);
            close(socket);
        }, "pocketop-lend").start();
    }

    @Override public void onServiceDisconnected(ComponentName name) { Log.w(DesktopCodes.TAG, "영상 해독 프로세스가 죽음"); }

    @Override public void close() { app.unbindService(this); }

    private static void close(ParcelFileDescriptor fd) {
        try {
            if (fd != null) fd.close();
        } catch (IOException ignored) {
            // 닫기 실패로 바뀌는 것이 없다
        }
    }
}
