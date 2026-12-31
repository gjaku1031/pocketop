package io.github.gjaku1031.pocketop.net;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 폰의 VPN 에 따른 우분투의 길. 폰에서 보이는 모양은 안드로이드의 VPN 이 만드는 경로를 옮긴 것이다 */
class WayTest {
    private static Way.Route vpn(boolean v6, boolean ok) { return new Way.Route(true, v6, ok); }

    private static Way.Route under(boolean v6) { return new Way.Route(false, v6, true); }

    private static Way app(boolean v4, boolean v6) { return new Way("app", v4, v6); }

    @Test void VPN_이_없거나_우리_앱이_빠져_있으면_바로_나간다() { assertEquals(Way.DIRECT, Way.of(false, false, List.of(under(false)))); }

    @Test void 안드로이드가_VPN_없는_연결을_막으면_아무_데도_나가지_않는다() {
        assertEquals(Way.NONE, Way.of(false, true, List.of()));
        assertEquals(Way.NONE, Way.of(true, true, List.of(vpn(false, true))));
    }

    @Test void 모두_맡는_VPN_은_그_VPN_의_경로가_정한다() {
        assertEquals(app(true, false), Way.of(true, false, List.of(vpn(false, true), vpn(true, false), under(false), under(true))), "IPv6 를 막는 VPN");
        assertEquals(app(true, true), Way.of(true, false, List.of(vpn(false, true), vpn(true, true), under(false))));
    }

    @Test void 일부_주소만_맡는_VPN_이면_나머지는_밑의_네트워크로_간다() {
        assertEquals(app(true, true), Way.of(true, false, List.of(under(false), under(true))));
        assertEquals(app(true, false), Way.of(true, false, List.of(under(false), vpn(true, false), under(true))));
        assertEquals(app(false, true), Way.of(true, false, List.of(under(true))), "모바일이 IPv6 뿐이다");
    }
}
