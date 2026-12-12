package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.github.gjaku1031.pocketop.pacesetter.ServiceSearch.Service;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;

/** 같은 와이파이에 다른 폰이 있을 때 이 폰의 무선 디버깅 고르기 (#101) */
class ServiceSearchTest {
    private static final InetAddress PHONE = ip(10), OTHER = ip(20);
    private static final Predicate<Service> MINE = s -> PHONE.equals(s.host());

    private static InetAddress ip(int last) {
        try {
            return InetAddress.getByAddress(new byte[]{(byte) 192, 0, 2, (byte) last});
        } catch (UnknownHostException e) {
            throw new AssertionError(e);
        }
    }

    private long now;

    /** 정해진 때에 들리는 서비스들. 기다린 만큼 시계가 간다 */
    private final class Air implements ServiceSearch.Source {
        private final long[] at;
        private final Service[] what;
        private int next;

        Air(long[] at, Service... what) { this.at = at; this.what = what; }

        @Override public Service next(long waitMs) {
            if (next == what.length || at[next] > now + waitMs) { now += waitMs; return null; }
            now = Math.max(now, at[next]);
            return what[next++];
        }
    }

    private ServiceSearch.Result search(Air air, Predicate<Service> mine) { return ServiceSearch.search(air, 4_000, () -> now, mine); }

    @Test void 다른_폰이_먼저_들려도_이_폰의_것을_기다린다() {
        // 예전에는 첫 서비스가 들린 뒤 0.5초만 더 들었다
        Service other = new Service("adb-OTHER", OTHER, 45527), mine = new Service("adb-MINE", PHONE, 46817);
        ServiceSearch.Result r = search(new Air(new long[]{100, 3_000}, other, mine), MINE);
        assertEquals(mine, r.mine());
        assertEquals(List.of(other, mine), r.heard());
        assertEquals(3_000, now, "찾으면 바로 끝낸다");
    }

    @Test void 다른_폰만_들리면_없음() {
        ServiceSearch.Result r = search(new Air(new long[]{100}, new Service("adb-OTHER", OTHER, 45527)), MINE);
        assertNull(r.mine());
        assertEquals(4_000, now);
    }

    @Test void 같은_폰의_옛_알림은_지나간다() {
        Service old = new Service("adb-MINE", PHONE, 41001), live = new Service("adb-MINE (2)", PHONE, 46817);
        assertEquals(live, search(new Air(new long[]{100, 200}, old, live), MINE.and(s -> s.port() == 46817)).mine());
    }

    @Test void 주소를_못_푼_것과_시간이_다_될_때까지_들린_것도_본다() {
        // 푸는 데 시간이 다 가도 이미 들린 것은 마저 본다
        Service broken = new Service("adb-BROKEN", null, 0), mine = new Service("adb-MINE", PHONE, 46817);
        Air air = new Air(new long[]{0, 0}, broken, mine);
        assertEquals(mine, ServiceSearch.search(air, 4_000, () -> now, s -> { now += 5_000; return MINE.test(s); }).mine());
    }
}
