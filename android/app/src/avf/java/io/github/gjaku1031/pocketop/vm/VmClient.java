package io.github.gjaku1031.pocketop.vm;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.util.Log;

import io.github.gjaku1031.pocketop.relay.FdLink;
import io.github.gjaku1031.pocketop.relay.RelayDialer;
import io.github.gjaku1031.pocketop.relay.RelayLink;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * 가상 머신에 닿는 길. 앱의 어느 프로세스에서나 하나 만들어 쓴다. 가상 머신은 {@code :vm} 프로세스의 {@link VmService} 가 쥐고 있어,
 * 이것을 닫거나 이것을 쥔 프로세스가 죽어도 그대로 돈다.
 */
public final class VmClient implements RelayDialer, VmDesk.Remote {
    private static final String TAG = "PocketopVm";

    /** 가상 머신의 상태 */
    public enum State {
        /** 꺼져 있다 */
        OFF,
        /** 켜는 중. 우분투가 아직 답하지 않는다 */
        STARTING,
        /** 켜져 있고 우분투가 답했다 */
        UP,
        /** 끄는 중 */
        STOPPING,
        /** 끄라고 하지 않았는데 꺼졌다 */
        DIED
    }

    /**
     * 켜진 가상 머신 안의 우분투. {@link State#UP} 은 안에서 누가 답한다는 것뿐이다: 까는 동안과 디스크를 오래 살피는 부팅에서는 initrd 가 답하고,
     * 거기에는 systemd 도 데스크탑도 없다. 한 번 켠 동안에는 뒤로 가지 않는다
     */
    public enum Ubuntu {
        /** 아직 디스크의 우분투가 아니다. 꺼져 있을 때도 이것이다 */
        ABSENT,
        /** 디스크의 우분투가 켜졌다. 처음 까는 중이면 데스크탑은 아직 없을 수 있다 */
        RUNNING,
        /** 깔 것이 다 깔렸다고 우분투가 말했다 */
        INSTALLED
    }

    /** 상태를 듣는 쪽. 메인 스레드에서 불린다 */
    public interface Listener {
        /**
         * 상태가 바뀌었다. 듣기 시작하면 지금의 것이 바로 한 번 온다.
         *
         * @param now 지금 상태
         * @param why 꺼졌거나 켜지 못한 이유. 화면에 보일 글이고, 없으면 null
         */
        void vm(State now, String why);
    }

    /** 게스트와 나눠 쓰는 메모리의 창. 켤 때마다 새것이다 */
    public static final class Window {
        /** 창의 메모리. 받은 쪽이 닫는다 */
        public final ParcelFileDescriptor fd;
        /** 크기 (바이트) */
        public final long size;

        Window(ParcelFileDescriptor fd, long size) {
            this.fd = fd;
            this.size = size;
        }
    }

    /** 상태를 통째로 듣는 쪽. 아무 스레드에서나 불린다. 다른 쪽도 이것이 돌아오기를 기다리므로 붙잡지 않는다 */
    interface StatusListener {
        void status(VmStatus s);

        /**
         * 우분투가 알렸다. 듣기 시작하면 도는 우분투의 지금 것들이 상태 다음에 한 번씩 온다.
         *
         * @param run  몇 번째로 켠 것인지 ({@link VmStatus#run})
         * @param name 사건의 이름
         * @param json 사건의 모든 칸
         */
        default void event(long run, String name, String json) { }

        /** 폰의 메모리가 모자라니 쉬는 앱을 정리해 달라고 한다. 할 수 있는 쪽만 하고 {@link VmDesk.Remote#roomMade} 로 답한다 */
        default void room() { }
    }

    /** 우분투가 알린 것 하나 */
    private record Told(long run, String name, String json) { }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<StatusListener> listeners = new CopyOnWriteArrayList<>();
    /** 알리는 동안 쥔다: 막 듣기 시작한 쪽에 가는 지금 것이, 그사이 온 새것보다 늦게 닿지 않게. this 를 쥔 채로는 잡지 않는다 */
    private final Object telling = new Object();
    private IBinder service;
    private VmStatus last;
    /** 도는 우분투가 알린 것의 마지막 것들 */
    private final Map<String, Told> told = new LinkedHashMap<>();
    /** {@link #hold} 를 닫지 않았다 */
    private boolean holding;

