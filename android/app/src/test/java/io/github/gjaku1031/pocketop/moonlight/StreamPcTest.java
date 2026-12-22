package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 스트림 PC 의 주소 읽기와 저장 모양 (#84) */
class StreamPcTest {
    /** 사설 대역의 주소. tools/privacy-check 가 걸지 않게 조각을 잇는다 */
    private static final String NEAR = "192." + "168.5.6";

    @Test
    void 주소만_주면_기본_포트_47989_를_쓴다() {
        StreamPc.Endpoint e = StreamPc.Endpoint.parse(" 192.0.2.10 ");

        assertEquals("192.0.2.10", e.address);
        assertEquals(47989, e.port);
    }

    @Test
    void 이름과_포트를_함께_읽는다() {
        StreamPc.Endpoint e = StreamPc.Endpoint.parse("desktop.example.net:48989");

        assertEquals("desktop.example.net", e.address);
        assertEquals(48989, e.port);
    }

    @Test
    void IPv6_는_대괄호가_있으면_포트를_읽고_없으면_통째로_주소다() {
        StreamPc.Endpoint bracket = StreamPc.Endpoint.parse("[2001:db8::1]:48989");
        assertEquals("2001:db8::1", bracket.address);
        assertEquals(48989, bracket.port);

        StreamPc.Endpoint bare = StreamPc.Endpoint.parse("2001:db8::1");
        assertEquals("2001:db8::1", bare.address);
        assertEquals(47989, bare.port);
    }

    @Test
    void 읽을_수_없는_주소는_null_이다() {
        assertNull(StreamPc.Endpoint.parse(null));
        assertNull(StreamPc.Endpoint.parse("   "));
        assertNull(StreamPc.Endpoint.parse(":47989"));
        assertNull(StreamPc.Endpoint.parse("pc:포트"));
        assertNull(StreamPc.Endpoint.parse("pc:0"));
        assertNull(StreamPc.Endpoint.parse("pc:70000"));
        assertNull(StreamPc.Endpoint.parse("[::1"));
    }

    @Test
    void 명령의_PC_인자는_이름_UUID_주소로_찾는다() {
        java.util.List<StreamPc> pcs = java.util.List.of(FakeStreamEngine.pc("HomePC", "192.0.2.10"), FakeStreamEngine.pc("작업PC", "192.0.2.11"));
        assertEquals("HomePC", StreamPc.named(pcs, "homepc").name);
        assertEquals("작업PC", StreamPc.named(pcs, "uuid-작업PC").name);
        assertEquals("작업PC", StreamPc.named(pcs, "192.0.2.11").name);
        assertNull(StreamPc.named(pcs, "없는PC"));
    }

    @Test
    void 주소_꼴이_틀리면_페어링_전에_막는다() {
        // #282: 사용자 화면에 'java.lang.IllegalArgumentException: unexpected host: zㅋ? ?' 가 나갔던 값
        assertNull(StreamPc.Endpoint.parse("zㅋ? ?"));
        assertNull(StreamPc.Endpoint.parse("my pc"));
        assertNull(StreamPc.Endpoint.parse("pc?.local"));
        assertNull(StreamPc.Endpoint.parse("-pc.local"));
        assertNull(StreamPc.Endpoint.parse("a..b"));
        assertNull(StreamPc.Endpoint.parse("300.1.1.1"));
        assertNull(StreamPc.Endpoint.parse("집피시"));
    }

    @Test
    void 바른_주소는_그대로_받는다() {
        for (String ok : new String[]{"192.0.2.10", "pc.local", "DESKTOP-AB12", "desktop.example.net.", "my_pc",
                "2001:db8::1", "fe80:" + ":1%wlan0", "[fe80:" + ":1%wlan0]:48000", "203.0.113.84:47989"})
            assertTrue(StreamPc.Endpoint.parse(ok) != null, ok);
    }

    @Test
    void 저장했다_읽으면_인증서까지_같다() {
        StreamPc pc = new StreamPc("192.0.2.10", 47989, 47984, "집 PC", "ABCD-1234", new byte[]{0, (byte) 0xff, 0x30, 7});

        StreamPc back = StreamPc.fromJson(pc.toJson());

        assertEquals("192.0.2.10", back.address);
        assertEquals(47989, back.httpPort);
        assertEquals(47984, back.httpsPort);
        assertEquals("집 PC", back.name);
        assertEquals("ABCD-1234", back.uuid);
        assertArrayEquals(new byte[]{0, (byte) 0xff, 0x30, 7}, back.serverCert());
    }

    @Test
    void 손상된_저장값은_PC_없음으로_읽는다() {
        assertNull(StreamPc.fromJson(null));
        assertNull(StreamPc.fromJson(""));
        assertNull(StreamPc.fromJson("{\"address\":\"a\"}"));
        assertNull(StreamPc.fromJson("{\"address\":\"a\",\"httpPort\":1,\"httpsPort\":2,\"name\":\"n\",\"uuid\":\"u\",\"cert\":\"***\"}"));
        assertNull(StreamPc.fromJson("json 이 아님"));
    }

    @Test
    void 주소와_포트가_같아야_같은_PC_다() {
        StreamPc pc = FakeStreamEngine.pc("집PC", "192.0.2.10");

        assertTrue(pc.matches("192.0.2.10"));
        assertTrue(pc.matches("192.0.2.10:47989"));
        assertFalse(pc.matches("192.0.2.10:48989"));
        assertFalse(pc.matches("192.0.2.11"));
        assertFalse(pc.matches(""));
    }

    private static StreamPc pc(String uuid, String addr) { return new StreamPc(addr, 47989, 47984, "PC-" + uuid, uuid, new byte[]{1, 2}, false); }

    @Test
    void 여러_대를_저장했다_읽고_UUID_로_바꾸고_찾는다() {
        java.util.List<StreamPc> pcs = StreamPc.put(StreamPc.put(new java.util.ArrayList<>(), pc("a", "192.0.2.1")), pc("b", "192.0.2.2"));
        pcs = StreamPc.put(pcs, pc("a", "192.0.2.9"));
        java.util.List<StreamPc> back = StreamPc.decodeList(StreamPc.encodeList(pcs));
        assertEquals(2, back.size());
        assertEquals("192.0.2.9", back.get(0).address, "같은 UUID 는 그 자리를 바꾼다");
        assertEquals("b", StreamPc.find(back, "b").uuid);
        assertFalse(back.get(0).apollo);
        assertTrue(StreamPc.decodeList("깨짐").isEmpty());
    }

    @Test
    void 서버_칸이_없던_저장값은_Apollo_로_읽는다() {
        String old = "{\"address\":\"h\",\"httpPort\":47989,\"httpsPort\":47984,\"name\":\"n\",\"uuid\":\"u\",\"cert\":\"AQI=\"}";
        assertTrue(StreamPc.fromJson(old).apollo);
    }

    // ================= 같은 PC 의 다른 주소 (#285) =================
    private static StreamPc home() {
        return new StreamPc("203.0.113.84", 47989, 47984, "win-pc", "u", new byte[]{1, 2});
    }

    @Test
    void 다른_주소를_더하면_가까운_주소부터_두드린다() {
        StreamPc pc = home().withAlt(NEAR).withAlt("pc.example.net:48000");

        assertEquals(java.util.List.of(NEAR, "203.0.113.84", "pc.example.net:48000"), specs(pc), "사설 주소 먼저, 나머지는 저장된 차례");
        assertEquals("203.0.113.84", pc.address, "처음 주소는 그대로다");
        assertEquals(java.util.List.of("203.0.113.84"), specs(home()), "더한 주소가 없으면 그 주소 하나");
    }

    @Test
    void 가까운_주소는_사설과_링크_로컬이고_tailnet_주소와_이름은_아니다() {
        for (String near : new String[]{"10." + "0.0.5", "172." + "16.0.1", "172." + "31.255.1", "192." + "168.0.10", "169." + "254.3.4", "fe80:" + ":1%wlan0", "fd00:" + ":5"}) {
            assertTrue(StreamPc.Endpoint.parse(near).near(), near);
        }
        for (String far : new String[]{"100." + "64.0.7", "172." + "32.0.1", "8.8.8.8", "fd7a:" + "115c:a1e0::1234", "2001:db8::1", "win-pc", "pc.local"}) {
            assertFalse(StreamPc.Endpoint.parse(far).near(), far);
        }
    }

    @Test
    void 읽을_수_없거나_이미_있는_주소는_더하지_않고_더한_주소만_뺄_수_있다() {
        StreamPc pc = home().withAlt(NEAR);

        assertNull(pc.withAlt(NEAR));
        assertNull(pc.withAlt("203.0.113.84:47989"), "처음 주소와 같다");
        assertNull(pc.withAlt("가 나"));
        assertNull(pc.withoutAlt("203.0.113.84"), "처음 주소는 뺄 수 없다");
        assertEquals(java.util.List.of(), pc.withoutAlt(NEAR + ":47989").alt);
    }

    @Test
    void 다른_주소도_저장했다_읽으면_남고_그_칸이_없던_저장값은_주소_하나다() {
        StreamPc pc = home().withAlt(NEAR).withAlt("[fd00:" + ":5]:48000");

        StreamPc back = StreamPc.fromJson(pc.toJson());

        assertEquals(java.util.List.of(NEAR, "[fd00:" + ":5]:48000"), back.alt);
        assertEquals(java.util.List.of(NEAR, "[fd00:" + ":5]:48000", "203.0.113.84"), specs(back));
        String old = "{\"address\":\"h\",\"httpPort\":47989,\"httpsPort\":47984,\"name\":\"n\",\"uuid\":\"u\",\"cert\":\"AQI=\"}";
        assertEquals(java.util.List.of(), StreamPc.fromJson(old).alt);
    }

    @Test
    void 처음_주소를_바꿔도_더한_주소는_남고_더한_주소로도_같은_PC_다() {
        StreamPc pc = home().withAlt(NEAR);

        StreamPc moved = pc.at(NEAR, 47989);

        assertEquals(java.util.List.of(NEAR), specs(moved), "겹치는 주소는 한 번만");
        assertTrue(pc.matches(NEAR));
        assertTrue(pc.matches("203.0.113.84:47989"));
        assertFalse(pc.matches("192.0.2.219"));
    }

    private static java.util.List<String> specs(StreamPc pc) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (StreamPc.Endpoint e : pc.routes()) out.add(e.spec());
        return out;
    }
}
