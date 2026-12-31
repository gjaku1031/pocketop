package io.github.gjaku1031.pocketop.vm;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteCallbackList;
import android.os.RemoteException;
import android.util.Log;

import io.github.gjaku1031.pocketop.BuildConfig;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.capability.Api;
import io.github.gjaku1031.pocketop.phonefiles.PhoneMount;
import io.github.gjaku1031.pocketop.relay.RelayControl;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 가상 머신을 쥔 프로세스({@code :vm})의 포그라운드 서비스. AVF 는 켠 프로세스가 죽으면 가상 머신도 끊으므로 다른 일을 두지 않는다.
 * 켜라는 말은 {@code startForegroundService} 로 받아 켜져 있는 동안 남고, 나머지는 묶인 쪽이 Binder 로 부른다 ({@link VmWire}).
 * 묶인 쪽이 모두 죽어도 가상 머신은 돈다.
 */
public final class VmService extends Service {
    private static final String TAG = "PocketopVm";
    private static final String CHANNEL = "pocketop-vm";
    private static final int NOTICE = 0x7e40;
    /** 까는 것을 멈춘 까닭. 앱의 화면 쪽이 죽어 있으면 이것만이 말한다 */
    static final int STOPPED = 0x7e41;
    /** 포트를 지켜보라는 말의 답 (ms) */
    private static final int PORTS_MS = 10_000;
    private static final String MEMORY = "memory";
    private static final String PERMIT = "permit";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final RemoteCallbackList<Watcher> watchers = new RemoteCallbackList<>();
    private VmEngine engine;
    private int lastStart;
    private boolean foreground;
    private VmHolder holder;
    /** 듣는 쪽에 마지막으로 알린 것. 메인 스레드에서만 */
    private VmStatus toldStatus;
    private Map<String, String> toldEvents = Map.of();

    /** 듣는 쪽 하나. {@link RemoteCallbackList} 가 죽은 것을 스스로 뺀다 */
    private record Watcher(IBinder binder) implements android.os.IInterface {
        @Override public IBinder asBinder() { return binder; }
    }

    /**
     * 켜라고 한다. 이미 켜져 있으면 아무 일 없다.
     *
     * @param c     아무 Context
     * @param memMb 메모리 (MB). 0 이면 정해진 크기
     */
    static void start(Context c, int memMb) { c.startForegroundService(new Intent(c, VmService.class).putExtra(MEMORY, memMb)); }

    /**
     * 우분투를 깔려고 켠다. 이미 켜져 있으면 아무 일 없다.
     *
     * @param c     아무 Context
     * @param giver 디스크를 만들 허락을 물어볼 곳 ({@link VmWire#TAKE})
     */
    static void install(Context c, IBinder giver) {
        Bundle b = new Bundle();
        b.putBinder(PERMIT, giver);
        c.startForegroundService(new Intent(c, VmService.class).putExtras(b));
    }

    /**
     * 가상 머신이 쓰는 폴더.
     *
     * @param c 아무 Context
     * @return {@code files/vm}
     */
    static File dir(Context c) { return new File(c.getFilesDir(), "vm"); }

    /**
     * 우분투의 디스크. 파일만 보고 가상 머신이나 {@code :vm} 프로세스를 부르지 않는다.
     *
     * @param c 아무 Context
     * @return {@link #dir} 의 디스크
     */
    public static VmDisks disks(Context c) { return new VmDisks(dir(c)); }

    @Override public void onCreate() {
        super.onCreate();
        File dir = dir(this);
        dir.mkdirs();
        AvfHypervisor avf = new AvfHypervisor(getApplicationContext());
        VmFiles files = new VmFiles(dir, disks(this), name -> getAssets().open("vm/" + name), build());
        engine = new VmEngine(files, new VmLog(dir), new AndroidVmPhone(getApplicationContext(), avf), avf, new VmEngine.Times(),
                BuildConfig.VERSION_NAME, () -> main.post(this::changed), phoneFiles());
        holder = new VmHolder(engine::hold);
        Log.i(TAG, "서비스 뜸: " + engine.status());
    }

    /** 우분투가 듣는 포트를 알리게 한다. 끊겼다 다시 이어질 때마다 새로 시켜야 한다. 까는 중의 initrd 에는 열 것이 없다 */
    private static void watchPorts(RelayControl wire) {
        if (!wire.inUbuntu()) return;
        new Thread(() -> {
            try {
                wire.ask("ports", new JSONObject(Map.of("watch", true)), PORTS_MS);
            } catch (IOException e) {
                Log.w(TAG, "우분투의 포트를 지켜보지 못함", e);
            }
        }, "vm-ports").start();
    }

    /** 폰의 파일을 우분투에 붙인다. 여는 것은 다른 프로세스다 */
    private VmEngine.Linked phoneFiles() {
        PhoneMount mount = new PhoneMount(this);
        return new VmEngine.Linked() {
            @Override public void on(Hypervisor.Machine machine, RelayControl wire) {
                mount.on(machine::socket, wire);
                watchPorts(wire);
            }

            @Override public void off() { mount.off(); }
        };
    }

