package io.github.gjaku1031.pocketop.pacesetter;

import android.content.SharedPreferences;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.SystemClock;
import android.util.Log;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongFunction;
import java.util.function.Supplier;

/**
 * 이 폰의 무선 디버깅 포트 찾기. 포트는 재부팅·무선 디버깅을 껐다 켜기마다 바뀌고, 켜진 채로도 바뀐 적이 있다.
 * 게스트 adb(Debian 빌드)는 mDNS 를 빼고 빌드돼 스스로 찾지 못한다. 그래서 앱이 NsdManager 로 adbd 가 알리는 서비스
 * ({@code _adb-tls-connect._tcp}, 페어링 창이 열린 동안만 {@code _adb-tls-pairing._tcp})를 찾는다 (Shizuku 와 같은 길).
 * 같은 와이파이의 다른 폰도 같은 서비스를 알리므로, 풀어 낸 주소가 이 폰의 주소인 것만 쓴다 ({@link ServiceSearch}). 접속은 127.0.0.1 로 한다.
 * 무선 디버깅이 켜져 있어도 이 폰의 알림만 들리지 않을 때가 있다 (안드로이드 13 실기). 그때는 127.0.0.1 을 직접 훑는다 ({@link LocalAdbd}).
 * 뒷 스레드에서만 부른다 (몇 초 막힌다).
 */
final class AdbPorts implements PhoneLink.Ports {
    static final String CONNECT = "_adb-tls-connect._tcp", PAIRING = "_adb-tls-pairing._tcp";
    /** 이 폰의 것이 들릴 때까지 DISCOVER_MS 를 듣는다. FIRST_MS 안에 안 들리면 먼저 훑어 보고 나머지를 듣는다: 알림은 들리면 거의 바로 들린다 */
    static final long DISCOVER_MS = 4_000, FIRST_MS = 1_000;
    private static final long RESOLVE_MS = 2_000;
    private static final String PORT = "port";

    private final NsdManager nsd;
    private final SharedPreferences prefs;

    AdbPorts(NsdManager nsd, SharedPreferences prefs) {
        this.nsd = nsd;
        this.prefs = prefs;
    }

    @Override public int last() { return prefs.getInt(PORT, 0); }

    @Override public void remember(int port) { prefs.edit().putInt(PORT, port).apply(); }

    @Override public boolean answers(int port) { return LocalAdbd.answers(port); }

    @Override public List<Integer> discover() {
        synchronized (SEARCH) {
            int known = last();
            if (known > 0 && answers(known)) return List.of(known);   // 그 사이 다시 열렸다
            List<Integer> found = search(ms -> find(CONNECT, ms), this::scan);
            if (!found.isEmpty()) remember(found.get(0));
            return found;
        }
    }

    /** 잠깐 듣기 → 훑기 → 나머지 듣기. 먼저 나온 것을 쓴다 */
    static List<Integer> search(LongFunction<List<Integer>> listen, Supplier<List<Integer>> scan) {
        List<Integer> found = listen.apply(FIRST_MS);
        if (found.isEmpty()) found = scan.get();
        return found.isEmpty() ? listen.apply(DISCOVER_MS - FIRST_MS) : found;
    }

    /** 찾은 결과는 바뀔 때만 남긴다 */
    private static final DiscoveryLog LOG = new DiscoveryLog();

    /** 찾기는 프로세스에 하나씩: 안드로이드 14 전의 resolveService 는 앱에서 둘이 같이 부르면 하나가 실패한다 (FAILURE_ALREADY_ACTIVE) */
    private static final Object SEARCH = new Object();

    private static final LocalAdbd.Rest REST = new LocalAdbd.Rest();

    /** 사정이 바뀌었다 (무선 디버깅이 켜졌을 수 있다): 쉬던 훑기를 다음에 바로 한다 */
    static void scanAgain() { again = true; }

    /** SEARCH 로 지키지 않는다: 찾는 몇 초 동안 쥐고 있는 것이라 메인 스레드가 기다리면 안 된다 */
    private static volatile boolean again;

