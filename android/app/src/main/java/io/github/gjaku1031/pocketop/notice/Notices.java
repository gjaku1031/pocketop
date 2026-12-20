package io.github.gjaku1031.pocketop.notice;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Pocketop 알림의 코어 (#16, ADR-0034): 답을 기다리는 요청의 줄과 지난 알림. 메인 프로세스에 하나.
 * <ul>
 * <li>답은 요청마다 한 번이다. 모달이 여럿이어도 먼저 온 답만 받고 나머지는 버린다.</li>
 * <li>{@link PocketopRequest.Kind#APPROVE} 를 허용으로 끝내는 길은 {@link #allow} 하나이고, 생체 확인({@link Gate})을 거친다.</li>
 * <li>비밀값은 묻는 쪽에 글자 배열로만 건넨다. 받을 쪽이 없으면 바로 지운다.</li>
 * </ul>
 * 아무 스레드에서나 부른다. 답과 바뀜은 잠금 밖에서, 바꾼 스레드에서 알린다. 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
public final class Notices {
    /** 기다리는 요청 */
    public record Waiting(long id, PocketopRequest request) { }

    /** 지난 알림을 누르면 여는 자리. 이름으로 저장한다: 이름을 바꾸지 않는다 */
    public enum Opens {
        /**
         * 문제 보고 페이지. 옛 판의 크래시 자동 보고가 동의를 묻던 알림이 남긴 이름이라(#23, 0.6.0 에서 없앰) 지난 알림을 읽을 수 있게 그대로 둔다.
         * 지금은 이 자리를 여는 알림을 새로 남기지 않는다
         */
        CRASH_REPORTS
    }

    /**
     * 지난 알림 한 줄.
     *
     * @param opens 누르면 여는 자리. 없으면 null
     */
    public record Past(long at, String title, Outcome outcome, Opens opens) { }

    /**
     * 요청의 끝.
     *
     * @param secret {@link Outcome#ENTERED} 일 때만 있고, 받은 쪽이 다 쓰고 지운다
     * @param option 허용하면서 {@link PocketopRequest#option} 을 골랐다
     */
    public record Answer(Outcome outcome, char[] secret, boolean option) {
        // 레코드의 기본 toString 은 값을 그대로 적지는 않지만, 로그에 실수로 남을 길을 두지 않는다
        @Override public String toString() { return "Answer[" + outcome + "]"; }
    }

    /** 폰 주인인지 확인하는 문 (결정 68·86·87) */
    public interface Gate {
        /** 개발판의 '생체 확인 건너뛰기' 가 켜져 있다 */
        boolean skip();
        /** 폰에 화면 잠금이 있다 */
        boolean secure();
        /** 생체 확인이나 화면 잠금을 묻는다. 맞으면 ok 를 부르고, 그만두면 아무것도 부르지 않는다 (요청은 계속 기다린다) */
        void unlock(PocketopRequest r, Runnable ok);
    }

    /** {@link #allow} 가 한 일 */
    public enum Allow { DONE, UNLOCKING, NO_LOCK, GONE }

    private record Entry(long id, PocketopRequest request, Consumer<Answer> onAnswer) { }

    private final LongSupplier clock;
    private final PastNotices past;
    private final List<Entry> waiting = new ArrayList<>();
    private final List<Runnable> observers = new CopyOnWriteArrayList<>();
    private long ids;
    /** 비밀값을 치고 있는 요청과 마지막으로 친 때 ({@link #steady}). 창은 하나라 하나만 적는다 */
    private long typedId, typedAt;

    /** 치던 손이 이만큼(ms) 멈추면 다 친 것으로 본다. 다음 글자를 떠올리거나 찾는 틈보다 길다 */
    static final long TYPING_MS = 10_000;
    /** 치는 동안이라도 시한을 이만큼(ms)까지만 넘긴다: 묻는 프로그램이 끝없이 기다리지 않게 */
    static final long STRETCH_MS = 60_000;

    Notices(LongSupplier clock, PastNotices.Store store) {
        this.clock = clock;
        this.past = new PastNotices(store);
    }

    public void addObserver(Runnable r) { observers.add(r); }
    public void removeObserver(Runnable r) { observers.remove(r); }
    private void changed() { for (Runnable r : observers) r.run(); }

    // ================= 묻기 =================
    /** 요청을 줄에 세운다. 답은 한 번 onAnswer 로 온다. 열쇠가 같은 앞의 요청은 거둔다 */
    public long post(PocketopRequest r, Consumer<Answer> onAnswer) {
        withdraw(r.key());
        long id;
        synchronized (this) {
            id = ++ids;
            waiting.add(new Entry(id, r, onAnswer));
            // 앱이 죽으면 거절이 되는 것만 미리 적는다. 나머지는 (예: 업데이트 설치는 앱을 내린다) 죽은 것이 거절이 아니다
            if (blocks(r)) past.add(id, clock.getAsLong(), r.title(), Outcome.WAITING);
        }
        changed();
        return id;
    }

    /** 명령이 답을 기다리는 종류 */
    private static boolean blocks(PocketopRequest r) { return r.kind() == PocketopRequest.Kind.APPROVE || r.kind() == PocketopRequest.Kind.ALLOW || r.kind() == PocketopRequest.Kind.SECRET; }

    /**
     * 묻고 답을 기다린다. 시간이 넘으면 {@link Outcome#EXPIRED}. 비밀값을 치는 동안에는 시한이 지나도 조금 더 기다린다 ({@link #stretch}).
     * 기다리는 스레드를 멈추면 요청도 거둔다
     */
    public Answer ask(PocketopRequest r, long ms) throws InterruptedException {
        BlockingQueue<Answer> box = new ArrayBlockingQueue<>(1);
        long id = post(r, box::offer);
        try {
            long until = steady() + ms;
            for (long left = ms; left > 0; left = stretch(id, until)) {
                Answer a = box.poll(left, TimeUnit.MILLISECONDS);
                if (a != null) return a;
            }
            finish(id, Outcome.EXPIRED, null);
            return box.take();   // 바로 앞에 사람의 답이 들어왔으면 그 답이다
        } catch (InterruptedException e) {
            finish(id, Outcome.WITHDRAWN, null);
            wipe(box.take().secret());
            throw e;
        }
    }

    private static long steady() { return System.nanoTime() / 1_000_000; }

    /** 그 요청의 비밀값 칸에 글이 들어왔다 */
    public synchronized void typed(long id) {
        typedId = id;
        typedAt = steady();
    }

    private synchronized long stretch(long id, long until) { return typedId == id ? stretch(steady(), until, typedAt) : 0; }

    /** 시한(until)이 지난 지금 더 기다릴 시간. 0 이하면 끝낸다 */
    static long stretch(long now, long until, long typedAt) { return Math.min(typedAt + TYPING_MS, until + STRETCH_MS) - now; }

    /** 그 열쇠의 요청을 거둔다 (일이 끝났거나 물을 까닭이 없어졌다). 없으면 아무 일 없다 */
    public void withdraw(String key) {
        if (key == null) return;
        List<Long> found = new ArrayList<>();
        synchronized (this) { for (Entry e : waiting) if (key.equals(e.request.key())) found.add(e.id); }
        for (long id : found) finish(id, Outcome.WITHDRAWN, null);
    }

    // ================= 답하기 (모달) =================
    public Allow allow(long id, Gate gate) { return allow(id, gate, false); }

    /**
     * 허용·하기를 눌렀다. 위험한 일이면 문을 지나야 끝난다
     *
     * @param option 누른 때에 {@link PocketopRequest#option} 이 골라져 있었나
     */
    public Allow allow(long id, Gate gate, boolean option) {
        PocketopRequest r = request(id);
        if (r == null) return Allow.GONE;
        switch (r.kind()) {
            case ACT: case ALLOW: return done(id, false);
            case APPROVE: break;
            default: throw new IllegalArgumentException(r.kind().name());
        }
        // 건너뛰기보다 먼저: 화면 잠금 없는 폰은 어느 길로도 허용하지 못한다
        if (!gate.secure()) return finish(id, Outcome.NO_LOCK, null) ? Allow.NO_LOCK : Allow.GONE;
        if (gate.skip()) return done(id, option);
        gate.unlock(r, () -> finish(id, Outcome.ALLOWED, null, option));
        return Allow.UNLOCKING;
    }

    private Allow done(long id, boolean option) { return finish(id, Outcome.ALLOWED, null, option) ? Allow.DONE : Allow.GONE; }

    /**
     * 모니터 모달의 '하기' (#19, ADR-0038): {@link PocketopRequest.Kind#ACT} 만 끝낸다. 허용과 비밀값은
     * 이 길로 끝나지 않는다: 모니터의 키와 마우스는 앱과 같은 uid 의 게스트나 {@code adb input} 이 흉내 낼 수 있다 (결정 68).
     * 끝냈으면 true
     */
    public boolean act(long id) {
        PocketopRequest r = request(id);
        return r != null && r.kind() == PocketopRequest.Kind.ACT && finish(id, Outcome.ALLOWED, null);
    }

    /** 거절·나중에·그만 */
    public void deny(long id) { finish(id, Outcome.DENIED, null); }

    /** 거절하고 앞으로도 받지 않는다. 기억하는 것은 묻는 쪽의 일이다. 그 버튼이 없는 요청이면 아무 일 없다 */
    public void block(long id) {
        PocketopRequest r = request(id);
        if (r != null && r.block() != null) finish(id, Outcome.BLOCKED, null);
    }

    /** 비밀값을 넣었다. 배열은 여기서부터 묻는 쪽의 것이다. 이미 끝난 요청이면 지우고 false */
    public boolean enter(long id, char[] secret) {
        PocketopRequest r = request(id);
        if (r != null && r.kind() != PocketopRequest.Kind.SECRET) { wipe(secret); throw new IllegalArgumentException(r.kind().name()); }
        return finish(id, Outcome.ENTERED, secret);
    }

    private synchronized PocketopRequest request(long id) {
        for (Entry e : waiting) if (e.id == id) return e.request;
        return null;
    }

    /** 요청을 끝낸다. 먼저 끝낸 쪽만 true */
    private boolean finish(long id, Outcome out, char[] secret) { return finish(id, out, secret, false); }

    private boolean finish(long id, Outcome out, char[] secret, boolean option) {
        Entry e = null;
        synchronized (this) {
            for (int i = 0; i < waiting.size(); i++) if (waiting.get(i).id == id) { e = waiting.remove(i); break; }
            // 일이 끝나 거둔 안내는 지난 알림에 남길 것이 없다
            if (e != null && (blocks(e.request) || out != Outcome.WITHDRAWN)) past.set(id, clock.getAsLong(), e.request.title(), out);
        }
        if (e == null) { wipe(secret); return false; }
        e.onAnswer.accept(new Answer(out, secret, option && e.request.option() != null));
        changed();
        return true;
    }

    /**
     * 답이 필요 없는 알림을 지난 알림에 남긴다. 제목이 같은 앞의 것은 갈아 끼운다: 거듭 알리는 쪽이 다른 줄을 목록 밖으로 밀어내지 않게.
     * 글은 저장하지 않는다 ({@link Past})
     */
    public void tell(String title) { tell(title, null); }

    /** 누르면 그 자리를 여는 알림. 답을 기다리지 않으므로 모달도 시스템 알림도 뜨지 않는다 */
    public void tell(String title, Opens opens) {
        synchronized (this) { past.tell(++ids, clock.getAsLong(), title, opens); }
        changed();
    }

    /** 그 자리를 여는 알림을 거둔다 (할 일이 끝났다). 없으면 아무 일 없다 */
    public void untell(Opens opens) {
        boolean any;
        synchronized (this) { any = past.untell(opens); }
        if (any) changed();
    }

    private static void wipe(char[] c) { if (c != null) Arrays.fill(c, '\0'); }

    // ================= 보기 =================
    /** 그 요청이 어떻게 끝났는지. 아직 기다리거나 적어 둔 것이 없으면 null */
    public synchronized Outcome outcome(long id) {
        Outcome o = past.outcome(id);
        return o == Outcome.WAITING ? null : o;
    }

    /** 온 차례 */
    public synchronized List<Waiting> waiting() {
        List<Waiting> out = new ArrayList<>();
        for (Entry e : waiting) out.add(new Waiting(e.id, e.request));
        return out;
    }

    /** 새 것이 앞 */
    public synchronized List<Past> past() { return past.list(); }

    public synchronized int unread() { return past.unread(); }

    /** 지난 알림 목록을 열었다 */
    public void markRead() {
        boolean any;
        synchronized (this) { any = past.read(); }
        if (any) changed();
    }

    /** 지난 알림을 모두 비운다 (#132). 기다리는 요청은 그대로 기다린다 */
    public void clearPast() {
        boolean any;
        synchronized (this) { any = past.clear(); }
        if (any) changed();
    }

    /** 지난 알림 하나를 지운다 (#132). 그새 사라졌으면 아무 일 없다 */
    public void removePast(Past p) {
        boolean any;
        synchronized (this) { any = past.remove(p); }
        if (any) changed();
    }
}
