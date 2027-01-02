package io.github.gjaku1031.pocketop.vm;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.hardware.display.DisplayManager;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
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
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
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
    private static final int PORTS_TRIES = 10;
    private static final String MEMORY = "memory";
    private static final String PERMIT = "permit";
    /** 가상 머신이 꺼진 뒤 더 깨워 두는 동안 (ms) */
    private static final long AFTER_MS = 10_000;
    /** 폰이 꺼질 때 우분투가 꺼지기를 기다리는 한도 (ms). 안드로이드는 방송 하나를 10초까지만 기다린다 */
    private static final long PHONE_OFF_MS = 9_000;

    /** 잡은 예외를 문제 보고가 볼 곳에 남기는 길 */
    private static volatile Consumer<Throwable> caught = e -> { };

    private final Handler main = new Handler(Looper.getMainLooper());
    private final RemoteCallbackList<Watcher> watchers = new RemoteCallbackList<>();
    private VmEngine engine;
    private AndroidVmPhone phone;
    private int lastStart;
    private boolean foreground;
    private VmHolder holder;
    private VmAwake awake;
    private WayHold way;
    private DisplayManager displays;
    /** 듣는 쪽에 마지막으로 알린 것. 메인 스레드에서만 */
    private VmStatus toldStatus;
    private Map<String, String> toldEvents = Map.of();
    /** 문제 보고에 남긴 {@link #safely} 의 일: 되풀이되는 것이 다른 기록을 밀어내지 않게 한 번씩만 */
    private final Set<String> odd = ConcurrentHashMap.newKeySet();

    /** 듣는 쪽 하나. {@link RemoteCallbackList} 가 죽은 것을 스스로 뺀다 */
    private record Watcher(IBinder binder) implements android.os.IInterface {
        @Override public IBinder asBinder() { return binder; }
    }

    /**
     * 잡은 예외를 남길 곳을 꽂는다. {@code report} 는 이 패키지에 기대므로 여기서 부르지 못한다.
     *
     * @param to 남길 곳. 예외를 던지지 않아야 한다
     */
    public static void onCaught(Consumer<Throwable> to) { caught = to; }

    /** @param e 잡아서 프로세스가 죽지 않은 뜻밖의 예외 */
    static void caught(Throwable e) { caught.accept(e); }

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
     * 콘솔과 켜고 끈 차례의 기록 (명령 {@code pocketop vm log} 가 읽는 것).
     *
     * @param c 앱
     * @return 앞 부팅부터 이번 부팅까지의 파일들. 아직 없는 것도 든다
     */
    public static java.util.List<File> logs(Context c) { return new VmLog(dir(c)).files(); }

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
        phone = new AndroidVmPhone(getApplicationContext(), avf);
        engine = new VmEngine(files, new VmLog(dir), phone, avf, new VmEngine.Times(),
                BuildConfig.VERSION_NAME, () -> post("status", this::changed), phoneFiles(), new PhoneSwap());
        phone.roomMaker(() -> post("room", this::askRoom));
        holder = new VmHolder(engine::hold);
        PowerManager.WakeLock wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pocketop:ubuntu");
        wake.setReferenceCounted(false);
        awake = new VmAwake(new VmAwake.Lock() {
            @android.annotation.SuppressLint("WakelockTimeout")   // 우분투가 도는 동안이고, 이 프로세스가 죽으면 안드로이드가 놓는다
            @Override public void on() {
                wake.acquire();
                Log.i(TAG, "폰을 깨워 둠");
            }

            @Override public void offSoon() {
                wake.acquire(AFTER_MS);
                Log.i(TAG, "폰을 재워도 됨");
            }
        });
        way = new WayHold(this);
        displays = getSystemService(DisplayManager.class);
        displays.registerDisplayListener(monitors, main);
        monitors.onDisplayChanged(0);
        registerReceiver(phoneOff, new IntentFilter(Intent.ACTION_SHUTDOWN));
        Log.i(TAG, "서비스 뜸: " + engine.status());
    }

    /** 우분투가 듣는 포트를 알리게 한다. 끊겼다 다시 이어질 때마다 새로 시켜야 한다. 까는 중의 initrd 에는 열 것이 없다 */
    private static void watchPorts(RelayControl wire) {
        if (!wire.inUbuntu()) return;
        new Thread(() -> {
            for (int left = PORTS_TRIES; left > 0; left--) {
                try {
                    wire.ask("ports", new JSONObject(Map.of("watch", true)), PORTS_MS);
                    return;
                } catch (IOException | RuntimeException e) {   // 끊긴 것이면 남은 차례도 바로 실패하고, 다시 이어지면 새로 시킨다
                    Log.w(TAG, "우분투의 포트를 지켜보지 못함: " + e);
                }
                android.os.SystemClock.sleep(PORTS_MS);
            }
        }, "vm-ports").start();
    }

    private final DisplayManager.DisplayListener monitors = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) { onDisplayChanged(id); }
        @Override public void onDisplayRemoved(int id) { onDisplayChanged(id); }
        @Override public void onDisplayChanged(int id) { safely("monitors", () -> awake.monitor(displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).length > 0)); }
    };

    /** 폰이 꺼지거나 다시 켜진다. 배터리가 다 됐을 때도 온다. 우분투가 디스크를 맞추고 꺼질 때까지 안드로이드를 붙잡는다 */
    private final BroadcastReceiver phoneOff = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            PendingResult hold = goAsync();
            new Thread(() -> {
                long by = android.os.SystemClock.uptimeMillis() + PHONE_OFF_MS;
                engine.phoneOff();
                while (engine.status().live() && android.os.SystemClock.uptimeMillis() < by) android.os.SystemClock.sleep(50);
                Log.i(TAG, "폰이 꺼짐: " + engine.status().state());
                hold.finish();
            }, "vm-phone-off").start();
        }
    };

    @Override public void onDestroy() {
        unregisterReceiver(phoneOff);
        displays.unregisterDisplayListener(monitors);
        super.onDestroy();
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
        safely("language", phone::lang);   // 아래 알림의 글도 지금 언어로
        getSystemService(NotificationManager.class)
                .createNotificationChannel(new NotificationChannel(CHANNEL, Texts.get(R.string.vm_channel), NotificationManager.IMPORTANCE_LOW));
        // 켜기 전에: 가상 머신의 프로세스는 켤 때 이 프로세스가 받던 CPU 를 물려받는다. 다른 앱이 앞일 때 켜면 포그라운드가 되기 전에는 적게 받는다
        Notification n = notice(engine.status());
        if (Api.android14()) startForeground(NOTICE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(NOTICE, n);
        foreground = true;
        if (intent != null) {
            IBinder giver = intent.getExtras() == null ? null : intent.getExtras().getBinder(PERMIT);
            if (giver == null) engine.start(intent.getIntExtra(MEMORY, 0));
            else engine.install(VmWire.permit(giver));
        }
        // 죽은 뒤 안드로이드가 되살려도 켜지 않는다. 갑자기 꺼진 것을 다시 켤지는 여기서 정할 일이 아니다
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    /**
     * 곁일 하나. 이 프로세스가 죽으면 우분투도 전원을 잃으므로, 알림이나 깨워 두기가 안 된다고 죽지 않게 잡는다.
     *
     * @param what 로그에 적을 이름
     * @param job  할 일
     */
    private void safely(String what, Runnable job) {
        try {
            job.run();
        } catch (RuntimeException e) {
            Log.e(TAG, "뜻밖의 예외 (" + what + "): 잡고 계속함", e);
            if (odd.add(what)) caught(e);
        }
    }

    private boolean post(String what, Runnable job) { return main.post(() -> safely(what, job)); }

    /** 메인 스레드. 상태가 바뀔 때마다. 듣는 쪽에 알리는 것과 다 꺼진 뒤 내려가는 것은 앞의 것이 안 돼도 한다 */
    private void changed() {
        VmEngine.Seen now = engine.seen();
        VmStatus s = now.status();
        Map<String, String> events = now.events();
        boolean same = s.equals(toldStatus);
        Map<String, String> news = new LinkedHashMap<>(events);
        if (toldStatus != null && toldStatus.run() == s.run()) news.entrySet().removeAll(toldEvents.entrySet());
        toldStatus = s;
        toldEvents = events;
        if (!same) Log.i(TAG, "상태: " + s);
        safely("awake", () -> awake.state(s.state()));
        safely("way", () -> way.live(s.live()));
        // 듣는 쪽에 알리기 전에: 살아 있는 화면 쪽은 꺼진 것을 듣고 이 알림을 거둔 뒤 제가 말한다
        if (!same && !s.live() && s.why() != null && s.why().kind() == VmWhy.Kind.METERED)
            safely("stopped notice", () -> getSystemService(NotificationManager.class).notify(STOPPED, stopped(s.why().text())));
        else if (!same && s.live()) safely("stopped notice off", () -> VmFacts.clearNotice(this));
        for (int i = watchers.beginBroadcast() - 1; i >= 0; i--) tell(watchers.getBroadcastItem(i).binder(), same ? null : s, s.run(), news);
        watchers.finishBroadcast();
        if (same || !foreground) return;
        if (s.live()) {
            safely("notice", () -> getSystemService(NotificationManager.class).notify(NOTICE, notice(s)));
            return;
        }
        foreground = false;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf(lastStart);   // 그 사이 새로 켜라고 했으면 남는다
    }

    /** 메인 스레드. 쉬는 앱을 정리할 수 있는 쪽은 메인 프로세스에 있다: 셸 권한의 일꾼은 그쪽만 부른다 */
    private void askRoom() {
        for (int i = watchers.beginBroadcast() - 1; i >= 0; i--) {
            try {
                send(watchers.getBroadcastItem(i).binder(), VmWire.ROOM, p -> { });
            } catch (RemoteException e) {
                Log.i(TAG, "듣던 쪽이 없어짐");
            }
        }
        watchers.finishBroadcast();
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
                    post("watcher", () -> {
                        VmEngine.Seen now = engine.seen();
                        tell(w, now.status(), now.status().run(), now.events());
                    });   // 바뀐 것을 알리는 스레드에서: 늦게 간 옛 상태가 새 상태를 덮지 않게
                }
                case VmWire.STOP -> engine.stop(data.readInt() != 0);
                case VmWire.AWAKE -> {
                    boolean keep = data.readInt() != 0;
                    post("awake setting", () -> awake.setting(keep));
                }
                case VmWire.LIMITED -> phone.limited(data.readInt() != 0);
                case VmWire.ROOM_MADE -> engine.roomMade(data.readInt());
                case VmWire.SWAP -> {
                    String failed = null;
                    try {
                        engine.swap(SwapPlan.Choice.valueOf(data.readString()));
                    } catch (IOException | IllegalArgumentException e) {
                        failed = String.valueOf(e);
                    }
                    reply.writeString(failed);
                }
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
