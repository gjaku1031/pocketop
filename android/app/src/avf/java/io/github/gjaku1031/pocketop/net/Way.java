package io.github.gjaku1031.pocketop.net;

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
    /** 아무 데도: 안드로이드가 우리 앱을 막고 있다. "VPN 외의 연결 차단" 이거나, 드물게 데이터 절약 모드. 둘을 가를 길이 앱에는 없다 */
    static final Way NONE = new Way("none", false, false);
    private static final String APP = "app";

    /** VPN 이 막 켜졌다. 어느 쪽으로 나갈 수 있는지 알기 전이다. 곧 진짜 길로 바뀐다 */
    static final Way SOON = new Way(APP, true, true);

    /** @return 앱이 대신 여는 길인지 */
    boolean byApp() { return via.equals(APP); }

    /**
     * 지금의 길.
     *
     * @param vpn     우리 앱의 기본 네트워크가 VPN 이다. 앱마다 갈리는 VPN 에서 우리 앱이 빠졌으면 거짓이다
     * @param blocked 안드로이드가 우리 앱의 네트워크를 막고 있다
     * @param v4      우리 앱의 소켓이 IPv4 로 나갈 길이 있다
     * @param v6      우리 앱의 소켓이 IPv6 로 나갈 길이 있다
     * @return 길
     */
    static Way of(boolean vpn, boolean blocked, boolean v4, boolean v6) {
        if (blocked) return NONE;
        return vpn ? new Way(APP, v4, v6) : DIRECT;
    }
}
