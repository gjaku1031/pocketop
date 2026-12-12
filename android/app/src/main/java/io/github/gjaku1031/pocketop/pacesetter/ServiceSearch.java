package io.github.gjaku1031.pocketop.pacesetter;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * mDNS 로 들리는 서비스에서 이 폰의 것 하나 고르기 (#101). 같은 와이파이의 다른 폰도 같은 서비스를 알리므로, 무엇이 먼저 들렸든
 * 이 폰의 것이 나올 때까지 시간껏 듣는다. 안드로이드 API 를 쓰지 않는다 (단위 시험, 운영의 {@link Source} 는 {@link AdbPorts}).
 */
final class ServiceSearch {
    private ServiceSearch() { }

    /** 들린 서비스 하나. 주소를 풀지 못했으면 host 는 null */
    record Service(String name, InetAddress host, int port) { }

    interface Source {
        /** 다음에 들린 것을 waitMs 까지 기다린다. 이미 들린 것은 0 이어도 준다. 더 없으면 null */
        Service next(long waitMs);
    }

    /** mine = 이 폰의 것 (없으면 null), heard = 그때까지 들린 것 모두 (로그용) */
    record Result(Service mine, List<Service> heard) { }

    static Result search(Source source, long limitMs, LongSupplier nowMs, Predicate<Service> mine) {
        long until = nowMs.getAsLong() + limitMs;
        List<Service> heard = new ArrayList<>();
        while (true) {
            Service s = source.next(Math.max(0, until - nowMs.getAsLong()));
            if (s == null) return new Result(null, heard);
            heard.add(s);
            if (mine.test(s)) return new Result(s, heard);
        }
    }
}
