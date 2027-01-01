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
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.vm.VmClient;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** {@link PhonePorts} 의 폰 쪽: 우분투의 포트를 듣고, 바깥에 연 동안 알림을 둔다. 뜨면서 알림 채널을 만든다 */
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

    private static PhonePorts ports;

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
        return ports;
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
}
