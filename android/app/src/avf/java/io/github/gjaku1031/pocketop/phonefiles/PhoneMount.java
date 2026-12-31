package io.github.gjaku1031.pocketop.phonefiles;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.util.Log;

import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayControl;

import org.json.JSONObject;

import java.io.IOException;
import java.util.Map;

/**
 * 폰의 파일을 우분투의 {@code /mnt/phone} 에 붙인다. 가상 머신을 쥔 프로세스에서 돌고, 폰의 파일은 여기서 하나도 열지 않는다({@link FilesService}).
 * <p>
 * 붙이는 때는 둘이다: 우분투의 제어가 이어질 때마다, 그리고 {@code :files} 가 새로 떴을 때. 이미 붙어 있는지 따지지 않고 새로 붙인다. 새로 붙여도 옛 폴더에서 열어 둔 파일은 옛 연결로 계속 쓰인다.
 */
public final class PhoneMount {
    /** 우분투에서 폰의 파일이 보이는 자리. relay 의 기본값이다 */
    public static final String PATH = "/mnt/phone";
    private static final String TAG = "PocketopPhoneFiles";
    /** 붙이라는 말의 답 (ms). 우분투는 연결을 5초까지 기다리고, 붙이는 동안 우리에게 몇 번 물어본다 */
    private static final int ANSWER_MS = 15_000;
    /** 붙이지 못했을 때 다시 해 보는 수. 기다리는 틈은 배로 는다: 1초에서 16초까지. 그 뒤로는 새로 이어지거나 {@code :files} 가 새로 뜰 때 한다 */
    private static final int TRIES = 5;
    /**
     * 커널의 9P 에 주는 말 (docs/avf/FILES.md 에 까닭과 잰 값).
     * {@code msize=131096}: 한 번에 128KB 씩(앞의 24 바이트는 머리). 이만큼의 이어진 메모리가 없어도 되게 고친 커널(vm/kernel 의 패치 0003)에서만
     * 안전하다. 그 고침이 없으면 메모리가 조각난 우분투에서 읽기와 저장이 실패한다.
     * {@code cache=readahead}: 쓰기는 곧바로 폰에 가고 읽기만 미리 한다. 쓰기까지 모아 두면 폰의 자리가 모자라도 복사가 된 것으로 끝난다.
     * {@code access=any}: 권한은 우분투의 커널이 파일의 모습으로 본다. {@code noxattr}: 폰의 저장소에 없는 것을 파일마다 묻지 않게.
     */
    static final String OPTIONS = "msize=131096,cache=readahead,access=any,noxattr";

    /** 게스트의 포트에 붙는 길 */
    public interface Guest {
        /**
         * 붙는다.
         *
         * @param port 게스트의 포트
         * @return 날 소켓. 받은 쪽이 닫는다
         * @throws IOException 꺼졌거나 듣지 않는다
         */
        ParcelFileDescriptor socket(int port) throws IOException;
    }

    /** 폰의 파일을 내는 쪽 */
    interface Server {
        /**
         * 연결을 넘긴다. 받은 쪽은 제 것을 따로 쥔다.
         *
         * @param guest 게스트와의 연결
         * @throws IOException 죽었다
         */
        void serve(ParcelFileDescriptor guest) throws IOException;
    }

    /** {@code :files} 를 붙잡고 놓는 길 */
    interface Binding {
        /**
         * 띄우고 붙잡는다. 죽으면 다시 뜨는 대로 {@link #server} 가 불린다.
         *
         * @param to 알릴 곳
         */
        void bind(PhoneMount to);

        /** 놓는다 */
        void unbind();
    }

    private final Binding binding;
    private Guest guest;
    private RelayControl wire;
    private Server server;
    private boolean bound;
    /** 붙일 일이 생길 때마다 하나씩 는다 */
    private int wanted;
    private boolean working;
    private final long firstPauseMs;

    PhoneMount(Binding binding, long firstPauseMs) {
        this.binding = binding;
        this.firstPauseMs = firstPauseMs;
    }

    /**
     * 폰에서 쓰는 것을 만든다. 우분투가 이어질 때까지 아무 일도 하지 않는다.
     *
     * @param c 아무 Context
     */
    public PhoneMount(Context c) { this(new ServiceBinding(c.getApplicationContext()), 1000); }

