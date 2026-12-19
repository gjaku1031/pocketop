package io.github.gjaku1031.pocketop.guest;

import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 안드로이드에 이름을 묻는 일을 밀리지 않게 나눈다 ({@link GuestNameServer}). 안드로이드 API 를 쓰지 않는다 (JVM 시험).
 * <ul>
 *   <li>물음마다 기한이 있다. 기한이 지난 물음은 안드로이드에 묻지 않는다: 훅은 2초만 기다리므로(guest_dns.h) 그 뒤의 답은 버려진다.</li>
 *   <li>같은 이름을 묻는 중이면 새로 묻지 않고 그 답을 함께 기다린다. 느린 망에서 프로그램이 같은 이름을 거듭 물어도 일꾼이 하나만 쓰인다.</li>
 *   <li>묻는 스레드는 {@link #MAX_LOOKUPS} 개까지다. 다 차면 기다리지 않고 "잠깐 실패" 다. 안드로이드의 물음은 끊을 수 없어,
 *       기다리는 쪽이 기한에 떠나도 스레드는 안드로이드가 답할 때까지 쥐어진다.</li>
 * </ul>
 * 캐시는 두지 않는다: 안드로이드가 이미 답을 TTL 대로 기억하고(netd) 자바 쪽도 잠깐 기억한다. 기한을 넘긴 물음의 답도
 * 거기 남으므로, 훅이 다시 물으면 곧바로 온다.
 */
final class GuestNameLookups {
    /** 안드로이드에 한 번 묻기. 없는 이름이면 빈 목록, 다시 물어볼 일이면 null */
    interface Resolver { List<byte[]> resolve(String name); }

    /** 동시에 안드로이드에 묻는 수의 한도. 이름이 저마다 다른 물음이 한꺼번에 몰리는 것은 드물다 (브라우저가 열 몇 개) */
    static final int MAX_LOOKUPS = 16;

    private final Resolver resolver;
    private final ExecutorService pool;
    private final Semaphore slots;
    private final ConcurrentHashMap<String, CompletableFuture<List<byte[]>>> running = new ConcurrentHashMap<>();

    /**
     * @param resolver 안드로이드에 묻는 일
     * @param maxLookups 동시에 묻는 수의 한도
     */
    GuestNameLookups(Resolver resolver, int maxLookups) {
        this.resolver = resolver;
        slots = new Semaphore(maxLookups);
        // 스레드 수는 slots 가 막는다 (풀이 막으면 끝난 스레드가 줄로 돌아오기 전의 짧은 틈에 새 물음이 거절된다)
        pool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "guest-names-ask");
            t.setDaemon(true);
            return t;
        });
    }

    /**
     * 이름의 주소를 기한까지 기다린다.
     * @param name 물은 이름 (게스트가 보낸 그대로)
     * @param deadline 이 {@link System#nanoTime()} 까지만 기다린다
     * @return 주소들, 없는 이름이면 빈 목록, 기한을 넘겼거나 일꾼이 다 차 있으면 null
     */
    List<byte[]> find(String name, long deadline) {
        long left = deadline - System.nanoTime();
        if (left <= 0) return null;
        String key = name.toLowerCase(Locale.ROOT);
        CompletableFuture<List<byte[]>> mine = new CompletableFuture<>();
        CompletableFuture<List<byte[]>> had = running.putIfAbsent(key, mine);
        CompletableFuture<List<byte[]>> wait = had != null ? had : mine;
        if (had == null) {
            if (!slots.tryAcquire()) {
                running.remove(key, mine);
                mine.complete(null);   // 그 사이 묶인 물음도 기다리지 않게
                return null;
            }
            try {
                pool.execute(() -> {
                    List<byte[]> got = null;
                    try {
                        got = resolver.resolve(name);
                    } catch (RuntimeException e) {
                        got = null;   // 다시 물어볼 일로
                    } finally {
                        slots.release();
                        running.remove(key, mine);
                        mine.complete(got);
                    }
                });
            } catch (RejectedExecutionException e) {
                slots.release();
                running.remove(key, mine);
                mine.complete(null);
                return null;
            }
        }
        try {
            return wait.get(left, TimeUnit.NANOSECONDS);
        } catch (TimeoutException | ExecutionException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    /** 지금 안드로이드에 묻고 있는 이름의 수 (시험용) */
    int running() { return running.size(); }

    /**
     * 안드로이드의 실패를 답으로: 없는 이름이 확실하면 빈 목록, 아니면 null.
     * @param e InetAddress 가 던진 것
     * @return 빈 목록 또는 null
     */
    static List<byte[]> failed(UnknownHostException e) {
        return GuestNameProtocol.definitiveMiss(e) ? new ArrayList<>() : null;
    }
}
