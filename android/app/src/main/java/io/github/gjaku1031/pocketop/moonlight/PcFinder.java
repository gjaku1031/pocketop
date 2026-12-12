package io.github.gjaku1031.pocketop.moonlight;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 같은 망의 스트림 PC 찾기 (#229, #88 흡수): Apollo·Sunshine 이 mDNS 로 알리는 {@code _nvstream._tcp} 를 찾아 주소·포트를 푼다.
 * 찾은 것은 페어링 후보일 뿐이다 (페어링은 {@link MoonlightStream#pair}). VPN·다른 망의 PC 는 보이지 않으니 직접 추가한다.
 * NsdManager 는 안드로이드 13 까지 한 번에 하나만 풀어 줘서 줄을 세운다. 메인 스레드에서 부르고 결과도 메인 스레드로.
 */
public final class PcFinder {
    private static final String TAG = "DeckMoonlight";
    private static final String TYPE = "_nvstream._tcp.";

    /** 찾은 PC 하나 */
    public static final class Found {
        public final String name, address;
        public final int port;

        Found(String name, String address, int port) { this.name = name; this.address = address; this.port = port; }

        /** 페어링에 넘길 글 ("주소" 또는 "주소:포트") */
        public String spec() {
            String a = address.contains(":") ? "[" + address + "]" : address;
            return port == StreamPc.DEFAULT_HTTP_PORT ? address : a + ":" + port;
        }
    }

    private final NsdManager nsd;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Found> found = new LinkedHashMap<>();
    private final Deque<NsdServiceInfo> toResolve = new ArrayDeque<>();
    private boolean resolving;
    private NsdManager.DiscoveryListener discovery;
    private Consumer<List<Found>> listener;

    public PcFinder(Context c) { nsd = c.getSystemService(NsdManager.class); }

    public List<Found> found() { return new ArrayList<>(found.values()); }

    public boolean running() { return discovery != null; }

    /** 찾기 시작 (이미 하고 있으면 그대로). 찾을 때마다 l 이 불린다 */
    public void start(Consumer<List<Found>> l) {
        listener = l;
        if (discovery != null || nsd == null) return;
        found.clear();
        discovery = new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String t, int code) { Log.w(TAG, "PC 찾기 시작 실패 " + code); main.post(() -> discovery = null); }
            @Override public void onStopDiscoveryFailed(String t, int code) { }
            @Override public void onDiscoveryStarted(String t) { Log.i(TAG, "PC 찾기 시작"); }
            @Override public void onDiscoveryStopped(String t) { }
            @Override public void onServiceFound(NsdServiceInfo s) { main.post(() -> { toResolve.add(s); next(); }); }
            @Override public void onServiceLost(NsdServiceInfo s) {
                main.post(() -> { if (found.remove(s.getServiceName()) != null) tell(); });
            }
        };
        try {
            nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, discovery);
        } catch (RuntimeException e) {
            Log.w(TAG, "PC 찾기 실패", e);
            discovery = null;
        }
    }

    public void stop() {
        listener = null;
        toResolve.clear();
        if (discovery == null) return;
        try { nsd.stopServiceDiscovery(discovery); } catch (RuntimeException ignored) { }
        discovery = null;
    }

    @SuppressWarnings("deprecation")   // resolveService: 안드로이드 14 의 새 API 는 13 이하에 없다
    private void next() {
        if (resolving || toResolve.isEmpty() || discovery == null) return;
        resolving = true;
        NsdServiceInfo s = toResolve.poll();
        nsd.resolveService(s, new NsdManager.ResolveListener() {
            @Override public void onResolveFailed(NsdServiceInfo info, int code) {
                main.post(() -> { resolving = false; next(); });
            }
            @Override public void onServiceResolved(NsdServiceInfo info) {
                main.post(() -> {
                    resolving = false;
                    if (info.getHost() != null && discovery != null) {
                        found.put(info.getServiceName(), new Found(info.getServiceName(), info.getHost().getHostAddress(), info.getPort()));
                        tell();
                    }
                    next();
                });
            }
        });
    }

    private void tell() { if (listener != null) listener.accept(found()); }
}
