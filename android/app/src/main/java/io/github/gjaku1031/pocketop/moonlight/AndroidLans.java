package io.github.gjaku1031.pocketop.moonlight;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.IpPrefix;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.OsConstants;

import io.github.gjaku1031.pocketop.capability.Api;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 스트림이 보는 안드로이드의 망: 붙은 와이파이·유선 망, 바로 닿는 주소 묶음, 두드려 보기, VPN 을 지나는지
 * ({@link AndroidStreamEngine} 에서 떼어 냄, #187). 고르는 판단은 {@link StreamLans} 에 있다
 */
@NotShown("로그에만 나가는 글")
final class AndroidLans implements StreamLans.Port<Network> {
    /** 스트림 기록 ({@link AndroidStreamEngine} 의 것: 이름을 가린다) */
    interface Log {
        void info(String line);
        /** @param e 없으면 null */
        void warn(String line, Throwable e);
    }

    private final Context app;
    private final Log log;

    AndroidLans(Context app, Log log) {
        this.app = app;
        this.log = log;
    }

    /**
     * 가까운 주소를 두드려 보는 시간 (ms). 같은 집의 PC 는 수 ms 에 답하고, 와이파이가 쉬는 0.2초(F-36)와 겹쳐도 이 안에 든다.
     * 밖에서는 이만큼 기다리고 다음 길로 간다: 묶은 길(#64)이 더하는 기다림도 사설 주소마다 많아야 이만큼이고, VPN 이 막으면 바로 돌아온다
     */
    private static final int KNOCK_TIMEOUT_MS = 400;

    enum Knock {
        ANSWERED, SILENT,
        /** 소켓을 망에 묶지 못했다: 우회를 허락하지 않는 VPN 이 켜져 있다 (netd 가 EPERM 을 준다) */
        DENIED
    }

    /** 그 주소의 HTTP 포트가 TCP 로 답하는가 (일꾼 스레드). bound 가 있으면 그 망에 묶은 소켓으로 */
    Knock knock(StreamPc.Endpoint e, Network bound) {
        long t0 = SystemClock.uptimeMillis();
        try (Socket s = new Socket()) {
            if (bound != null) bound.bindSocket(s);
            s.connect(new InetSocketAddress(e.address, e.port), KNOCK_TIMEOUT_MS);
            return Knock.ANSWERED;
        } catch (IOException | RuntimeException ex) {
            if (bound != null && ex.getCause() instanceof ErrnoException errno && errno.errno == OsConstants.EPERM) return Knock.DENIED;
            log.info("PC 주소 " + e.spec() + (bound != null ? " (와이파이에 묶음)" : "") + " 는 답이 없다 ("
                    + (SystemClock.uptimeMillis() - t0) + "ms): 다음 길로");
            return Knock.SILENT;
        }
    }

    @Override public List<InetAddress> resolve(String address) {
        try {
            return Arrays.asList(InetAddress.getAllByName(address));
        } catch (UnknownHostException e) {
            log.warn("PC 주소를 풀지 못함: " + address, null);
            return new ArrayList<>();
        }
    }

    @Override public List<StreamRoute.Prefix> onLink(Network n) {
        List<StreamRoute.Prefix> out = new ArrayList<>();
        try {
            LinkProperties lp = app.getSystemService(ConnectivityManager.class).getLinkProperties(n);
            if (lp == null) return out;
            for (RouteInfo r : lp.getRoutes()) {
                if (r.hasGateway()) continue;
                if (Api.android13() && r.getType() != RouteInfo.RTN_UNICAST) continue;
                IpPrefix dest = r.getDestination();
                if (dest.getPrefixLength() == 0) continue;   // 기본 경로는 "같은 망" 이 아니다
                out.add(new StreamRoute.Prefix(dest.getAddress().getAddress(), dest.getPrefixLength()));
            }
        } catch (RuntimeException e) {
            log.warn("망 정보를 읽지 못함", e);
        }
        return out;
    }

    @Override public List<Network> lans() {
        List<Network> out = new ArrayList<>();
        try {
            ConnectivityManager cm = app.getSystemService(ConnectivityManager.class);
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(n);
                if (caps == null || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) out.add(n);
            }
        } catch (RuntimeException e) {
            log.warn("망 정보를 읽지 못함", e);
        }
        return out;
    }

    @Override public Network active() {
        try {
            return app.getSystemService(ConnectivityManager.class).getActiveNetwork();
        } catch (RuntimeException e) {
            log.warn("망 정보를 읽지 못함", e);
            return null;
        }
    }

    @NotShown("로그")
    String vpnLine(boolean through) {
        return !vpnOn() ? "VPN 꺼짐" : through ? "VPN 을 지남" : "VPN 은 켜져 있고 이 스트림은 지나지 않음";
    }

    /** 이 앱이 VPN 을 쓰고 있는지 (VPN 앱이 이 앱을 빼 두었으면 아니다) */
    private boolean vpnOn() {
        try {
            ConnectivityManager cm = app.getSystemService(ConnectivityManager.class);
            NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
            return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        } catch (RuntimeException e) {
            log.warn("VPN 이 켜졌는지 보지 못함", e);
            return false;
        }
    }

    // 안드로이드 12 부터는 NetworkCapabilities 로도 주지만 11 에서는 이것뿐이다. 세기·속도·채널은 ACCESS_WIFI_STATE 만 있으면 위치 권한 없이 나온다
    @NotShown("로그")
    @SuppressWarnings("deprecation")
    String wifiLine() {
        try {
            WifiInfo w = app.getSystemService(WifiManager.class).getConnectionInfo();
            return BadSpell.wifi(w.getRssi(), w.getTxLinkSpeedMbps(), w.getRxLinkSpeedMbps(), w.getFrequency());
        } catch (RuntimeException e) {
            log.warn("와이파이 세기를 읽지 못함", e);
            return "와이파이 모름";
        }
    }

    /**
     * 묶지 않은 소켓이 그 주소로 갈 때 VPN 을 지나는지: UDP 소켓을 연결해(패킷은 나가지 않는다) 안드로이드가 고른 내 주소가 VPN 망의 것인지 본다.
     * VPN 이 그 대역을 빼 두었으면 와이파이의 주소가 나온다 (일꾼 스레드)
     */
    boolean throughVpn(StreamPc.Endpoint e) {
        try (DatagramSocket s = new DatagramSocket()) {
            s.connect(new InetSocketAddress(e.address, e.port));
            InetAddress mine = s.getLocalAddress();
            ConnectivityManager cm = app.getSystemService(ConnectivityManager.class);
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(n);
                LinkProperties lp = cm.getLinkProperties(n);
                if (caps == null || lp == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
                for (LinkAddress a : lp.getLinkAddresses()) if (a.getAddress().equals(mine)) return true;
            }
        } catch (IOException | RuntimeException ex) {
            log.warn("VPN 을 지나는지 보지 못함", ex);
        }
        return false;
    }
}
