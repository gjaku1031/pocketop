package io.github.gjaku1031.pocketop.pacesetter;

import android.content.SharedPreferences;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.util.Log;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 이 폰의 무선 디버깅 포트 찾기 (#242). 포트는 재부팅·무선 디버깅을 껐다 켜기마다 바뀐다.
 * 게스트 adb(Debian 빌드)는 mDNS 를 빼고 빌드돼 스스로 찾지 못한다. 그래서 앱이 NsdManager 로 adbd 가 알리는 서비스
 * ({@code _adb-tls-connect._tcp}, 페어링 창이 열린 동안만 {@code _adb-tls-pairing._tcp})를 찾는다 (Shizuku 와 같은 길).
 * 같은 와이파이의 다른 폰도 같은 서비스를 알리므로, 풀어 낸 주소가 이 폰의 주소인 것만 쓴다. 접속은 127.0.0.1 로 한다.
 * 뒷 스레드에서만 부른다 (몇 초 막힌다).
 */
final class AdbPorts implements PacesetterFlow.Ports {
    static final String CONNECT = "_adb-tls-connect._tcp", PAIRING = "_adb-tls-pairing._tcp";
    /** 찾기는 첫 서비스가 보인 뒤 이만큼 더 듣고, 아무것도 없으면 DISCOVER_MS 에 끝낸다 */
    private static final long DISCOVER_MS = 4_000, SETTLE_MS = 500, RESOLVE_MS = 2_000;
    private static final String PORT = "port";

    private final NsdManager nsd;
    private final SharedPreferences prefs;

    AdbPorts(NsdManager nsd, SharedPreferences prefs) {
        this.nsd = nsd;
        this.prefs = prefs;
    }

    @Override public int last() { return prefs.getInt(PORT, 0); }

    @Override public void remember(int port) { prefs.edit().putInt(PORT, port).apply(); }

    @Override public List<Integer> discover() { return find(CONNECT); }

    /** 찾은 결과는 바뀔 때만 남긴다 (#456): 걸기·폰 셸·한 번 셸이 각자 AdbPorts 를 만들어도 한 곳에서 견준다 */
    private static final DiscoveryLog LOG = new DiscoveryLog();

    /** 찾기는 프로세스에 하나씩: 안드로이드 14 전의 resolveService 는 앱에서 둘이 같이 부르면 하나가 실패한다 (FAILURE_ALREADY_ACTIVE) */
    private static final Object SEARCH = new Object();

    /** 이 폰이 알리는 type 서비스의 포트들 */
    List<Integer> find(String type) {
        synchronized (SEARCH) { return search(type); }
    }

    @NotShown("찾은 것의 로그 줄")
    private List<Integer> search(String type) {
        List<Integer> ports = new ArrayList<>();
        if (nsd == null) return ports;
        List<String> seen = new ArrayList<>();
        for (NsdServiceInfo s : browse(type)) {
            NsdServiceInfo r = resolve(s);
            if (r == null) continue;
            @SuppressWarnings("deprecation") InetAddress host = r.getHost();   // getHostAddresses 는 34 부터 (minSdk 30)
            boolean own = isOwn(host);
            seen.add(s.getServiceName() + " → " + host + ":" + r.getPort() + (own ? " (이 폰)" : " (다른 기기, 건너뜀)"));
            if (own && !ports.contains(r.getPort())) ports.add(r.getPort());
        }
        String line = LOG.report(type, seen);
        if (line != null) Log.i(MonitorPacesetter.TAG, line);
        return ports;
    }

    private List<NsdServiceInfo> browse(String type) {
        List<NsdServiceInfo> found = new ArrayList<>();
        CountDownLatch first = new CountDownLatch(1), stopped = new CountDownLatch(1);
        NsdManager.DiscoveryListener l = new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String t, int code) {
                Log.w(MonitorPacesetter.TAG, "mDNS 찾기 시작 실패 " + t + " " + code);
                first.countDown();
                stopped.countDown();
            }
            @Override public void onStopDiscoveryFailed(String t, int code) { stopped.countDown(); }
            @Override public void onDiscoveryStarted(String t) { }
            @Override public void onDiscoveryStopped(String t) { stopped.countDown(); }
            @Override public void onServiceFound(NsdServiceInfo s) {
                synchronized (found) { found.add(s); }
                first.countDown();
            }
            @Override public void onServiceLost(NsdServiceInfo s) { }
        };
        nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, l);
        try {
            if (first.await(DISCOVER_MS, TimeUnit.MILLISECONDS)) Thread.sleep(SETTLE_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        try {
            nsd.stopServiceDiscovery(l);
            stopped.await(RESOLVE_MS, TimeUnit.MILLISECONDS);
        } catch (IllegalArgumentException | InterruptedException e) {
            // 시작에 실패한 리스너는 등록돼 있지 않다
        }
        synchronized (found) { return new ArrayList<>(found); }
    }

    /** 한 번에 하나씩 푼다 (34 전의 resolveService 는 동시에 하나만 받는다) */
    @SuppressWarnings("deprecation")
    private NsdServiceInfo resolve(NsdServiceInfo s) {
        AtomicReference<NsdServiceInfo> out = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        nsd.resolveService(s, new NsdManager.ResolveListener() {
            @Override public void onResolveFailed(NsdServiceInfo info, int code) {
                Log.w(MonitorPacesetter.TAG, "mDNS 풀기 실패 " + info.getServiceName() + " " + code);
                done.countDown();
            }
            @Override public void onServiceResolved(NsdServiceInfo info) {
                out.set(info);
                done.countDown();
            }
        });
        try {
            done.await(RESOLVE_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return out.get();
    }

    /** 이 폰의 망 주소인가 (127.0.0.1 로 붙어도 되는 adbd 인가) */
    private static boolean isOwn(InetAddress a) {
        if (a == null) return false;
        if (a.isLoopbackAddress()) return true;
        try {
            return NetworkInterface.getByInetAddress(a) != null;
        } catch (SocketException e) {
            return false;
        }
    }
}
