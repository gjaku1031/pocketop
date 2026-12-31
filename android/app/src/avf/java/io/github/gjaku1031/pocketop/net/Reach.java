package io.github.gjaku1031.pocketop.net;

import java.net.InetAddress;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 밖에서 온 연결을 받을지. 연결이 닿은 폰의 주소가 어느 네트워크의 것인지로 정한다: 와이파이, 유선, VPN, 핫스팟이면 받고 모바일 데이터나
 * 모르는 것이면 받지 않는다. 모바일 데이터의 IPv6 주소는 인터넷의 누구나 닿을 수 있다.
 */
final class Reach {
    /** 안드로이드가 네트워크로 알려 주지 않는 것들의 인터페이스 이름: 폰이 켠 핫스팟과 USB·블루투스 테더링, 우리 앱을 뺀 VPN */
    private static final Pattern OWN = Pattern.compile("(swlan|wlan|ap|softap|rndis|ncm|usb|eth|tun)\\d+|bt-pan");

    /**
     * 폰의 네트워크 하나.
     *
     * @param addresses 이 네트워크에서 폰의 주소들
     * @param cellular  모바일 데이터를 쓴다
     * @param vpn       VPN 이다. 모바일 데이터 위에서 도는 VPN 은 둘 다 참이다
     */
    record Net(List<InetAddress> addresses, boolean cellular, boolean vpn) { }

    private Reach() { }

    /**
     * 이 주소로 온 연결을 받을지.
     *
     * @param mine 연결이 닿은 폰의 주소
     * @param nets 지금 붙은 네트워크들
     * @param name 그 주소가 있는 인터페이스의 이름. 모르면 null
     * @return 받으면 true
     */
    static boolean lets(InetAddress mine, List<Net> nets, String name) {
        if (mine.isLoopbackAddress()) return true;
        for (Net n : nets) if (n.addresses.contains(mine)) return n.vpn || !n.cellular;
        return name != null && OWN.matcher(name).matches();
    }
}
