package io.github.gjaku1031.pocketop.gui;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.util.Log;

import io.github.gjaku1031.pocketop.relay.FdLink;
import io.github.gjaku1031.pocketop.relay.RelayCalls;
import io.github.gjaku1031.pocketop.vm.VmClient;

import java.util.Map;

/**
 * 우분투의 영상을 폰의 영상 칩으로 푸는 프로세스({@code :video}). 게스트의 VA 드라이버가 {@code /run/pocketop/video.sock} 에 붙으면 그 연결을
 * 네이티브의 데몬에 넘기고, 데몬은 푼 그림을 렌더러({@code :gpu})가 빌려준 메모리에 바로 쓴다.
 * <p>
 * 웹의 영상은 믿을 수 없는 입력이라 화면과 가상 머신에서 가른다: 이 프로세스가 죽으면 우분투의 드라이버가 CPU 로 잇는다.
 * 설정이 꺼져 있으면 뜨지 않는다 ({@link GuestVideo}). 데몬은 vm/video 가 짓는다.
 */
public final class VideoService extends Service {
    private static final String TAG = "PocketopVideo";
    /** 렌더러에게 자원을 빌리는 소켓과 이 데스크탑이 쓰는 코덱을 받는다: fd, 글. 답은 없다 */
    static final int SHARE = IBinder.FIRST_CALL_TRANSACTION;
    /** 지금을 답한다: 코덱(아직 받지 못했으면 빈 글), 요즘의 해독기 ({@link VideoNow}) */
    static final int STATUS = SHARE + 1;
    /** 걸어 둘 빈 연결과, 한꺼번에 맡을 연결 */
    private static final int SPARE = 4, MOST = 24;

    private VmClient machine;
    private RelayCalls calls;
    private volatile String codecs = "";

    private final Binder binder = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == STATUS && reply != null) {
                reply.writeString(codecs);
                reply.writeString(codecs.isEmpty() ? "" : nativeStatus());
                return true;
            }
            if (code != SHARE) return super.onTransact(code, data, reply, flags);
            ParcelFileDescriptor renderer = data.readTypedObject(ParcelFileDescriptor.CREATOR);
            String use = data.readString();
            if (renderer != null && calls != null) {
                nativeShare(renderer.detachFd());
                codecs = use == null ? "" : use;
                calls.start();
            }
            return true;
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        try {
            System.loadLibrary("pocketopvideo");
        } catch (UnsatisfiedLinkError e) {
            Log.i(TAG, "이 APK 에는 영상 해독이 없음");
            return;
        }
        machine = new VmClient(this);
        calls = new RelayCalls(machine, Map.of("video", (link, uid) -> nativeServe(((FdLink) link).socket().getFd())), SPARE, MOST, false);
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    @Override public void onDestroy() {
        if (calls != null) calls.stop();
        if (machine != null) machine.close();
        super.onDestroy();
    }

    /** 앞의 것은 닫는다. fd 는 네이티브의 것이 된다 */
    private static native void nativeShare(int socket);
    /** 해독 하나를 맡아 끝날 때까지 돌아오지 않는다. fd 는 그대로 부른 쪽의 것이다 */
    private static native void nativeServe(int socket);
    /** @return 요즘의 해독기 ({@link VideoNow#recent}) */
    private static native String nativeStatus();
}