    /** 127.0.0.1 훑기. 얼마 전에 훑어 없었으면 쉰다 */
    private List<Integer> scan() {
        if (!again && !REST.over(SystemClock.elapsedRealtime())) return List.of();
        again = false;
        long start = SystemClock.elapsedRealtime();
        LocalAdbd.Range range = LocalAdbd.range();
        List<Integer> found = LocalAdbd.scan(range);
        long end = SystemClock.elapsedRealtime();
        REST.scanned(!found.isEmpty(), end);
        Log.i(MonitorPacesetter.TAG, "127.0.0.1 훑기 " + range.first() + "~" + range.last() + " → " + found + " (" + (end - start) + "ms)");
        return found;
    }

    /** 이 폰이 알리는 type 서비스의 포트 (하나, 없으면 빈 목록). 연결 서비스는 adbd 가 정말 답하는 것만: 알림이 옛 포트일 수 있다 */
    List<Integer> find(String type) { return find(type, DISCOVER_MS); }

    @NotShown("찾은 것의 로그 줄")
    private List<Integer> find(String type, long limitMs) {
        if (nsd == null) return List.of();
        synchronized (SEARCH) {
            List<String> seen = new ArrayList<>();
            ServiceSearch.Result r;
            try (Browser browser = new Browser(type)) {
                r = ServiceSearch.search(browser, limitMs, SystemClock::elapsedRealtime, s -> {
                    boolean own = isOwn(s.host()), live = own && (type.equals(CONNECT) ? answers(s.port()) : OwnPorts.INSTANCE.adbd(s.port()));
                    seen.add(io.github.gjaku1031.pocketop.log.Masked.of(s.name()) + " → " + s.host() + ":" + s.port() + (live ? " (이 폰)" : own ? " (이 폰, 답이 없음)" : s.host() == null ? " (주소를 못 풂)" : " (다른 기기, 건너뜀)"));
                    return live;
                });
            }
            String line = LOG.report(type, seen);
            if (line != null) Log.i(MonitorPacesetter.TAG, line);
            return r.mine() == null ? List.of() : List.of(r.mine().port());
        }
    }

    /** mDNS 듣기 하나. 들린 것을 차례로 풀어 준다 */
    private final class Browser implements ServiceSearch.Source, AutoCloseable {
        /** 듣기를 시작하지 못했다는 표시: 기다리지 않고 끝낸다 */
        private final NsdServiceInfo failed = new NsdServiceInfo();
        private final BlockingQueue<NsdServiceInfo> found = new LinkedBlockingQueue<>();
        private final CountDownLatch stopped = new CountDownLatch(1);
        private final NsdManager.DiscoveryListener listener = new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String t, int code) {
                Log.w(MonitorPacesetter.TAG, "mDNS 찾기 시작 실패 " + t + " " + code);
                found.add(failed);
                stopped.countDown();
            }
            @Override public void onStopDiscoveryFailed(String t, int code) { stopped.countDown(); }
            @Override public void onDiscoveryStarted(String t) { }
            @Override public void onDiscoveryStopped(String t) { stopped.countDown(); }
            @Override public void onServiceFound(NsdServiceInfo s) { found.add(s); }
            @Override public void onServiceLost(NsdServiceInfo s) { }
        };

        Browser(String type) { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener); }

        @Override public ServiceSearch.Service next(long waitMs) {
            try {
                NsdServiceInfo s = found.poll(waitMs, TimeUnit.MILLISECONDS);
                if (s == null || s == failed) return null;
                NsdServiceInfo r = resolve(s);
                @SuppressWarnings("deprecation") InetAddress host = r == null ? null : r.getHost();   // getHostAddresses 는 34 부터 (minSdk 30)
                return new ServiceSearch.Service(s.getServiceName(), host, r == null ? 0 : r.getPort());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }

        @Override public void close() {
            try {
                nsd.stopServiceDiscovery(listener);
                stopped.await(RESOLVE_MS, TimeUnit.MILLISECONDS);
            } catch (IllegalArgumentException e) {
                // 시작에 실패한 리스너는 등록돼 있지 않다
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** 한 번에 하나씩 푼다 (34 전의 resolveService 는 동시에 하나만 받는다) */
    @SuppressWarnings("deprecation")
    private NsdServiceInfo resolve(NsdServiceInfo s) {
        AtomicReference<NsdServiceInfo> out = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        nsd.resolveService(s, new NsdManager.ResolveListener() {
            @Override public void onResolveFailed(NsdServiceInfo info, int code) {
                Log.w(MonitorPacesetter.TAG, "mDNS 풀기 실패 " + io.github.gjaku1031.pocketop.log.Masked.of(info.getServiceName()) + " " + code);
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
