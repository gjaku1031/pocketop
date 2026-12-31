package io.github.gjaku1031.pocketop.net;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.DnsResolver;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.util.Log;

import io.github.gjaku1031.pocketop.capability.Api;
import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayCalls;
import io.github.gjaku1031.pocketop.vm.VmClient;

import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 폰의 VPN 을 지켜보고 우분투가 밖으로 거는 길을 맞춘다 ({@link Way}). 우리 앱의 기본 네트워크를 보므로, 앱마다 갈리는 VPN 이면 우리 앱에 걸린 대로 된다.
 */
final class AndroidOutgoing implements Outgoing.Phone {
    /** 걸어 둘 빈 연결. 브라우저는 페이지 하나에 이만큼을 한꺼번에 연다 */
    private static final int SPARE = 16;
    /** 앱이 한꺼번에 대신 여는 것. 하나마다 스레드가 둘이다. UDP 의 짝(256)을 넣은 수 */
    private static final int MOST = 768;
    /** 안드로이드의 해석기는 이름 서버마다 5초를 기다린다 */
    private static final int DNS_S = 11;
    private static final long RETRY_MS = 3_000, RETRY_MOST_MS = 30_000;

    private final ConnectivityManager networks;
    private final Relay relay;
    private final Outgoing outgoing = new Outgoing(this);
    private final RelayCalls calls;
    private final Handler h;
    private final Runnable push = this::push;

    // 우리 앱의 기본 네트워크에 대해 들은 것. 셋이 다 와야 길을 정한다. h 의 스레드에서만 만진다
    private NetworkCapabilities can;
    private LinkProperties link;
    private Boolean blocked;

    private boolean answers;
    private Way way;
    private long retry = RETRY_MS;
    /** 우분투가 받아들인 길. 아직 없으면 null */
    private volatile Way told;

    /**
     * 지켜보기 시작한다. 프로세스가 사는 동안 한다.
     *
     * @param app     앱의 Context
     * @param machine 가상 머신
     */
    AndroidOutgoing(Context app, VmClient machine) {
        networks = app.getSystemService(ConnectivityManager.class);
        relay = new Relay(machine::dial);
        calls = new RelayCalls(machine::dial, Map.of(Outgoing.NAME, outgoing), SPARE, MOST, true);
        HandlerThread t = new HandlerThread("pocketop-way", Process.THREAD_PRIORITY_FOREGROUND);
        t.start();
        h = new Handler(t.getLooper());
        machine.listenAnswers(yes -> h.post(() -> answers(yes)));
        networks.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
            // 네트워크가 하나도 없게 되면(onLost) 있던 길을 둔다: 다시 붙을 때 VPN 보다 먼저 나가지 않게
            @Override public void onAvailable(Network n) {
                outgoing.cut();   // TCP 는 안드로이드도 끊지만 UDP 는 남는다
                can = null;
                link = null;
                blocked = null;
            }

            @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities c) {
                can = c;
                // 나머지를 듣고 밑의 네트워크들을 묻는 사이에 바로 나가지 않게 먼저 돌려 둔다
                if (vpn() && (way == null || way.equals(Way.DIRECT))) {
                    way = Way.SOON;
                    again();
                }
                look();
            }

            @Override public void onLinkPropertiesChanged(Network n, LinkProperties l) {
                link = l;
                look();
            }

            @Override public void onBlockedStatusChanged(Network n, boolean b) {
                blocked = b;
                look();
            }
        }, h);
    }

    /** @return 우분투가 지금 쓰는 길. 꺼져 있거나 아직 전하지 못했으면 null */
    Way way() { return told; }

    private void answers(boolean yes) {
        if (yes == answers) return;
        answers = yes;
        told = null;
        if (yes) again();
        else calls.stop();
    }

    private boolean vpn() { return can.hasTransport(NetworkCapabilities.TRANSPORT_VPN); }

    private void look() {
        if (can == null || link == null || blocked == null) return;
        boolean vpn = vpn();
        List<Way.Route> routes = new ArrayList<>();
        if (vpn) {
            add(routes, link, true);
            under(routes);
        }
        way = Way.of(vpn, blocked, routes);
        again();
    }

    /** VPN 밑의 네트워크들 */
    @SuppressWarnings("deprecation")   // 지금 붙은 네트워크를 한 번에 묻는 길은 이것뿐이다
    private void under(List<Way.Route> to) {
        for (Network n : networks.getAllNetworks()) {
            NetworkCapabilities c = networks.getNetworkCapabilities(n);
            LinkProperties l = networks.getLinkProperties(n);
            if (c != null && l != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) add(to, l, false);
        }
    }

    private static void add(List<Way.Route> to, LinkProperties l, boolean vpn) {
        for (RouteInfo r : l.getRoutes())
            if (r.isDefaultRoute() || r.getDestination().getPrefixLength() == 0)
                to.add(new Way.Route(vpn, r.getDestination().getAddress() instanceof Inet6Address, open(r)));
    }

    /** 13 전에는 경로의 종류를 묻는 길이 없다. 막힌 쪽이면 거는 것이 바로 실패하므로 늦어질 뿐이다 */
    private static boolean open(RouteInfo r) {
        return !Api.android13() || r.getType() == RouteInfo.RTN_UNICAST;
    }

    private void again() {
        retry = RETRY_MS;
        h.removeCallbacks(push);
        push();
    }

    /** 길이 바뀌었으면 우분투에 전한다. 되지 않으면 될 때까지: 그동안 우분투는 앞의 길에 있다 */
    private void push() {
        if (!answers || way == null || way.equals(told)) return;
        try {
            relay.outgoing(way.via(), way.v4(), way.v6());
            told = way;
            if (way.byApp()) calls.start();   // 막는 것이 먼저다. 그사이의 연결은 relay 가 5초까지 붙잡아 둔다
            else calls.stop();
            Log.i(PhonePorts.TAG, "우분투가 밖으로 거는 길: " + way);
        } catch (IOException e) {
            told = null;
            Log.w(PhonePorts.TAG, "우분투의 길을 " + way + " 로 바꾸지 못함: " + e.getMessage());
            h.postDelayed(push, retry);
            retry = Math.min(retry * 2, RETRY_MOST_MS);
        }
    }

    // ================= 대신 열기 =================

    @Override public byte[] resolve(byte[] query) throws IOException {
        CompletableFuture<byte[]> got = new CompletableFuture<>();
        CancellationSignal stop = new CancellationSignal();
        DnsResolver.getInstance().rawQuery(null, query, DnsResolver.FLAG_EMPTY, Runnable::run, stop, new DnsResolver.Callback<>() {
            @Override public void onAnswer(byte[] answer, int rcode) { got.complete(answer); }

            @Override public void onError(DnsResolver.DnsException e) { got.completeExceptionally(e); }
        });
        try {
            return got.get(DNS_S, TimeUnit.SECONDS);
        } catch (ExecutionException | TimeoutException e) {
            stop.cancel();
            throw new IOException("no answer", e);
        } catch (InterruptedException e) {
            stop.cancel();
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
    }

    @Override public boolean mine(InetAddress a) throws IOException { return NetworkInterface.getByInetAddress(a) != null; }
}
