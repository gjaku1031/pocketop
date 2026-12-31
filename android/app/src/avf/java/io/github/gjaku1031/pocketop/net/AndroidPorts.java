package io.github.gjaku1031.pocketop.net;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayCommand;
import io.github.gjaku1031.pocketop.relay.RelayProcess;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.vm.VmClient;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

/** {@link PhonePorts} 의 폰 쪽: 우분투의 포트를 듣고, 바깥에 연 동안 알림을 두고, 폰의 네트워크가 바뀌면 우분투의 것을 살핀다 */
public final class AndroidPorts implements PhonePorts.Phone {
    /** 앱 로그의 태그 */
    public static final String TAG = PhonePorts.TAG;
    /** 알림의 '닫기' 가 보내는 동작 */
    public static final String ACTION_CLOSE = "io.github.gjaku1031.pocketop.PORT_CLOSE";
    /** 위험해져 닫았다는 알림의 '다시 열기' 가 보내는 동작. {@link #GUEST} 와 {@link #PHONE} 을 싣는다 */
    public static final String ACTION_ALLOW = "io.github.gjaku1031.pocketop.PORT_ALLOW";
    /** 우분투의 포트 */
    public static final String GUEST = "guest";
    /** 폰의 포트 */
    public static final String PHONE = "phone";
    /** 알림을 밀어 지우면 오는 동작 */
    public static final String ACTION_SWIPED = "io.github.gjaku1031.pocketop.PORT_NOTICE_SWIPED";
    private static final String CHANNEL = "pocketop-ports";
    private static final int NOTICE = 0x7e50, NOTICE_SHUT = 0x7e51;
    private static final String KEPT = "outside";
    private static final long RETRY_MS = 10_000;
    /** 네트워크가 바뀐 뒤 우분투의 것을 살피는 때 (ms). 안드로이드가 가상 머신의 네트워크를 새로 만드는 데 몇 초가 걸릴 수 있다 */
    private static final int[] LOOK_MS = {3_000, 20_000};
    /** 살피기의 한도 (초). 넘으면 우분투가 답하지 않는 것이라 다음 번에 다시 본다 */
    private static final int LOOK_S = 60;

    private static PhonePorts ports;
    private static AndroidOutgoing outgoing;

    private final Context app;
    private final NotificationManager notices;
    private final ConnectivityManager networks;
    private final SharedPreferences prefs;

    private AndroidPorts(Context app) {
        this.app = app;
        notices = app.getSystemService(NotificationManager.class);
        networks = app.getSystemService(ConnectivityManager.class);
        prefs = app.getSharedPreferences("pocketop-ports", Context.MODE_PRIVATE);
    }

    /**
     * 우분투의 포트를 열기 시작한다. 이미 하고 있으면 그것을 준다. 가상 머신을 켜지는 않는다.
     *
     * @param c 아무 Context. 메인 프로세스여야 한다
     * @return 앱에 하나인 것
     */
    public static synchronized PhonePorts start(Context c) {
        if (ports != null) return ports;
        AndroidPorts phone = new AndroidPorts(c.getApplicationContext());
        phone.shown(List.of());   // 앞 프로세스가 남긴 것. 그 문은 함께 닫혔다
        VmClient machine = new VmClient(phone.app);   // 이 프로세스가 사는 동안 쥔다
        ports = new PhonePorts(machine::dial, phone, PhonePorts.read(phone.prefs.getString(KEPT, "")), RETRY_MS);
        machine.listenPorts(ports::heard);
        outgoing = new AndroidOutgoing(phone.app, machine);
        phone.followNetworks(new Relay(machine::dial));
        return ports;
    }

    /**
     * 우분투가 밖으로 거는 연결의 길을 말한다.
     *
     * @return 사람이 읽을 한 줄. 가상 머신이 꺼져 있거나 아직 정하지 못했으면 null
     */
    public static synchronized String way() {
        Way w = outgoing == null ? null : outgoing.way();
        if (w == null) return null;
        return Texts.get(w.byApp() ? R.string.port_way_vpn : w.equals(Way.NONE) ? R.string.port_way_blocked : R.string.port_way_direct);
    }

    /** 밀어 지운 알림을 다시 띄운다. 알림을 꺼 두었으면 문을 닫고, 다시 켰으면 연다 */
    public static synchronized void showAgain() { if (ports != null) ports.showAgain(); }

    // ================= 바깥에 연 것 =================

    @Override public boolean canShow() {
        channel();
        NotificationChannel ch = notices.getNotificationChannel(CHANNEL);
        return notices.areNotificationsEnabled() && (ch == null || ch.getImportance() != NotificationManager.IMPORTANCE_NONE);
    }

    private void channel() {
        notices.createNotificationChannel(new NotificationChannel(CHANNEL, Texts.onPhone(() -> Texts.get(R.string.port_channel)), NotificationManager.IMPORTANCE_LOW));
    }

    @Override public void shown(List<PhonePorts.Outside> now) {
        channel();
        show(NOTICE, now.stream().filter(o -> o.state() == PhonePorts.State.OPEN).collect(Collectors.toList()), this::notice);
        show(NOTICE_SHUT, now.stream().filter(o -> o.state() != PhonePorts.State.OPEN).collect(Collectors.toList()), this::shut);
    }

    private void show(int id, List<PhonePorts.Outside> which, Function<List<PhonePorts.Outside>, Notification> notice) {
        if (which.isEmpty()) notices.cancel(id);
        else notices.notify(id, Texts.onPhone(() -> notice.apply(which)));
    }

