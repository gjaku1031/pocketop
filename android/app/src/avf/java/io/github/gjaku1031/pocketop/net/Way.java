package io.github.gjaku1031.pocketop.net;

import java.util.List;

/**
 * 우분투가 밖으로 거는 연결의 길. 폰의 VPN 은 가상 머신의 네트워크(테더링)에 걸리지 않으므로, 우리 앱에 VPN 이 걸린 동안은 앱이 대신 연다.
 *
 * @param via {@link #DIRECT}, {@link #APP}, {@link #NONE}
 * @param v4  {@link #APP} 에서 IPv4 로 나갈 수 있다
 * @param v6  {@link #APP} 에서 IPv6 로 나갈 수 있다
 */
record Way(String via, boolean v4, boolean v6) {
    /** 테더링으로 바로. 가장 빠르다 */
    static final Way DIRECT = new Way("direct", false, false);
    /** 아무 데도: 안드로이드가 VPN 없이는 우리 앱을 막는다 ("VPN 외의 연결 차단") */
    static final Way NONE = new Way("none", false, false);
    private static final String APP = "app";

    /** VPN 이 막 켜졌다. 어느 쪽으로 나갈 수 있는지 알기 전: 못 나가는 쪽은 앱이 걸다가 바로 실패한다 */
    static final Way SOON = new Way(APP, true, true);

    /** @return 앱이 대신 여는 길인지 */
    boolean byApp() { return via.equals(APP); }

    /**
     * 네트워크의 기본 경로 하나.
     *
     * @param vpn 우리 앱에 걸린 VPN 의 것. 거짓이면 그 밑의 네트워크
     * @param v6  IPv6 의 것
     * @param ok  나갈 수 있다. 안드로이드는 VPN 이 다루지 않는 쪽(보통 IPv6)을 "닿을 수 없음" 경로로 막는다
     */
    record Route(boolean vpn, boolean v6, boolean ok) { }

    /**
     * 지금의 길.
     *
     * @param vpn     우리 앱의 기본 네트워크가 VPN 이다. 앱마다 갈리는 VPN 에서 우리 앱이 빠졌으면 거짓이다
     * @param blocked 안드로이드가 우리 앱의 네트워크를 막고 있다
     * @param routes  기본 경로들
     * @return 길
     */
    static Way of(boolean vpn, boolean blocked, List<Route> routes) {
        if (blocked) return NONE;
        return vpn ? new Way(APP, open(routes, false), open(routes, true)) : DIRECT;
    }

    /** VPN 이 그 쪽의 기본 경로를 가졌으면 그것이, 일부 주소만 맡는 VPN 이면 밑의 네트워크가 정한다 */
    private static boolean open(List<Route> all, boolean v6) {
        boolean own = all.stream().anyMatch(r -> r.v6 == v6 && r.vpn);
        return all.stream().anyMatch(r -> r.v6 == v6 && r.vpn == own && r.ok);
    }
}
