package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 스트림이 갈 망 고르기를 주소 표로 본다 (#64: VPN 앱이 켜져 있어도 같은 집의 PC 에는 와이파이로) */
class StreamLansTest {
    private static final String HOME_PC = "192.0.2.10", OFFICE_PC = "198.51.100.20", TUNNEL_PC = "100." + "101.102.103";

    private static InetAddress ip(String literal) {
        try { return InetAddress.getByName(literal); }
        catch (UnknownHostException e) { throw new IllegalArgumentException(e); }
    }

    private static StreamRoute.Prefix prefix(String literal, int length) { return new StreamRoute.Prefix(ip(literal).getAddress(), length); }

    /** 망 이름 → 바로 닿는 주소 묶음. 활성 망은 따로 */
    private final Map<String, List<StreamRoute.Prefix>> table = new HashMap<>();
    private final List<String> lans = new ArrayList<>();
    private String active;
    private final StreamLans<String> pick = new StreamLans<>(new StreamLans.Port<>() {
        @Override public List<String> lans() { return lans; }
        @Override public String active() { return active; }
        @Override public List<StreamRoute.Prefix> onLink(String n) { return table.getOrDefault(n, List.of()); }
        @Override public List<InetAddress> resolve(String address) { return address.equals("pc.example.com") ? List.of(ip(HOME_PC)) : List.of(ip(address)); }
    });

    private void lan(String name, StreamRoute.Prefix... onLink) {
        lans.add(name);
        table.put(name, List.of(onLink));
    }

    private static StreamPc.Endpoint to(String address) { return StreamPc.Endpoint.parse(address); }

    @Test void 와이파이가_활성_망이면_묶을_망이_없다() {
        lan("wifi", prefix("192.0.2.0", 24));
        active = "wifi";
        assertEquals(List.of(), pick.aside());
        assertTrue(pick.route(HOME_PC, false).local);
    }

    @Test void VPN_이_활성_망이면_와이파이에_묶는다() {
        lan("wifi", prefix("192.0.2.0", 24));
        active = "vpn";   // VPN 망은 lans 에 없다
        assertEquals(List.of("wifi"), pick.aside());
        assertEquals("wifi", pick.lanFor(to(HOME_PC), pick.aside()));
        assertTrue(pick.route(HOME_PC, false).local, "VPN 이 켜져 있어도 집 PC 는 같은 망");
        assertFalse(pick.route(TUNNEL_PC, false).local);
    }

    @Test void 바로_닿는_망을_고르고_없으면_처음_것() {
        lan("wifi", prefix("192.0.2.0", 24));
        lan("ethernet", prefix("198.51.100.0", 24));
        active = "vpn";
        assertEquals("ethernet", pick.lanFor(to(OFFICE_PC), pick.aside()));
        assertEquals("wifi", pick.lanFor(to("203.0.113.5"), pick.aside()), "공유기 너머의 다른 사설 대역");
    }

    @Test void 이름은_풀어서_본다() {
        lan("wifi", prefix("192.0.2.0", 24));
        active = "wifi";
        assertTrue(pick.route("pc.example.com", false).local);
    }

    @Test void 와이파이로_PC_가_없었으면_같은_대역이어도_원격() {
        lan("wifi", prefix("192.0.2.0", 24));
        active = "vpn";
        assertFalse(pick.route(HOME_PC, true).local, "카페 와이파이와 회사 망의 대역이 같은 때");
    }

    @Test void 와이파이가_없으면_모두_원격() {
        active = "lte";
        assertEquals(List.of(), pick.aside());
        assertFalse(pick.route(HOME_PC, false).local);
    }
}
