package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 스트림 PC 로 가는 길의 차례 (#64: VPN 앱이 켜져 있어도 같은 집의 PC 에는 와이파이로 바로) */
class StreamWayTest {
    private static final String HOME = "192.168." + "0.10", TUNNEL = "100." + "101.102.103";

    private static List<String> ways(boolean aside, String... specs) {
        List<StreamPc.Endpoint> routes = new ArrayList<>();
        for (String s : specs) routes.add(StreamPc.Endpoint.parse(s));
        List<String> out = new ArrayList<>();
        for (StreamWay w : StreamWay.of(routes, aside)) out.add((w.direct ? "묶음 " : "그대로 ") + w.to.spec());
        return out;
    }

    @Test
    void VPN_이_켜져_있으면_사설_주소는_와이파이에_묶은_길을_먼저_본다() {
        assertEquals(List.of("묶음 " + HOME, "그대로 " + HOME), ways(true, HOME));
    }

    @Test
    void 와이파이가_앱이_쓰는_망이면_전과_같다() {
        assertEquals(List.of("그대로 " + HOME, "그대로 " + TUNNEL), ways(false, HOME, TUNNEL));
    }

    @Test
    void VPN_주소와_이름은_묶지_않는다() {
        assertEquals(List.of("그대로 " + TUNNEL, "그대로 pc.example.com"), ways(true, TUNNEL, "pc.example.com"));
    }

    @Test
    void 마지막은_늘_원래_길이다() {
        // 마지막 길은 두드리지 않고 간다: 묶은 길이 마지막이면 회사 VPN 너머의 PC 에 붙지 못한다
        assertEquals(List.of("묶음 " + HOME, "그대로 " + HOME, "그대로 " + TUNNEL), ways(true, HOME, TUNNEL));
    }
}
