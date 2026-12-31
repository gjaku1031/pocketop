package io.github.gjaku1031.pocketop.phonefiles;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.ninep.NineServer;
import io.github.gjaku1031.pocketop.relay.FdLink;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;

/**
 * 폰의 파일을 우분투에 내는 프로세스({@code :files}). 가상 머신을 쥔 {@code :vm} 이 켜져 있는 동안 묶어 두고 연결만 넘긴다.
 * <p>
 * <b>{@code :vm} 에 두지 않는 까닭</b>: 안드로이드는 저장소를 떼기 전에 그 안의 파일을 연 프로세스를 모두 죽인다(vold 의
 * {@code EmulatedVolume::doUnmount}). 가상 머신은 그것을 켠 프로세스와 함께 끊기므로, 폰의 파일을 여는 일은 죽어도 되는 곳에 둔다.
 * 우분투의 요청을 풀다가 잘못되거나 메모리가 모자라도 이 프로세스만 죽고, {@link PhoneMount} 가 다시 붙인다.
 */
public final class FilesService extends Service {
    private static final String TAG = "PocketopPhoneFiles";
    /** 연결 하나를 넘겨받는다: fd. 답은 없다 */
    static final int SERVE = IBinder.FIRST_CALL_TRANSACTION;

    private PhoneFolder folder;

    @Override public void onCreate() {
        super.onCreate();
        folder = new PhoneFolder(PhoneStorage.SHARED, () -> PhoneFiles.on(this),
                () -> note(R.string.phone_files_note_off), () -> note(R.string.phone_files_note_broken),
                e -> Log.w(TAG, "폰의 저장소를 열지 못함", e));
    }

    /** 폰의 언어로, 터미널에서도 읽히게 영어로 한 번 더 */
    private static String note(int id) {
        String here = Texts.get(id), english = Texts.inTerminal(() -> Texts.get(id));
        return here.equals(english) ? here + "\n" : here + "\n\n" + english + "\n";
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    private final Binder binder = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code != SERVE) return super.onTransact(code, data, reply, flags);
            ParcelFileDescriptor guest = data.readTypedObject(ParcelFileDescriptor.CREATOR);
            if (guest != null) serve(guest);
            return true;
        }
    };

    /** 연결마다 따로 돈다. 새로 붙인 뒤에도 옛 폴더에서 연 파일을 쥔 프로그램이 있으면 옛 연결은 그것이 닫힐 때까지 산다 */
    private void serve(ParcelFileDescriptor guest) {
        FdLink link;
        try {
            link = new FdLink(guest);
        } catch (IOException e) {
            Log.w(TAG, "연결을 받지 못함", e);
            return;
        }
        new Thread(() -> {
            Log.i(TAG, "우분투에 폰의 파일을 냄");
            new NineServer(folder, link.input(), link.output(), (line, e) -> Log.w(TAG, line, e)).run();
            Log.i(TAG, "우분투가 폰의 파일을 놓음");
        }, "phone-files").start();
    }
}