    /** 허용한 뒤 위험해져 닫은 것. 지워도 닫힌 채라 다시 띄우지 않는다 */
    private Notification shut(List<PhonePorts.Outside> shut) {
        String text = shut.stream().map(o -> Texts.get(switch (o.state()) {
            case ANYONE -> R.string.port_no_login;
            case NO_FIREWALL -> R.string.port_no_firewall;
            default -> R.string.port_now_password;
        }, o.guest())).collect(Collectors.joining("\n"));
        Notification.Builder b = new Notification.Builder(app, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle(Texts.get(R.string.port_shut_title))
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setCategory(Notification.CATEGORY_STATUS);
        shut.stream().filter(o -> o.state() == PhonePorts.State.CHANGED).limit(3).forEach(o -> b.addAction(new Notification.Action.Builder(null,
                Texts.get(R.string.port_shut_allow, o.phone()), PendingIntent.getBroadcast(app, o.guest(), intent(ACTION_ALLOW).putExtra(GUEST, o.guest()).putExtra(PHONE, o.phone()),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build()));
        return b.build();
    }

    private Notification notice(List<PhonePorts.Outside> open) {
        String numbers = open.stream().map(o -> Integer.toString(o.phone())).collect(Collectors.joining(", "));
        String text = Texts.get(open.stream().anyMatch(PhonePorts.Outside::password) ? R.string.port_notice_password : R.string.port_notice_text, numbers);
        return new Notification.Builder(app, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setContentTitle(Texts.get(R.string.port_notice_title))
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setDeleteIntent(tell(ACTION_SWIPED))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_STATUS)
                .addAction(new Notification.Action.Builder(null, Texts.get(R.string.port_notice_close), tell(ACTION_CLOSE)).build())
                .build();
    }

    private PendingIntent tell(String action) {
        return PendingIntent.getBroadcast(app, 0, intent(action), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Intent intent(String action) { return new Intent(action).setClassName(app, "io.github.gjaku1031.pocketop.PortNoticeReceiver"); }

    @Override public void keep(Map<Integer, PhonePorts.Allowed> chosen) { prefs.edit().putString(KEPT, PhonePorts.write(chosen)).apply(); }

    @Override public boolean lets(InetAddress mine) {
        String name = null;
        try {
            NetworkInterface i = NetworkInterface.getByInetAddress(mine);
            if (i != null) name = i.getName();
        } catch (SocketException e) {
            Log.w(TAG, "인터페이스를 찾지 못함", e);
        }
        boolean lets = Reach.lets(mine, nets(), name);
        if (!lets) Log.i(TAG, "모바일 데이터나 모르는 네트워크로 온 연결을 받지 않음: " + name);
        return lets;
    }

    @SuppressWarnings("deprecation")   // 지금 붙은 네트워크를 한 번에 묻는 길은 이것뿐이다
    private List<Reach.Net> nets() {
        List<Reach.Net> l = new ArrayList<>();
        for (Network n : networks.getAllNetworks()) {
            NetworkCapabilities can = networks.getNetworkCapabilities(n);
            LinkProperties link = networks.getLinkProperties(n);
            if (can == null || link == null) continue;
            l.add(new Reach.Net(link.getLinkAddresses().stream().map(LinkAddress::getAddress).collect(Collectors.toList()),
                    can.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR), can.hasTransport(NetworkCapabilities.TRANSPORT_VPN)));
        }
        return l;
    }

    @Override public List<String> addresses() {
        List<String> l = new ArrayList<>();
        try {
            List<Reach.Net> nets = nets();
            for (NetworkInterface i : Collections.list(NetworkInterface.getNetworkInterfaces()))
                for (InetAddress a : Collections.list(i.getInetAddresses()))
                    if (a instanceof Inet4Address && !a.isLoopbackAddress() && Reach.lets(a, nets, i.getName())) l.add(a.getHostAddress());
        } catch (SocketException e) {
            Log.w(TAG, "폰의 주소를 읽지 못함", e);
        }
        return l;
    }

    // ================= 네트워크가 바뀔 때 =================

    /**
     * 폰의 네트워크가 바뀔 때마다 우분투의 네트워크를 살피게 한다. 안드로이드는 새 와이파이의 주소가 가상 머신에 준 것과 겹치면 가상 머신의 네트워크를
     * 다른 주소로 다시 만드는데, 우분투는 그것을 모른 채 받은 주소를 한 시간까지 쓴다 (vm/session/net).
     */
    private void followNetworks(Relay relay) {
        HandlerThread t = new HandlerThread("pocketop-net");
        t.start();
        Handler h = new Handler(t.getLooper());
        Runnable look = () -> look(relay);
        networks.registerNetworkCallback(new NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
                new ConnectivityManager.NetworkCallback() {
                    @Override public void onAvailable(Network n) { changed(); }

                    @Override public void onLost(Network n) { changed(); }

                    private void changed() {
                        h.removeCallbacks(look);
                        for (int ms : LOOK_MS) h.postDelayed(look, ms);
                    }
                }, h);
    }

    private static void look(Relay relay) {
        try {
            RelayProcess p = relay.start(new RelayCommand("/run/pocketop/bin/pocketop-net-check").user("root").mergeErrors());
            p.getOutputStream().close();
            if (!p.waitFor(LOOK_S, TimeUnit.SECONDS)) {
                p.destroy();
                Log.w(TAG, "우분투의 네트워크를 살피다 그만둠: " + LOOK_S + "초 안에 끝나지 않음");
                return;
            }
            StringBuilder said = new StringBuilder();
            byte[] b = new byte[1024];
            for (int n; (n = p.getInputStream().read(b)) > 0; ) said.append(new String(b, 0, n, java.nio.charset.StandardCharsets.UTF_8));
            if (said.length() > 0) Log.i(TAG, "우분투의 네트워크: " + said.toString().trim());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            Log.i(TAG, "우분투의 네트워크를 살피지 않음: " + e.getMessage());   // 꺼져 있다
        }
    }
}
