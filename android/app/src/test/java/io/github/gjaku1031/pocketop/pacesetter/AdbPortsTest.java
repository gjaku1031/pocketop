package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/** 무선 디버깅 포트를 듣기와 훑기로 찾는 차례 */
class AdbPortsTest {
    private final List<String> did = new ArrayList<>();

    private List<Integer> search(int heardOn, List<Integer> scanned) {
        did.clear();
        return AdbPorts.search(ms -> { did.add("듣기 " + ms); return did.size() == heardOn ? List.of(37123) : List.of(); }, () -> { did.add("훑기"); return scanned; });
    }

    @Test void 먼저_나온_쪽을_쓰고_다_합해도_듣는_시간은_그대로다() {
        assertEquals(List.of(37123), search(1, List.of()));
        assertEquals(List.of("듣기 1000"), did);
        assertEquals(List.of(40001), search(9, List.of(40001)));
        assertEquals(List.of("듣기 1000", "훑기"), did, "알림이 막힌 Wi-Fi 에서 4초를 다 기다리지 않는다");
        assertEquals(List.of(37123), search(3, List.of()));
        assertEquals(List.of("듣기 1000", "훑기", "듣기 3000"), did);
    }
}
