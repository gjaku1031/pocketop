package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

/** 무선 디버깅 포트 찾기 결과는 바뀔 때만 로그로 (#456: 폰 셸이 31초마다 같은 줄을 남겨 하루 552줄) */
class DiscoveryLogTest {
    private static final String CONNECT = "_adb-tls-connect._tcp", PAIRING = "_adb-tls-pairing._tcp";
    private static final String OWN = "adb-R0FAKESERIAL-AbCdEf → /192.0.2.95:44577 (이 폰)";

    @Test
    void 같은_결과가_되풀이되면_처음_한_번만() {
        DiscoveryLog log = new DiscoveryLog();
        assertEquals(CONNECT + " " + OWN, log.report(CONNECT, List.of(OWN)));
        assertNull(log.report(CONNECT, List.of(OWN)));
        assertNull(log.report(CONNECT, List.of(OWN)));
    }

    @Test
    void 바뀌면_다시_남긴다() {
        DiscoveryLog log = new DiscoveryLog();
        log.report(CONNECT, List.of(OWN));
        String moved = "adb-R0FAKESERIAL-AbCdEf → /192.0.2.95:38211 (이 폰)";
        assertEquals(CONNECT + " " + moved, log.report(CONNECT, List.of(moved)));
        assertEquals(CONNECT + " 없음", log.report(CONNECT, List.of()));
        assertNull(log.report(CONNECT, List.of()));
        assertEquals(CONNECT + " " + moved + " (앞 결과 같은 것 2번)", log.report(CONNECT, List.of(moved)), "없어졌다 돌아온 것도 바뀜");
    }

    @Test
    void 서비스_종류마다_따로_본다() {
        DiscoveryLog log = new DiscoveryLog();
        log.report(CONNECT, List.of(OWN));
        String pairing = "adb-R0FAKESERIAL-AbCdEf → /192.0.2.95:41235 (이 폰)";
        assertEquals(PAIRING + " " + pairing, log.report(PAIRING, List.of(pairing)));
        assertNull(log.report(CONNECT, List.of(OWN)));
    }

    @Test
    void 여럿이면_정렬해_한_줄로_잇는다() {
        String other = "adb-OTHER → /192.0.2.7:40000 (다른 기기, 건너뜀)";
        DiscoveryLog log = new DiscoveryLog();
        assertEquals(CONNECT + " " + other + " · " + OWN, log.report(CONNECT, List.of(OWN, other)), "글자 차례로");
        assertNull(log.report(CONNECT, List.of(other, OWN)), "찾은 차례만 다르면 같은 결과");
    }

    @Test
    void 바뀔_때_앞_결과가_몇_번_되풀이됐는지_붙인다() {
        DiscoveryLog log = new DiscoveryLog();
        log.report(CONNECT, List.of(OWN));
        log.report(CONNECT, List.of(OWN));
        log.report(CONNECT, List.of(OWN));
        assertEquals(CONNECT + " 없음 (앞 결과 같은 것 3번)", log.report(CONNECT, List.of()));
    }
}
