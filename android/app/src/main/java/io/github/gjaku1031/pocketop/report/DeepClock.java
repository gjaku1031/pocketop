package io.github.gjaku1031.pocketop.report;

/**
 * 깊은 진단이 켜져 있는 시간 (#29). 켠 때가 아니라 끝날 때를 저장해, 앱이 죽었다 살아나도 남은 시간이 이어진다.
 * 부팅 뒤로 흐른 시간으로 잰다: 사람이나 망이 시계를 바꿔도 길어지지 않는다. 폰을 다시 켜면 꺼진 것이다.
 * 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
public final class DeepClock {
    public static final long LENGTH_MS = 10 * 60_000;

    /** 값이 남는 곳. 운영은 SharedPreferences */
    public interface Store {
        long get(String key);
        void put(int boot, long until);
        void clear();
    }

    /** 부팅 뒤로 흐른 시간과 몇 번째 부팅인지 */
    public interface Phone { long elapsedMs(); int boot(); }

    static final String BOOT = "deepBoot", UNTIL = "deepUntil";

    private final Store store;
    private final Phone phone;

    public DeepClock(Store store, Phone phone) { this.store = store; this.phone = phone; }

    /** 켠다. 이미 켜져 있으면 그대로 둔다: 10분이 늘어나지 않는다 */
    public void start() { if (leftMs() == 0) store.put(phone.boot(), phone.elapsedMs() + LENGTH_MS); }

    public void stop() { store.clear(); }

    /** 남은 시간. 꺼져 있으면 0 */
    public long leftMs() {
        if (store.get(UNTIL) == 0 || store.get(BOOT) != phone.boot()) return 0;
        long left = store.get(UNTIL) - phone.elapsedMs();
        return left <= 0 || left > LENGTH_MS ? 0 : left;
    }
}
