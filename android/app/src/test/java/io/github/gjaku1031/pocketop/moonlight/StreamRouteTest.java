package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

/** 스트림 PC 주소로 같은 망(LOCAL)·원격(REMOTE)과 패킷 크기를 정한다 (#84 리뷰: VPN 이 켜져 있어도 집 PC 는 LOCAL) */
class StreamRouteTest {
    /** 숫자 주소만 넘긴다 (이름 풀이 없음) */
    private static InetAddress ip(String literal) {
        try { return InetAddress.getByName(literal); }
        catch (UnknownHostException e) { throw new IllegalArgumentException(e); }
    }

    private static StreamRoute.Prefix prefix(String literal, int length) {
        return new StreamRoute.Prefix(ip(literal).getAddress(), length);
    }

    private final List<StreamRoute.Prefix> homeWifi = List.of(prefix("192.0.2.0", 24), prefix("fe80::", 64));

    @Test
    void 와이파이와_같은_망의_PC_는_LOCAL_이고_큰_패킷을_쓴다() {
        StreamRoute r = StreamRoute.decide(List.of(ip("192.0.2.10")), homeWifi);

        assertTrue(r.local);
        assertEquals(1392, r.packetSize);
        assertTrue(r.toString().startsWith("LOCAL 패킷 1392"), r.toString());
    }

    @Test
    void VPN_너머의_PC_는_어느_VPN_이든_REMOTE_이고_작은_패킷을_쓴다() {
        // tailnet 대역을 따로 보지 않는다 (#229): 와이파이에서 바로 닿지 않으면 원격
        StreamRoute v4 = StreamRoute.decide(List.of(ip("100." + "101.102.103")), homeWifi);
        assertFalse(v4.local);
        assertEquals(1024, v4.packetSize);
        assertTrue(v4.why.contains("와이파이 밖"), v4.why);

        StreamRoute v6 = StreamRoute.decide(List.of(ip("fd7a:115c:a1e0:" + ":1234")), homeWifi);
        assertFalse(v6.local);
        assertEquals(1024, v6.packetSize);
    }

    @Test
    void 와이파이_밖의_다른_주소는_REMOTE_다() {
        StreamRoute r = StreamRoute.decide(List.of(ip("198.51.100.10")), homeWifi);

        assertFalse(r.local, "옆 서브넷은 라우터 너머");
        assertEquals(1024, r.packetSize);
    }

    @Test
    void 와이파이가_없으면_집_주소라도_REMOTE_다() {
        assertFalse(StreamRoute.decide(List.of(ip("192.0.2.10")), List.of()).local);
    }

    @Test
    void 주소를_풀지_못했으면_REMOTE_다() {
        StreamRoute r = StreamRoute.decide(List.of(), homeWifi);

        assertFalse(r.local);
        assertTrue(r.why.contains("풀지 못함"), r.why);
    }

    @Test
    void 이름이_여러_주소로_풀리면_같은_망_주소가_하나라도_있을_때_LOCAL_이다() {
        StreamRoute r = StreamRoute.decide(List.of(ip("100." + "101.102.103"), ip("192.0.2.10")), homeWifi);

        assertTrue(r.local);
    }

    @Test
    void 묶음은_비트_단위로_맞춰_본다() {
        StreamRoute.Prefix p = prefix("10." + "0.4.0", 22);

        assertTrue(p.contains(ip("10." + "0.7.255")));
        assertFalse(p.contains(ip("10." + "0.8.0")));
        assertFalse(p.contains(ip("fe80:" + ":1")), "주소 종류가 다르면 아니다");
    }
}