    private final Binder watcher = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            switch (code) {
                case VmWire.CHANGED -> heard(VmWire.read(data));
                case VmWire.EVENT -> heard(new Told(data.readLong(), data.readString(), data.readString()));
                case VmWire.ROOM -> { for (StatusListener l : listeners) l.room(); }
                default -> { return super.onTransact(code, data, reply, flags); }
            }
            return true;
        }
    };

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder b) {
            synchronized (VmClient.this) {
                service = b;
                VmClient.this.notifyAll();
            }
            try {
                if (holding()) sendHold(true);   // 거절하던 프로세스가 죽고 새로 떴다
            } catch (IOException e) {
                Log.w(TAG, "붙자마자 끊김", e);
            }
            Parcel data = Parcel.obtain();
            try {
                data.writeStrongBinder(watcher);
                b.transact(VmWire.WATCH, data, null, IBinder.FLAG_ONEWAY);
            } catch (RemoteException e) {
                Log.w(TAG, "붙자마자 끊김", e);
            } finally {
                data.recycle();
            }
        }

        /** 다시 뜬 프로세스에 안드로이드가 스스로 다시 묶는다 */
        @Override public void onServiceDisconnected(ComponentName name) {
            VmStatus was;
            synchronized (VmClient.this) {
                service = null;
                was = last;
            }
            Log.w(TAG, "가상 머신을 쥔 프로세스가 죽음");
            if (was != null && was.live()) heard(new VmStatus(State.DIED, VmWhy.of(VmWhy.Kind.ABRUPT), 0, 0, false, false, was.limitMb(), was.run(), Ubuntu.ABSENT,
                    was.before(), was.lessMb(), VmStatus.Disk.FINE, VmStatus.Swap.NONE, VmStatus.Ended.NONE));
        }
    };

    /**
     * {@code :vm} 에 묶는다. 가상 머신을 켜지는 않는다.
     *
     * @param c 아무 Context
     */
    public VmClient(Context c) {
        app = c.getApplicationContext();
        app.bindService(new Intent(app, VmService.class), Context.BIND_AUTO_CREATE | Context.BIND_IMPORTANT, Runnable::run, connection);
    }

    /** :vm 이 알린 것 */
    void heard(VmStatus s) {
        synchronized (telling) {
            synchronized (this) {
                last = s;
                told.values().removeIf(t -> t.run != s.run());
                notifyAll();
            }
            for (StatusListener l : listeners) l.status(s);
        }
    }

    private void heard(Told t) {
        synchronized (telling) {
            synchronized (this) {
                told.put(t.name, t);
            }
            for (StatusListener l : listeners) l.event(t.run, t.name, t.json);
        }
    }

    /**
     * 상태를 듣는다. 이것을 닫을 때까지 듣는다.
     *
     * @param l 들을 쪽
     */
    public void listen(Listener l) { watch(s -> main.post(() -> l.vm(s.state(), s.why() == null ? null : s.why().text()))); }

    /**
     * 안의 우분투가 어디까지 됐는지 듣는다. 듣기 시작하면 지금의 것이 바로 한 번 오고, 같은 것이 되풀이해 오기도 한다. 이것을 닫을 때까지 듣는다.
     *
     * @param l 들을 쪽. 메인 스레드에서 불린다
     */
    public void listenUbuntu(Consumer<Ubuntu> l) { watch(s -> main.post(() -> l.accept(s.ubuntu()))); }

    /**
     * 우분투가 듣는 TCP 포트를 듣는다. 이것을 닫을 때까지 듣는다.
     *
     * @param l 들을 쪽. 사건 {@code ports} 의 JSON 이 오고, 가상 머신이 꺼지면 null 이 온다. 아무 스레드에서나 불리므로 오래 붙잡지 않는다
     */
    public void listenPorts(Consumer<String> l) {
        watch(new StatusListener() {
            @Override public void status(VmStatus s) {
                if (!s.live()) l.accept(null);
            }

            @Override public void event(long run, String name, String json) {
                if (name.equals("ports")) l.accept(json);
            }
        });
    }

    /**
     * 디스크의 우분투가 앱에 답하는지 듣는다. 이것을 닫을 때까지 듣는다. 게스트의 relay 만 다시 떠도 false 와 true 가 온다.
     *
     * @param l 들을 쪽. 같은 것이 되풀이해 오기도 한다. 아무 스레드에서나 불리므로 오래 붙잡지 않는다
     */
    public void listenAnswers(Consumer<Boolean> l) { watch(s -> l.accept(s.live() && s.answers() && s.ubuntu() != Ubuntu.ABSENT)); }

    /** @return 켜지 않은 까닭이 이 폰에서 켜져 있는 다른 Pocketop 이면 true. 마지막으로 들은 상태로 답한다 */
    public synchronized boolean blockedByOther() { return last != null && last.why() != null && last.why().kind() == VmWhy.Kind.OTHER_APP; }

    /**
     * 우분투가 꺼져 있는 까닭이 폰의 메모리인지. 마지막으로 들은 상태로 답한다.
     *
     * @return 모자라 켜지 못했으면 모자란 양 (MB, 1 이상). 돌다가 모자라 껐으면 0. 메모리 탓이 아니면 -1
     */
    public synchronized int shortMb() { return last == null || last.why() == null ? -1 : last.why().shortMb(); }

    /** 지금 것을 아직 모르면 붙은 뒤에 온다 */
    @Override public void watch(StatusListener l) {
        synchronized (telling) {
            listeners.add(l);
            VmStatus now;
            List<Told> events;
            synchronized (this) {
                now = last;
                events = List.copyOf(told.values());
            }
            if (now != null) l.status(now);
            for (Told t : events) l.event(t.run, t.name, t.json);
        }
    }

    /** 정해진 크기로 켜라고 한다. 이미 켜져 있거나 켜는 중이면 아무 일 없다. 됐는지는 {@link Listener} 로 온다 */
    public void start() { start(0); }

    /**
     * 켜라고 한다. {@link #start()} 와 같고 크기만 고른다.
     *
     * @param memMb 메모리 (MB). 0 이면 정해진 크기
     */
    @Override public void start(int memMb) { VmService.start(app, memMb); }

    /** 허락은 보내지 않고 물어볼 곳만 보낸다: {@code :vm} 이 디스크를 만들기 바로 전에 묻고, 그때 이 프로세스가 죽었거나 설치가 끝났으면 받지 못한다 */
    @Override public void install(VmDisks.Permit p) {
        VmService.install(app, new Binder() {
            @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
                if (code != VmWire.TAKE) return super.onTransact(code, data, reply, flags);
                VmDisks.Fresh f = p.take();
                reply.writeString(f == null ? null : f.name());
                return true;
            }
        });
    }

    /**
     * 끄라고 한다.
     *
     * @param force 우분투에 묻지 않고 바로 끊을지
     * @throws IOException {@code :vm} 과 끊겨 있음
     */
    @Override public void stop(boolean force) throws IOException {
        try (Call c = new Call()) {
            c.data.writeInt(force ? 1 : 0);
            c.send(VmWire.STOP);
        }
    }

    @Override public void swap(SwapPlan.Choice choice) throws IOException {
        try (Call c = new Call()) {
            c.data.writeString(choice.name());
            c.send(VmWire.SWAP);
            String failed = c.reply.readString();
            if (failed != null) throw new IOException(failed);
        }
    }

    @Override public void roomMade(int gainedMb) {
        try (Call c = new Call()) {
            c.data.writeInt(gainedMb);
            c.send(VmWire.ROOM_MADE);
        } catch (IOException e) {
            Log.i(TAG, "부탁한 프로세스가 그 사이 죽음");
        }
    }

    private synchronized boolean holding() { return holding; }

    private void sendHold(boolean on) throws IOException {
        try (Call c = new Call()) {
            c.data.writeInt(on ? 1 : 0);
            c.data.writeStrongBinder(watcher);
            c.send(VmWire.HOLD);
        }
    }

    @Override public void hold() throws IOException {
        synchronized (this) {
            holding = true;
        }
        sendHold(true);
    }

    /**
     * 게스트의 포트에 붙는다. 듣는 쪽이 아직 없으면 기다리지 않고 던진다. 메인 스레드에서 부르지 않는다.
     *
     * @param port 게스트의 vsock 포트
     * @return 막히는 꼴의 날 소켓. 읽기, 쓰기, 옵션 읽기만 된다. 받은 쪽이 닫는다
     * @throws IOException 가상 머신이 꺼져 있거나 듣는 쪽이 없음
     */
    public ParcelFileDescriptor dialFd(int port) throws IOException {
        try (Call c = new Call()) {
            c.data.writeInt(port);
            c.send(VmWire.DIAL);
            return c.fd();
        }
    }

    @Override public RelayLink dial(int port) throws IOException { return new FdLink(dialFd(port)); }

    /**
     * 게스트와 나눠 쓰는 창을 받는다. 가상 머신을 다시 켜면 앞의 것은 쓸모없다.
     *
     * @return 창
     * @throws IOException 가상 머신이 꺼져 있음
     */
    public Window window() throws IOException {
        try (Call c = new Call()) {
            c.send(VmWire.WINDOW);
            return new Window(c.fd(), c.reply.readLong());
        }
    }

    /** 묶음을 푼다. 가상 머신은 그대로다 */
    @Override public void close() {
        listeners.clear();
        boolean held;
        synchronized (this) {
            held = holding;
            holding = false;
        }
        try {
            if (held) sendHold(false);
        } catch (IOException e) {
            Log.i(TAG, "거절하던 프로세스가 이미 없음");
        }
        app.unbindService(connection);
    }

    /** Binder 부름 하나 */
    private final class Call implements AutoCloseable {
        final Parcel data = Parcel.obtain(), reply = Parcel.obtain();

        void send(int code) throws IOException {
            IBinder b;
            synchronized (VmClient.this) {
                b = service;
            }
            if (b == null) throw new IOException("not bound to the virtual machine service");
            try {
                b.transact(code, data, reply, 0);
            } catch (RemoteException e) {
                throw new IOException(e);
            }
        }

        ParcelFileDescriptor fd() throws IOException {
            String failed = reply.readString();
            ParcelFileDescriptor fd = reply.readTypedObject(ParcelFileDescriptor.CREATOR);
            if (failed != null || fd == null) throw new IOException(failed);
            return fd;
        }

        @Override public void close() {
            data.recycle();
            reply.recycle();
        }
    }
}