    /** @return 깔린 앱의 이름표. 개발 중에는 판 번호가 같은 채로 내용이 바뀌므로 깐 때도 넣는다 */
    private String build() {
        try {
            return BuildConfig.VERSION_CODE + ":" + getPackageManager().getPackageInfo(getPackageName(), 0).lastUpdateTime;
        } catch (PackageManager.NameNotFoundException e) { throw new IllegalStateException(e); }   // 저 자신이다
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        lastStart = startId;
        getSystemService(NotificationManager.class)
                .createNotificationChannel(new NotificationChannel(CHANNEL, Texts.get(R.string.vm_channel), NotificationManager.IMPORTANCE_LOW));
        if (intent != null) {
            IBinder giver = intent.getExtras() == null ? null : intent.getExtras().getBinder(PERMIT);
            if (giver == null) engine.start(intent.getIntExtra(MEMORY, 0));
            else engine.install(VmWire.permit(giver));
        }
        Notification n = notice(engine.status());
        if (Api.android14()) startForeground(NOTICE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(NOTICE, n);
        foreground = true;
        // 죽은 뒤 안드로이드가 되살려도 켜지 않는다. 갑자기 꺼진 것을 다시 켤지는 여기서 정할 일이 아니다
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    /** 메인 스레드. 상태가 바뀔 때마다 */
    private void changed() {
        VmStatus s = engine.status();
        Map<String, String> events = engine.events();
        boolean same = s.equals(toldStatus);
        Map<String, String> news = new LinkedHashMap<>(events);
        if (toldStatus != null && toldStatus.run() == s.run()) news.entrySet().removeAll(toldEvents.entrySet());
        toldStatus = s;
        toldEvents = events;
        if (!same) Log.i(TAG, "상태: " + s);
        // 듣는 쪽에 알리기 전에: 살아 있는 화면 쪽은 꺼진 것을 듣고 이 알림을 거둔 뒤 제가 말한다
        if (!same && !s.live() && s.why() != null && s.why().kind() == VmWhy.Kind.METERED)
            getSystemService(NotificationManager.class).notify(STOPPED, stopped(s.why().text()));
        else if (!same && s.live()) VmFacts.clearNotice(this);
        for (int i = watchers.beginBroadcast() - 1; i >= 0; i--) tell(watchers.getBroadcastItem(i).binder(), same ? null : s, s.run(), news);
        watchers.finishBroadcast();
        if (same || !foreground) return;
        if (s.live()) {
            getSystemService(NotificationManager.class).notify(NOTICE, notice(s));
            return;
        }
        foreground = false;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf(lastStart);   // 그 사이 새로 켜라고 했으면 남는다
    }

    /** @param s 알릴 상태. 그대로면 null */
    private static void tell(IBinder watcher, VmStatus s, long run, Map<String, String> events) {
        try {
            if (s != null) send(watcher, VmWire.CHANGED, p -> VmWire.write(p, s));
            for (Map.Entry<String, String> e : events.entrySet())
                send(watcher, VmWire.EVENT, p -> {
                    p.writeLong(run);
                    p.writeString(e.getKey());
                    p.writeString(e.getValue());
                });
        } catch (RemoteException e) {
            Log.i(TAG, "듣던 쪽이 없어짐");
        }
    }

    private static void send(IBinder watcher, int code, Consumer<Parcel> fill) throws RemoteException {
        Parcel p = Parcel.obtain();
        try {
            fill.accept(p);
            watcher.transact(code, p, null, IBinder.FLAG_ONEWAY);
        } finally {
            p.recycle();
        }
    }

    private PendingIntent open() {
        Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        return open == null ? null : PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification stopped(String why) {
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .setContentTitle(Texts.get(R.string.job_name_base))
                .setContentText(why)
                .setStyle(new Notification.BigTextStyle().bigText(why))
                .setContentIntent(open())
                .setAutoCancel(true)
                .build();
    }

    private Notification notice(VmStatus s) {
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .setContentTitle(Texts.get(switch (s.state()) {
                    case UP -> R.string.vm_on;
                    case STOPPING -> R.string.vm_stopping;
                    default -> R.string.vm_starting;
                }))
                .setContentIntent(open())
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .build();
    }

    private final Binder binder = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            switch (code) {
                case VmWire.WATCH -> {
                    IBinder w = data.readStrongBinder();
                    watchers.register(new Watcher(w));
                    main.post(() -> tell(w, engine.status(), engine.status().run(), engine.events()));   // 바뀐 것을 알리는 스레드에서: 늦게 간 옛 상태가 새 상태를 덮지 않게
                }
                case VmWire.STOP -> engine.stop(data.readInt() != 0);
                case VmWire.HOLD -> holder.hold(data.readInt() != 0, data.readStrongBinder());
                case VmWire.DIAL -> {
                    int port = data.readInt();
                    answer(reply, () -> engine.socket(port), true);
                }
                case VmWire.WINDOW -> {
                    answer(reply, engine::window, false);
                    reply.writeLong(engine.windowBytes());
                }
                default -> { return super.onTransact(code, data, reply, flags); }
            }
            return true;
        }
    };

    /** fd 하나를 내는 일 */
    private interface Opening {
        ParcelFileDescriptor open() throws IOException;
    }

    /** 답은 안 된 까닭(로그용 원문, 됐으면 null)과 fd 다 */
    private static void answer(Parcel reply, Opening o, boolean ours) {
        ParcelFileDescriptor fd = null;
        String failed = null;
        try {
            fd = o.open();
        } catch (IOException | RuntimeException e) {
            failed = String.valueOf(e.getMessage());
        }
        reply.writeString(failed);
        reply.writeTypedObject(fd, ours ? android.os.Parcelable.PARCELABLE_WRITE_RETURN_VALUE : 0);   // 앞의 것이면 적고 나서 닫는다
    }
}
