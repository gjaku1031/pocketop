package io.github.gjaku1031.pocketop.gui;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;

import io.github.gjaku1031.pocketop.relay.FdLink;
import io.github.gjaku1031.pocketop.relay.RelayCalls;
import io.github.gjaku1031.pocketop.vm.VmClient;

import java.util.List;
import java.util.Map;

/**
 * 우분투의 영상을 폰의 영상 칩으로 풀고, 고른 사람에게는 만들기도 하는 프로세스({@code :video}). 게스트의 VA 드라이버가 {@code /run/pocketop/video.sock} 에 붙으면 그 연결을
 * 네이티브의 데몬에 넘기고, 데몬은 푼 그림을 렌더러({@code :gpu})가 빌려준 메모리에 바로 쓴다.
 * <p>
 * 웹의 영상은 믿을 수 없는 입력이라 화면과 가상 머신에서 가른다: 이 프로세스가 죽으면 우분투의 드라이버가 CPU 로 잇는다.
 * 설정이 꺼져 있으면 뜨지 않고 ({@link GuestVideo}), 데스크탑을 닫으면 곧 스스로 끝난다 ({@link #LEAVE_MS}). 데몬은 vm/video 가 짓는다.
 */
public final class VideoService extends Service {
    private static final String TAG = "PocketopVideo";
    /** 렌더러에게 자원을 빌리는 소켓과 이 데스크탑이 쓰는 코덱을 받는다: fd, 글. 답은 없다 */
    static final int SHARE = IBinder.FIRST_CALL_TRANSACTION;
    /** 지금을 답한다: 코덱(아직 받지 못했으면 빈 글), 요즘의 해독기 ({@link VideoNow}) */
    static final int STATUS = SHARE + 1;
    /** 걸어 둘 빈 연결과, 한꺼번에 맡을 연결 */
    private static final int SPARE = 4, MOST = 24;
    /**
     * 쓰는 데스크탑이 없어진 뒤 이 프로세스를 끝내기까지 (ms). 안드로이드는 서비스만 없애고 프로세스는 남겨 두며, 그동안 다시 묶으면 여기에 새
     * 인스턴스를 만든다 (F-62). 바로 끝내면 그 새것이 함께 죽는다: 데스크탑을 곧바로 다시 열거나 렌더러만 다시 이을 때
     * ({@link ScreenOwner#AGAIN_MS}) 보던 영상까지 끊기지 않게 잠깐 둔다. 캐시된 프로세스가 얼려지는 10초보다는 짧다
     */
    private static final long LEAVE_MS = 3_000;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Runnable LEAVE = () -> Process.killProcess(Process.myPid());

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
                codecs = use == null ? "" : use;
                nativeShare(renderer.detachFd(), List.of(codecs.split(" ")).contains(GuestVideo.ENCODE));
                calls.start();
            }
            return true;
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        MAIN.removeCallbacks(LEAVE);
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
        MAIN.postDelayed(LEAVE, LEAVE_MS);
        super.onDestroy();
    }

    /** 앞의 것은 닫는다. fd 는 네이티브의 것이 된다. encode 가 거짓이면 우분투가 인코더를 열지 못한다 */
    private static native void nativeShare(int socket, boolean encode);
    /** 해독 하나를 맡아 끝날 때까지 돌아오지 않는다. fd 는 그대로 부른 쪽의 것이다 */
    private static native void nativeServe(int socket);
    /** @return 요즘의 해독기와 인코더 ({@link VideoNow#recent}) */
    private static native String nativeStatus();
}
