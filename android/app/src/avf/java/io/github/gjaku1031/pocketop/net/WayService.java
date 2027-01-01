package io.github.gjaku1031.pocketop.net;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Binder;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayCommand;
import io.github.gjaku1031.pocketop.relay.RelayProcess;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.vm.VmClient;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/**
 * 우분투가 밖으로 나가게 해 주는 쪽. 우분투는 켜질 때 막혀 있다가 여기서 길을 알려 주어야 나간다 ({@link AndroidOutgoing}).
 * <p>
 * 가상 머신을 쥔 {@code :vm} 이 켜져 있는 동안 묶어 둔다 ({@code vm/WayHold}). 그래서 무엇이 가상 머신을 켰든, 앱의 서비스({@code PocketopService})가
 * 아직 뜨지 않았거나 이 프로세스가 죽었어도 안드로이드가 다시 띄운다. <b>여기서는 알림 채널을 만들지 않는다</b>: 설치 가이드가 까닭을 보이기 전에도 돈다.
 */
public final class WayService extends Service {
    /** 네트워크가 바뀐 뒤 우분투의 것을 살피는 때 (ms). 안드로이드가 가상 머신의 네트워크를 새로 만드는 데 몇 초가 걸릴 수 있다 */
    private static final int[] LOOK_MS = {3_000, 20_000};
    /** 살피기의 한도 (초). 넘으면 우분투가 답하지 않는 것이라 다음 번에 다시 본다 */
    private static final int LOOK_S = 60;

    /** 프로세스가 사는 동안 하나다. 서비스는 가상 머신을 끄고 켤 때마다 새로 생긴다 */
    private static AndroidOutgoing outgoing;

    private final Binder binder = new Binder();

    @Override public void onCreate() {
        super.onCreate();
        start(getApplicationContext());
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    private static synchronized void start(Context app) {
        if (outgoing != null) return;
        VmClient machine = new VmClient(app);   // 이 프로세스가 사는 동안 쥔다
        outgoing = new AndroidOutgoing(app, machine);
        followNetworks(app.getSystemService(ConnectivityManager.class), new Relay(machine::dial));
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

    /**
     * 폰의 네트워크가 바뀔 때마다 우분투의 네트워크를 살피게 한다. 안드로이드는 새 와이파이의 주소가 가상 머신에 준 것과 겹치면 가상 머신의 네트워크를
     * 다른 주소로 다시 만드는데, 우분투는 그것을 모른 채 받은 주소를 한 시간까지 쓴다 (vm/session/net).
     */
    private static void followNetworks(ConnectivityManager networks, Relay relay) {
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
                Log.w(PhonePorts.TAG, "우분투의 네트워크를 살피다 그만둠: " + LOOK_S + "초 안에 끝나지 않음");
                return;
            }
            StringBuilder said = new StringBuilder();
            byte[] b = new byte[1024];
            for (int n; (n = p.getInputStream().read(b)) > 0; ) said.append(new String(b, 0, n, java.nio.charset.StandardCharsets.UTF_8));
            if (said.length() > 0) Log.i(PhonePorts.TAG, "우분투의 네트워크: " + said.toString().trim());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            Log.i(PhonePorts.TAG, "우분투의 네트워크를 살피지 않음: " + e.getMessage());   // 꺼져 있다
        }
    }
}
