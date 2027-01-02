package io.github.gjaku1031.pocketop.screen.monitor;

/**
 * 폰 화면(PocketopActivity)을 폰의 앞으로 부를지를 정한다. 부를 때는 둘이다: 모니터 쪽에서 열렸을 때({@link #look})와,
 * 모니터를 꽂자 DeX 가 포커스를 가져갔을 때({@link #claim}).
 * <p>
 * 모니터 쪽에서 열리는 까닭: DeX 는 모니터에도 앱을 연다: DeX 의 홈에서 아이콘을 누르거나,
 * 마지막에 만진 화면이 모니터였으면 거기서 열린다. 그 자리에서는 안드로이드 17 이 모니터 창을 거절한다 (F-200, UPSTREAM.md U-65).
 * <p>
 * 옮기기는 모니터에 올 때마다 한 번이다. 부른 것을 DeX 가 되돌리는 폰에서 둘이 끝없이 주고받지 않게,
 * {@value #WINDOW_MS}ms 안에 {@value #LIMIT}번 불렀으면 그만두고 사람의 손을 기다린다. 안드로이드 없이 돈다 (JVM 시험). 메인 스레드 전용.
 */
public final class PhoneSide {
    /** 이 시간 안에 부른 것을 센다 (ms) */
    public static final long WINDOW_MS = 15_000;
    /** 그 안에 부를 수 있는 횟수 */
    public static final int LIMIT = 3;

    /** 되찾자마자 또 잃은 포커스를 다시 되찾기까지 처음에 두는 사이 (ms) */
    public static final long BRING_MS = 1_000;
    /** 되찾은 지 이 안에 또 잃었으면 무엇인가가 가져간 것으로 본다 (ms). 잃은 것을 조금 뒤에 보므로 {@link #BRING_MS} 보다 길다 */
    static final long SOON_MS = BRING_MS + 200;
    /** 되찾자마자 잃기를 되풀이할 때 그 사이가 늘어나는 끝 (ms) */
    public static final long BRING_MAX_MS = 60_000;

    private static volatile boolean leads;

    /** 이 판은 모니터 화면을 띄우려고 폰의 앞자리를 챙긴다. 부르지 않은 판(매일 쓰는 지금 판)은 하던 대로다. 앱이 뜰 때 한 번 */
    public static void lead() { leads = true; }

    /**
     * 이 판이 폰의 앞자리를 챙기는가: 모니터 쪽에서 열리면 폰에서 새로 열고, 안드로이드 17 에서 DeX 가 가져간 포커스를 되찾고 작업 표시줄을 숨기고,
     * 모니터 화면이 뜨지 않으면 명령이 실패로 답한다 (F-200, F-201).
     *
     * @return {@link #lead} 를 부른 판이면 true
     */
    public static boolean leads() { return leads; }

    /** 할 일 */
    public enum Do {
        /** 폰에 있거나, 이미 옮겨 달라고 했거나 알렸다 */
        NOTHING,
        /** 폰 화면으로 옮긴다 */
        MOVE,
        /** 옮기지 못한다: 폰에서 열라고 알린다 */
        TELL
    }

    /** 이번에 모니터에 온 뒤로 이미 옮기거나 알렸다 */
    private boolean handled;
    private final java.util.ArrayDeque<Long> calls = new java.util.ArrayDeque<>();
    private long broughtAt = Long.MIN_VALUE / 2, gap = BRING_MS;
    /** 되찾자마자 또 잃어 {@link #gap} 이 지나기를 기다린다 */
    private boolean again;

    /**
     * 앱이 지금 어느 화면에 있는지 봤다. 앞으로 올 때와 설정이 바뀔 때마다 부른다.
     *
     * @param onMonitor 모니터 쪽에 있으면 true
     * @param now       지금 시각 (ms, 뒤로 가지 않는 시계)
     * @return 할 일
     */
    public Do look(boolean onMonitor, long now) {
        if (!onMonitor) { handled = false; return Do.NOTHING; }
        if (handled) return Do.NOTHING;
        handled = true;
        return claim(now) ? Do.MOVE : Do.TELL;
    }

    /**
     * 폰의 앞으로 한 번 부르려 한다. 부를 수 있으면 센다.
     *
     * @param now 지금 시각 (ms, 뒤로 가지 않는 시계)
     * @return 불러도 되면 true. 요즘 너무 자주 불렀으면 false
     */
    public boolean claim(long now) {
        while (!calls.isEmpty() && now - calls.peekFirst() > WINDOW_MS) calls.removeFirst();
        if (calls.size() >= LIMIT) return false;
        calls.addLast(now);
        return true;
    }

    /**
     * 맨 앞인 채로 잃은 포커스를 되찾으려 한다. 우리 화면을 닫을 때마다 잃으므로 횟수로 막지 않는다: 막힌 동안에는 키보드가 먹지 않는다.
     * 되찾은 지 {@value #SOON_MS}ms 안에 또 잃으면 무엇인가가 계속 가져가는 것이라 기다렸다 되찾고, 기다리는 시간을 두 배씩 늘린다
     * ({@value #BRING_MAX_MS}ms 까지). 그보다 오래 지킨 뒤에 잃은 것은 기다리지 않고, 시간도 처음으로 돌아간다.
     *
     * @param now 지금 시각 (ms, 뒤로 가지 않는 시계)
     * @return 0 이면 지금 되찾는다 (센다). 아니면 이만큼 뒤에 다시 본다 (ms)
     */
    public long bring(long now) {
        if (now - broughtAt < SOON_MS) again = true;
        if (again) {
            long wait = broughtAt + gap - now;
            if (wait > 0) return wait;
            gap = Math.min(gap * 2, BRING_MAX_MS);
        } else gap = BRING_MS;
        again = false;
        broughtAt = now;
        return 0;
    }

    /** 우리 창이 포커스를 얻었다. {@link #bring} 이 기다리게 한 사이에 얻었으면 사람이 되찾은 것이라 처음부터 센다 */
    public void focused() { if (again) calm(); }

    /** 포커스 되찾기를 처음부터 센다: 모니터 화면을 새로 띄웠다 */
    public void calm() {
        again = false;
        gap = BRING_MS;
        broughtAt = Long.MIN_VALUE / 2;
    }

    /** 앱의 화면이 닫혔다: 다시 모니터에서 열리면 새로 온 것이다. 부른 횟수는 남긴다 */
    public void closed() { handled = false; }
}