    /**
     * 게스트의 제어가 이어졌다. 바로 돌아온다. <b>우분투가 아니면 아무것도 붙이지 않는다</b>: 까는 중의 initrd 는 제 파일을 모두 지우며 우분투로 넘어간다.
     * 거기에 폰의 파일이 붙어 있으면 그것까지 지울 수 있다. relay 도 거절하지만 부르지도 않는다.
     *
     * @param guest 게스트의 포트에 붙는 길
     * @param wire  제어 연결
     */
    public void on(Guest guest, RelayControl wire) {
        synchronized (this) {
            boolean ubuntu = wire.inUbuntu();
            this.guest = ubuntu ? guest : null;
            this.wire = ubuntu ? wire : null;
            if (!ubuntu) return;
            if (bound) {
                again();
                return;
            }
            bound = true;
        }
        binding.bind(this);
    }

    /** 가상 머신이 꺼졌다 */
    public void off() {
        synchronized (this) {
            guest = null;
            wire = null;
            server = null;
            notifyAll();
            if (!bound) return;
            bound = false;
        }
        binding.unbind();
    }

    /**
     * 내는 쪽이 떴거나 죽었다.
     *
     * @param now 뜬 것, 죽었으면 null
     */
    synchronized void server(Server now) {
        server = bound ? now : null;
        again();
    }

    /** 잠금을 쥐고 부른다 */
    private void again() {
        wanted++;
        notifyAll();
        if (working || server == null || wire == null) return;
        working = true;
        new Thread(this::work, "phone-mount").start();
    }

    private void work() {
        int doing = -1, failed = 0;
        while (true) {
            Guest g;
            RelayControl w;
            Server s;
            synchronized (this) {
                // 떠나는 것과 working 을 내리는 것이 한 잠금 안이라, 그 사이에 온 일을 놓치지 않는다
                if (failed > 0 && doing == wanted && failed <= TRIES) pause(firstPauseMs << failed - 1);
                if (doing == wanted && (failed == 0 || failed > TRIES) || server == null || wire == null) {
                    working = false;
                    return;
                }
                if (doing != wanted) failed = 0;
                doing = wanted;
                g = guest;
                w = wire;
                s = server;
            }
            try {
                try (ParcelFileDescriptor fd = g.socket(Relay.PHONE_FILES)) {
                    s.serve(fd);
                }
                w.ask("mount", new JSONObject(Map.of("options", OPTIONS)), ANSWER_MS);
                Log.i(TAG, "우분투의 /mnt/phone 에 붙임");
                failed = 0;
            } catch (IOException | RuntimeException e) {
                // 이 프로세스가 죽으면 우분투도 끊긴다. 뜻밖의 것도 여기서 멎는다
                Log.w(TAG, "우분투에 폰의 파일을 붙이지 못함", e);
                failed++;
            }
        }
    }

    /** 잠금을 쥐고 부른다. 새 일이 생기거나 꺼지면 바로 깬다 */
    private void pause(long ms) {
        long by = System.nanoTime() + ms * 1_000_000;
        int now = wanted;
        try {
            for (long left; now == wanted && server != null && wire != null && (left = (by - System.nanoTime()) / 1_000_000) > 0; ) wait(left);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 안드로이드의 서비스 묶기 */
    private static final class ServiceBinding implements Binding, ServiceConnection {
        private final Context app;
        private volatile PhoneMount to;

        ServiceBinding(Context app) { this.app = app; }

        @Override public void bind(PhoneMount to) {
            this.to = to;
            app.bindService(new Intent(app, FilesService.class), Context.BIND_AUTO_CREATE | Context.BIND_IMPORTANT, Runnable::run, this);
        }

        @Override public void unbind() { app.unbindService(this); }

        @Override public void onServiceConnected(ComponentName name, IBinder b) {
            to.server(guest -> {
                Parcel data = Parcel.obtain();
                try {
                    data.writeTypedObject(guest, 0);
                    b.transact(FilesService.SERVE, data, null, IBinder.FLAG_ONEWAY);
                } catch (RemoteException e) {
                    throw new IOException(e);
                } finally {
                    data.recycle();
                }
            });
        }

        /** 안드로이드가 스스로 다시 띄우고 다시 묶는다 */
        @Override public void onServiceDisconnected(ComponentName name) {
            Log.w(TAG, "폰의 파일을 내던 프로세스가 죽음");
            to.server(null);
        }
    }
}
