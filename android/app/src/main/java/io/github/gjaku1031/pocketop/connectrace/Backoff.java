package io.github.gjaku1031.pocketop.connectrace;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * 못 버티는 고주사율에서 물러나기의 판단 (ADR-0075). 경주에서 이겨 건 모드를 케이블·허브·모니터가 못 버티면 화면이 켜졌다 꺼졌다를
 * 되풀이한다. 그것을 세어, 다음 연결부터 그 모니터에는 절반 주사율을 걸거나 아무것도 걸지 않게 한다. {@link RaceLoop} 가 일을 알리고 묻는다.
 * <p>
 * <b>세는 법.</b> 이겨 건 연결이 {@link #HOLD_NS} 안에 끊기고 {@link #RETURN_NS} 안에 같은 모니터가 다시 붙으면 "못 버팀" 한 번이다.
 * 이어서 {@link #LIMIT} 번이면 물러난다. 멀쩡한 고주사율을 잘못 끄는 것이 못 물러나는 것보다 나쁘므로, 애매하면 세지 않거나 셈을 지운다:
 * <ul>
 * <li>다시 붙지 않음(사람이 뽑음), {@link #HOLD_NS} 를 버팀, 다른 모니터, 경주에 졌거나 걸지 않은 연결: 셈을 0 으로.</li>
 * <li>판정하기 전에 끊긴 연결(꽂을 때 접점이 튄 것일 수 있다): 없던 것으로 친다. 셈은 그대로다.</li>
 * </ul>
 * <b>물러나는 차례.</b> 목표 → 정확한 절반(모니터의 선호 모드보다 빠를 때만) → 걸지 않음. 되돌아가는 길은 사람뿐이다: '다시 시도' 나
 * 목표 바꾸기가 기억의 세대(epoch)를 올린다.
 * <p>
 * 모니터는 지문으로만 가린다 ({@link #whoFrom}): 일련번호가 든 값의 해시라 로그에도 앱이 읽는 파일에도 적지 않는다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험). 고리의 스레드 하나에서만 부른다.
 */
final class Backoff {
    /** 이만큼 버티면 견딘 것이다 */
    static final long HOLD_NS = 20_000 * RaceLoop.MS;
    /** 끊긴 뒤 이 안에 다시 붙어야 "곧 다시 붙음" 이다. 링크가 스스로 다시 붙는 데는 길어야 몇 초다 */
    static final long RETURN_NS = 10_000 * RaceLoop.MS;
    /** 이어서 이만큼 못 버티면 물러난다. 한 번으로는 안 된다: 꽂았다 바로 다시 꽂는 손과, 붙은 몇 초 뒤 스스로 한 번 빠졌다 붙는 모니터가 있다 */
    static final int LIMIT = 2;
    /** 절반으로 치는 차 (비율). 120 ↔ 59.94 같은 NTSC 꼴은 받고, 144 의 절반(72) 자리의 75 는 받지 않는다 */
    static final double HALF_OFF = 0.002;
    /** 기억하는 모니터 수. 넘으면 오래된 것부터 버린다 */
    static final int MAX = 16;

    /** 물러난 정도 */
    enum Step { /** 목표의 절반을 건다 */ HALF, /** 걸지 않는다 */ OFF }

    /**
     * 물러난 모니터 하나.
     *
     * @param epoch     기억의 세대. 상주가 지금 세대와 다르면 버린다
     * @param goalHz    버티지 못한 목표 (Hz)
     * @param who       모니터 지문
     * @param step      물러난 정도
     * @param preferred 모니터가 붙으며 잡는 모드
     * @param used      대신 쓰는 모드 (OFF 면 preferred 와 같다)
     * @param at        물러난 시각 (epoch ms). 앱이 알림을 한 번만 띄우는 데 쓴다
     */
    record Entry(int epoch, int goalHz, String who, Step step, HalMode preferred, HalMode used, long at) { }

    /** 기억을 두는 곳. 운영은 {@link BackoffFiles} */
    interface Store {
        /** 적어 둔 것 모두 (없거나 못 읽으면 빈 목록) */
        List<Entry> load();
        /** all 로 갈아 쓴다. now = 지금(마지막으로) 붙은 모니터의 것, 물러난 모니터가 아니면 null */
        void save(List<Entry> all, Entry now);
    }

    /** 이번 연결에 할 일. known 이 있으면 이미 물러난 모니터, 없으면 지금 물러난다 (failed 를 못 버텼다) */
    record Plan(Entry known, HalMode failed) {
        /** 절반을 찾아볼 차례인가 */
        boolean seeksHalf() { return known == null || known.step() == Step.HALF; }

        /**
         * m 이 걸 절반 모드인가.
         *
         * @param m         표의 모드
         * @param preferred 지금 모드 (모니터의 선호 모드)
         */
        boolean fits(HalMode m, HalMode preferred) {
            if (m == null) return false;
            if (known != null) return m.equals(known.used());
            return m.sameSize(failed) && Math.abs(m.hz() * 2 / failed.hz() - 1) <= HALF_OFF && m.hz() > preferred.hz() + ModePick.TOLERANCE_HZ;
        }
    }

    /** 이겨 건 연결이 금방 끊긴 것. 같은 모니터가 곧 다시 붙는지 기다린다 */
    private record Drop(String who, HalMode mode, long at) { }

    private final int goalHz, epoch;
    private final LongSupplier wallMs;
    private final Store store;
    private final List<Entry> all;
    private Drop drop;
    private int strikes;
    /** 마지막으로 적은 "지금 모니터" (said 가 거짓이면 모른다: 앞 상주가 적은 것이 남아 있을 수 있다) */
    private Entry current;
    private boolean said;

    /**
     * 기억을 읽고 지난 세대의 것을 버린다.
     *
     * @param goalHz 상주의 목표 (Hz)
     * @param epoch  지금 세대: 사람이 '다시 시도' 를 누르거나 목표를 바꾸면 앱이 올린다
     * @param wallMs 벽시계 (ms)
     * @param store  기억을 두는 곳
     */
    Backoff(int goalHz, int epoch, LongSupplier wallMs, Store store) {
        this.goalHz = goalHz;
        this.epoch = epoch;
        this.wallMs = wallMs;
        this.store = store;
        all = new ArrayList<>(store.load());
        if (all.removeIf(e -> e.epoch() != epoch)) say(null);
    }

    /** 기억하지 않는 것 (예열·시험) */
    static Backoff none(int goalHz) {
        return new Backoff(goalHz, 0, () -> 0, new Store() {
            @Override public List<Entry> load() { return List.of(); }
            @Override public void save(List<Entry> all, Entry now) { }
        });
    }

    /**
     * 걸기 전에 이 모니터가 누구인지 봐야 하는가. 물러난 적이 없고 방금 못 버티지도 않았으면 거짓이라, 경주는 아무것도 더 읽지 않는다.
     *
     * @param now 지금 (잠든 동안도 가는 시계, ns)
     */
    boolean concerned(long now) {
        if (drop != null && now - drop.at() > RETURN_NS) forget();   // 사람이 뽑은 것이다
        return suspect() || has(null);
    }

    /** 표를 읽어서라도 누구인지 볼 만한가. 표 읽기는 틈을 몇 ms 쓰므로, 물러난 모니터와 선호 모드가 다르면 하지 않는다 */
    boolean worthReading(HalMode preferred) { return suspect() || has(preferred); }

    /** 이번에 같은 모니터면 LIMIT 번째다 */
    private boolean suspect() { return drop != null && strikes + 1 >= LIMIT; }

    private boolean has(HalMode preferred) {
        for (Entry e : all) if (e.goalHz() == goalHz && (preferred == null || preferred.equals(e.preferred()))) return true;
        return false;
    }

    private Entry find(String who) {
        for (Entry e : all) if (e.goalHz() == goalHz && e.who().equals(who)) return e;
        return null;
    }

    /**
     * 막 붙은 모니터에 무엇을 할지. 값을 바꾸지 않는다: 경주가 HAL 실패로 다시 돌아도 답이 같다. 한 뒤에는 {@link #took}.
     *
     * @param who 모니터 지문 (모르면 null)
     * @return 할 일. 물러날 일이 없으면(하던 대로 경주) null
     */
    Plan plan(String who) {
        if (who == null) return null;
        Entry e = find(who);
        if (suspect() && who.equals(drop.who())) {
            // 절반도 못 버텼으면 걸지 않는다
            return e == null ? new Plan(null, drop.mode()) : new Plan(new Entry(epoch, goalHz, who, Step.OFF, e.preferred(), e.preferred(), 0), null);
        }
        return e == null ? null : new Plan(e, null);
    }

    /**
     * {@link #plan} 대로 했다. 새로 물러난 것이면 적어 둔다.
     *
     * @param p         한 일
     * @param who       모니터 지문
     * @param preferred 모니터의 선호 모드
     * @param half      건 절반 모드, 걸지 않았으면 null
     * @return 이번에 새로 물러났으면 true
     */
    boolean took(Plan p, String who, HalMode preferred, HalMode half) {
        Entry e = find(who);
        if (e != null && p.known() == e) {   // 전에 물러난 그대로. 절반을 걸었으면 셈은 이긴 뒤에 이어 간다
            if (half == null) forget();
            if (!said || current != e) say(e);
            return false;
        }
        Entry now = new Entry(epoch, goalHz, who, half == null ? Step.OFF : Step.HALF, preferred, half == null ? preferred : half, wallMs.getAsLong());
        all.removeIf(o -> o.goalHz() == goalHz && o.who().equals(who));
        all.add(now);
        while (all.size() > MAX) all.remove(0);
        forget();
        say(now);
        return true;
    }

    /** 물러난 적 없는 모니터에 하던 대로 했다. 기억이 있을 때만 "지금 모니터는 아님" 을 적는다 */
    void normal() {
        if (!all.isEmpty() && (!said || current != null)) say(null);
    }

    /**
     * 이미 꽂혀 있던 모니터 (상주가 다시 떴다): 물러난 모니터인지만 적는다.
     *
     * @param who 모니터 지문 (모르면 null)
     */
    void present(String who) {
        Entry e = who == null ? null : find(who);
        if (e != null) say(e); else normal();
    }

    /**
     * 이겼다: 앞 연결이 금방 끊겼으면 같은 모니터인지 보고 센다.
     *
     * @param who 모니터 지문 (모르면 null)
     * @return 지금까지 이어서 못 버틴 횟수
     */
    int won(String who) {
        strikes = drop != null && who != null && who.equals(drop.who()) ? strikes + 1 : 0;
        drop = null;
        return strikes;
    }

    /** 우리가 건 것이 아닌 연결 (졌음, 걸지 않음, HAL 실패): 이어지던 셈을 끊는다 */
    void forget() {
        drop = null;
        strikes = 0;
    }

    /**
     * 화면이 사라졌다.
     *
     * @param now    지금 (ns)
     * @param heldNs 그 연결이 이어진 시간
     * @param who    이긴 연결이면 그 모니터의 지문, 판정하기 전이거나 모르면 null
     * @param mode   이긴 연결에 걸었던 모드
     */
    void gone(long now, long heldNs, String who, HalMode mode) {
        if (heldNs >= HOLD_NS) forget();
        else if (who != null) drop = new Drop(who, mode, now);
    }

    private void say(Entry now) {
        store.save(List.copyOf(all), now);
        current = now;
        said = true;
    }

    // ================= 지문 =================
    /**
     * 모니터가 스스로 말한 값(제조사·제품·일련번호)으로 만든 지문.
     *
     * @param info 이른 신호가 읽은 글 ({@link RaceLoop.Hint.Seen#who})
     * @return 해시. 값이 없으면 null
     */
    static String whoFrom(String info) { return info == null || info.isEmpty() ? null : "i" + hash(info); }

    /**
     * 모드 표로 만든 지문 (모니터가 말한 값을 못 읽는 폰). 같은 모델 둘은 가리지 못한다. 차례와 겹친 줄은 연결마다 달라질 수 있어 뺀다.
     *
     * @param table 모드 표
     * @return 해시
     */
    static String whoFrom(List<HalMode> table) {
        java.util.TreeSet<String> lines = new java.util.TreeSet<>();
        for (HalMode m : table) if (m != null) lines.add(BackoffFiles.text(m));
        return lines.isEmpty() ? null : "t" + hash(String.join("\n", lines));
    }

    private static String hash(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 8; i++) b.append(Character.forDigit(d[i] >> 4 & 15, 16)).append(Character.forDigit(d[i] & 15, 16));
            return b.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);   // SHA-256 은 어느 폰에나 있다
        }
    }
}
