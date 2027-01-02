package io.github.gjaku1031.pocketop.connectrace;

import io.github.gjaku1031.pocketop.pacesetter.SfDump;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.Locale;

/**
 * 연결 순간 경주의 순서 (조사 4.1·4.3, UPSTREAM.md U-63). 안드로이드 API 를 쓰지 않는다: HAL 은 {@link Hal}, SurfaceFlinger 의 눈은 {@link Sf},
 * 시계는 {@link Clock} 뒤에 있다 (운영은 {@link ConnectRaceMain}, 시험은 가짜). 스레드 하나에서 {@link #tick} 을 되풀이해 부른다.
 * <p>
 * <b>틈을 잡는 법.</b> 모니터를 꽂으면 HWC 가 화면을 만들고(이때부터 {@code isDisplayConnected} 가 참), 폰 화면의 커밋 한 번을
 * 기다린 뒤(6~17ms) SurfaceFlinger 에 hotplug 를 알린다. SF 는 그때 한 번만 모니터의 모드를 읽는다.
 * <ol>
 * <li>화면이 없는 동안 {@code isDisplayConnected} 만 폴링 간격(기본 1ms)마다 묻는다. 뽑혀 있는 동안 로그를 남기지 않는 호출이다.
 *   늘 그렇게 묻지는 않는다 (전력, 아래 "빠른 폴링과 느린 폴링").</li>
 * <li>거짓 → 참이 되면 바로: 지금 모드 → 목표 모드 번호 → {@code setActiveConfig}. 지난 연결에서 본 번호가 있으면 그 번호의 모드만
 *   다시 읽어 확인하고(빠른 길, HAL 읽기 3번) 없거나 다르면 표를 읽는다 ({@link ModePick}, 딱 맞는 것을 만나면 멈춘다).
 *   이 사이에는 글자를 만들지 않는다 (로그는 건 뒤에 쓴다). HAL 이 실패하면 {@link #RETRY_NS} 동안은 바로 다시 한다.</li>
 * <li>판정: 0.7초 뒤부터 SF 덤프의 외부 화면 {@code activeMode} 가 건 번호인가. 이겼으면 그대로 둔다. 졌으면 SF 가 아는 처음 모드로
 *   되돌린다 — 패널만 120 이고 SF 가 60 으로 그리면 얻는 것 없이 SF 가 하드웨어 vsync 를 켠 채 주기를 확인하려 든다 (조사 3.5).</li>
 * <li>연결돼 있는 동안은 느리게(25ms) 사라지는지만 본다. 사라지면 1 로.</li>
 * </ol>
 * 상주가 뜰 때 이미 꽂혀 있던 연결은 건드리지 않는다: 연결 뒤의 전환은 SF 가 모른다 (12-05 실기). 번호만 봐 둔다.
 * <p>
 * <b>물러나기</b> (ADR-0075): 이겨 건 연결이 금방 끊기고 다시 붙기를 되풀이하는 모니터에는 절반 주사율을 걸거나 걸지 않는다. 판단은 {@link Backoff}
 * 가 하고, 이 고리는 일이 있을 때 알린다. 물러난 적이 없는 동안 걸기까지의 HAL 호출과 차례는 물러나기가 없을 때와 같다.
 * <p>
 * <b>빠른 폴링과 느린 폴링.</b> 1ms 폴링은 1초에 바인더 호출 1000번이라 모니터가 없는 내내 돌리지 않는다 (12-05 실기: 상주 CPU 11~15%,
 * composer 9.6%). 화면이 생기기 전에 USB 쪽이 먼저 움직이므로 ({@link Hint}, 화면보다 수백 ms 앞), 그 신호가 움직인 때·화면이 사라진 때·
 * 상주가 뜬 때부터 {@link #FAST_WINDOW_NS} 동안만 빠르게 묻고, 나머지는 {@link #SLOW_NS} 마다 신호만 읽는다.
 * <ul>
 * <li>빠르게 가는 때: 신호의 값이 직전과 달라졌거나(무언가 꽂히거나 빠졌다), 모니터가 붙었다고 할 때(그러는 내내).
 *   키보드만 꽂혀 값이 그대로 남아 있는 것은 "달라진 때" 한 번뿐이라 30초 뒤 다시 느려진다.</li>
 * <li>느린 동안에도 놓치지 않게 {@link #SAFETY_NS} 마다 HAL 에 한 번 묻는다. 그렇게 늦게 본 연결에도 경주는 한다.</li>
 * <li>신호를 읽지 못하면 늘 빠르게 묻는다. 신호가 가만있는데 화면이 붙어도 그 뒤로는 믿지 않고 늘 빠르게.</li>
 * </ul>
 */
@NotShown("셸 프로세스의 로그와 디버그 인텐트의 답")
final class RaceLoop {
    /** SurfaceFlinger 가 외부 화면을 지금 어느 모드로 아는가. 외부 화면이 아직 없거나 못 읽으면 null */
    interface Sf { SfDump.ActiveMode externalActiveMode(); }
    interface Clock {
        long nanos();
        /** 폰이 잠든 동안도 가는 시계 (ns): 끊긴 뒤 얼마 만에 다시 붙었는지는 이것으로 잰다. 모니터 없이 잠든 폰에서 {@link #nanos} 는 멈춘다 */
        default long awakeOrAsleep() { return nanos(); }
    }
    /** 화면보다 먼저 오는 신호 (운영은 삼성 폰의 sysfs 두 파일, {@link SamsungPlugHint}) */
    interface Hint {
        /**
         * monitor = 모니터가 붙었다고 한다. raw = 견줄 값 (직전과 다르면 무언가 꽂히거나 빠진 것). text = 로그에 적을 글.
         * who = 모니터가 스스로 말한 값 (일련번호가 들 수 있어 로그에 적지 않는다, {@link Backoff#whoFrom(String)}). 모르면 null
         */
        record Seen(boolean monitor, String raw, String text, String who) { }
        /** 지금 값. 읽지 못하면 null (그 뒤로는 묻지 않는다) */
        Seen look();
    }
    /** 로그 한 줄 (warn = 졌거나 실패), 상태 줄 (마지막 결과: 상주가 파일에 적어 status 가 읽는다) */
    interface Report {
        void log(boolean warn, String line);
        void status(String line);
    }

    static final long MS = 1_000_000;
    /** 연결돼 있는 동안 사라졌는지 보는 간격 */
    static final long PRESENT_NS = 25 * MS;
    /** 걸고 나서 첫 판정까지, 그 뒤 다시 보는 간격, 포기까지 (SF 가 화면을 올리는 데 걸리는 시간) */
    static final long JUDGE_FIRST_NS = 700 * MS, JUDGE_NS = 500 * MS, JUDGE_LIMIT_NS = 6_000 * MS;
    /** HAL 서비스가 없을 때 다시 보기까지 */
    static final long DOWN_NS = 1_000 * MS;
    /** 건 모드가 그대로인지 보는 간격 */
    static final long DRIFT_NS = 1_000 * MS;
    /** 경주 도중 HAL 이 실패하면 화면을 처음 본 뒤 이만큼은 바로 다시 한다 (화면이 막 만들어지는 중일 수 있다. 틈이 길어야 17ms 다) */
    static final long RETRY_NS = 20 * MS;
    /** 빠른 폴링을 이어 가는 시간: 신호가 움직인 뒤 화면이 생기기까지(12-05 실기 0.25~0.8초), 다시 꽂는 손(몇 초)보다 넉넉히 */
    static final long FAST_WINDOW_NS = 30_000 * MS;
    /** 이른 신호를 읽는 간격 (신호가 움직이고 화면이 생기기까지보다 훨씬 짧다) */
    static final long SLOW_NS = 50 * MS;
    /** 느린 폴링에서 HAL 에 묻는 간격: 신호가 틀렸을 때 연결을 영영 못 보는 일이 없게 */
    static final long SAFETY_NS = 1_000 * MS;

    /** 지난 연결에서 본 것: 지금 모드가 이것이면 목표는 이 번호였다 (걸기 전에 그 번호의 모드를 다시 읽어 확인한다) */
    record Guess(int active, HalMode activeMode, int target, HalMode targetMode, int count) { }

    private enum State { ABSENT, JUDGING, PRESENT }

    private final Hal hal;
    private final Sf sf;
    private final Clock clock;
    private final Hint hint;
    private final Report report;
    private final Backoff backoff;
    private final int targetHz;
    private final long pollNs;

    private State state = State.ABSENT;
    private boolean first = true;
    private Guess guess;
    /** 경주 도중의 단계 (HAL 실패를 어디서 났는지 적는다). 경주 밖이면 null */
    private String stage;
    // 이번 연결
    private long connectedAt, judgeUntil, setDoneNs, driftAt;
    /** 이번 연결에서 참을 처음 받은 시각 (경주를 다시 해도 그대로). 화면이 없으면 -1 */
    private long firstSeenAt = -1;
    private int original = -1, set = -1, retries;
    private boolean won, driftSaid;
    /** 이번 연결이 시작된 때 ({@link Clock#awakeOrAsleep}), 건 모드, 이긴 뒤에 본 모니터 지문 (모르면 null) */
    private long realConnectedAt;
    private HalMode setMode;
    private String who;
    // 폴링
    private long lastPollAt = -1, maxGapNs;
    /** 이때까지 빠르게 묻는다. gated 가 거짓이면 뜻이 없다 (늘 빠르게) */
    private long fastUntil;
    /** 이른 신호로 폴링을 늦춰도 된다 (읽을 수 있고, 틀린 적이 없다) */
    private boolean gated = true;
    private boolean fast = true;
    /** 마지막으로 읽은 신호 (gated 일 때만 뜻이 있다) */
    private Hint.Seen seen;
    /** 이번 연결은 느린 폴링 중에 왔다: 신호가 알리지 않았다 (경주가 끝나면 {@link #distrust} 가 따진다) */
    private boolean unannounced;
    private long hintCheckAt, halCheckAt;
    private String lastDown;
    private int wins, losses, failures;

    RaceLoop(Hal hal, Sf sf, Clock clock, Hint hint, Report report, Backoff backoff, int targetHz, long pollNs) {
        this.hal = hal;
        this.sf = sf;
        this.clock = clock;
        this.hint = hint;
        this.report = report;
        this.backoff = backoff;
        this.targetHz = targetHz;
        this.pollNs = pollNs;
    }

    /** 한 번 돈다. 다음에 부를 때까지 쉴 시간 (ns, 0 = 바로) */
    long tick() {
        try {
            long ns;
            switch (state) {
                case ABSENT: ns = absent(); break;
                case JUDGING: ns = judging(); break;
                default: ns = present(); break;
            }
            lastDown = null;
            if (unannounced && state != State.ABSENT) distrust();
            return ns;
        } catch (HalFailure e) {
            return failed(e);
        }
    }

    String tally() { return "이김 " + wins + " · 짐 " + losses + " · 실패 " + failures; }

    // ================= 화면 없음: 폴링 =================
    private long absent() throws HalFailure {
        long before = clock.nanos();
        if (first) return firstLook(before);
        if (gated && !pace(before)) return SLOW_NS;   // 느린 폴링에서 이번에는 HAL 에 묻지 않는다
        boolean c = hal.connected();
        if (!c) return polled(before);
        if (firstSeenAt < 0) {
            firstSeenAt = clock.nanos();
            unannounced = gated && !fast;   // 따지는 것은 건 뒤에 (tick)
        }
        return race(firstSeenAt);
    }

    /** 신호가 가만있어 느리게 묻던 중에 화면이 붙었다. 지금 읽어도 그대로면 이 폰·이 모니터에서는 그 신호를 믿을 수 없다 */
    private void distrust() {
        unannounced = false;
        Hint.Seen s = hint.look();
        if (s != null && moved(s)) {
            seen = s;   // 마지막으로 읽은 뒤(길어야 SLOW_NS) 움직인 것이다
            return;
        }
        ungate("이른 신호가 가만있는데 화면이 붙음 — 그 신호를 믿지 않고 이제부터 늘 빠른 폴링(");
    }

    /** 빠르게 갈 까닭이 되는 값인가: 모니터가 붙었다고 하거나 직전과 다르다 */
    private boolean moved(Hint.Seen s) { return s.monitor() || !s.raw().equals(seen.raw()); }

    /** 이른 신호를 더 쓰지 않는다: 이제부터 늘 빠른 폴링 */
    private void ungate(String why) {
        gated = false;
        fast = true;
        say(true, why + pollNs / 1000 + "us)으로 간다");
    }

    /** 처음 한 번: 이미 꽂혀 있으면 걸지 않는다. 아니면 빠른 폴링으로 시작한다 (꽂는 중이라 화면이 곧 생길 수 있다) */
    private long firstLook(long before) throws HalFailure {
        boolean c = hal.connected();
        first = false;
        seen = hint.look();
        if (seen == null) ungate("이른 신호를 읽지 못함 — 늘 빠른 폴링(");
        hintCheckAt = before + SLOW_NS;
        fastUntil = before + FAST_WINDOW_NS;
        if (c) return alreadyConnected();
        result(false, "기다림: 외부 화면 없음 (목표 " + targetHz + "Hz, 폴링 " + pollNs / 1000 + "us"
                + (gated ? ", " + FAST_WINDOW_NS / MS / 1000 + "초 뒤 느린 폴링 · " + seen.text() : "") + ")");
        return polled(before);
    }

    /** 화면이 없다는 답을 받았다: 다음에 물을 때까지 쉴 시간 */
    private long polled(long before) {
        if (lastPollAt >= 0 && fast) maxGapNs = Math.max(maxGapNs, before - lastPollAt);
        lastPollAt = before;
        firstSeenAt = -1;
        retries = 0;
        return !gated || fast ? pollNs : SLOW_NS;
    }

    /**
     * 빠르게 물을지 느리게 물을지 정한다 (이른 신호는 {@link #SLOW_NS} 마다 읽는다). 이번 tick 에 HAL 에 물으면 true.
     * 경주가 다시 도는 중(firstSeenAt 이 있다)에는 건드리지 않는다.
     */
    private boolean pace(long now) {
        if (firstSeenAt >= 0) return true;
        if (now >= hintCheckAt) {
            hintCheckAt = now + SLOW_NS;
            Hint.Seen s = hint.look();
            if (s == null) {
                lastPollAt = -1;   // 느린 폴링의 간격을 섞지 않는다
                ungate("이른 신호를 읽지 못하게 됨 — 늘 빠른 폴링(");
                return true;
            }
            if (moved(s)) fastUntil = now + FAST_WINDOW_NS;
            seen = s;
        }
        boolean wasFast = fast;
        fast = now < fastUntil;
        if (fast != wasFast) {
            maxGapNs = 0;
            lastPollAt = -1;   // 느린 폴링의 간격을 빠른 폴링의 "가장 긴 간격" 에 섞지 않는다
            say(false, fast ? "빠른 폴링 (" + pollNs / 1000 + "us): 이른 신호가 움직임 (" + seen.text() + ")"
                    : "느린 폴링: " + FAST_WINDOW_NS / MS / 1000 + "초 동안 화면이 없어 이른 신호만 " + SLOW_NS / MS + "ms 마다 읽고 HAL 에는 "
                            + SAFETY_NS / MS / 1000 + "초마다 묻는다 (" + seen.text() + ")");
        }
        if (fast) return true;
        if (now < halCheckAt) return false;
        halCheckAt = now + SAFETY_NS;
        return true;
    }

    /** 상주가 뜰 때 이미 꽂혀 있다: 걸지 않고 번호만 봐 둔다 */
    private long alreadyConnected() throws HalFailure {
        state = State.PRESENT;   // 아래 읽기가 실패해도 이 연결에는 걸지 않는다
        connectedAt = clock.nanos();
        realConnectedAt = clock.awakeOrAsleep();
        guess = learn(hal, targetHz);
        String head = "이미 연결돼 있음: 지금 모드 " + guess.active() + " = " + guess.activeMode().describe() + " — 이 연결은 건드리지 않는다 (연결 뒤 전환은 SF 가 모른다). ";
        if (new ModePick(guess.activeMode(), targetHz).already()) result(false, head + "이미 목표(" + targetHz + "Hz)다");
        else if (guess.target() < 0) result(true, head + noTarget(guess.count()));
        else result(false, head + "다음 연결에 모드 " + guess.target() + " = " + guess.targetMode().describe() + " 를 건다");
        if (backoff.concerned(realConnectedAt)) backoff.present(look(backoff.worthReading(guess.activeMode())));
        return PRESENT_NS;
    }

    /** 표를 읽어 지금 모드와 목표를 본다 (걸지 않는다). 목표가 없으면 target = -1 */
    static Guess learn(Hal hal, int targetHz) throws HalFailure {
        int active = hal.activeConfig();
        HalMode am = hal.mode(active);
        if (am == null) throw new HalFailure("지금 모드(" + active + ")를 HAL 이 모름");
        ModePick pick = new ModePick(am, targetHz);
        int n = hal.configCount();
        for (int i = 0; i < n; i++) {
            if (i != active && pick.offer(i, hal.mode(i))) break;
        }
        return new Guess(active, am, pick.index(), pick.mode(), n);
    }

    // ================= 거짓 → 참: 경주 =================
    /** t0 = 참을 받은 시각. setActiveConfig 까지 글자를 만들지 않는다 */
    private long race(long t0) throws HalFailure {
        connectedAt = t0;
        realConnectedAt = clock.awakeOrAsleep();
        who = null;
        set = -1;
        won = false;
        driftSaid = false;
        stage = "지금 모드 읽기";
        int active = hal.activeConfig();
        HalMode am = hal.mode(active);
        if (am == null) throw new HalFailure("지금 모드(" + active + ")를 HAL 이 모름");
        original = active;
        ModePick pick = new ModePick(am, targetHz);
        if (pick.already()) {
            stage = null;
            state = State.PRESENT;
            backoff.forget();
            backoff.normal();
            result(false, head(t0, active, am) + " — 이미 목표(" + targetHz + "Hz)라 걸지 않는다");
            return PRESENT_NS;
        }
        stage = "모드 고르기";
        int target = -1, reads = 2, count = -1;
        HalMode tm = null;
        String mine = null;
        Backoff.Plan held = null;
        if (backoff.concerned(realConnectedAt)) {   // 물러난 모니터가 있거나 방금 못 버텼을 때만
            mine = look(backoff.worthReading(am));
            held = backoff.plan(mine);
        }
        if (held != null) {
            if (held.seeksHalf()) {
                count = hal.configCount();
                reads++;
                for (int i = 0; i < count && target < 0; i++) {
                    if (i == active) continue;
                    reads++;
                    HalMode m = hal.mode(i);
                    if (held.fits(m, am)) {
                        target = i;
                        tm = m;
                    }
                }
            }
            if (target < 0) return stay(t0, active, am, held, mine);
        }
        Guess g = held == null ? guess : null;
        if (g != null && g.target() >= 0 && g.active() == active && g.activeMode().equals(am)) {
            HalMode again = hal.mode(g.target());
            reads++;
            if (g.targetMode().equals(again)) {
                target = g.target();
                tm = again;
            }
        }
        if (target < 0) {
            count = hal.configCount();
            reads++;
            for (int i = 0; i < count; i++) {
                if (i == active) continue;
                reads++;
                if (pick.offer(i, hal.mode(i))) break;
            }
            target = pick.index();
            tm = pick.mode();
        }
        if (target < 0) {
            stage = null;
            state = State.PRESENT;
            guess = new Guess(active, am, -1, null, count);
            backoff.forget();
            backoff.normal();
            result(true, head(t0, active, am) + " — 목표 없음: " + noTarget(count));
            return PRESENT_NS;
        }
        long tPicked = clock.nanos();
        stage = "setActiveConfig";
        hal.setActiveConfig(target);
        long tSet = clock.nanos();
        stage = null;
        int back;
        try {
            back = hal.activeConfig();
        } catch (HalFailure e) {
            back = -1;   // 걸기는 됐다: 판정은 SF 덤프로 한다
        }
        // 여기부터는 급하지 않다
        setMode = tm;
        if (held == null) {
            guess = new Guess(active, am, target, tm, count);   // 절반은 봐 두지 않는다: 다른 모니터의 빠른 길에 쓰이면 안 된다
            backoff.normal();
        } else if (backoff.took(held, mine, am, tm)) say(true, fell(tm));
        else say(false, "물러난 모니터 (" + targetHz + "Hz 를 버티지 못했다): " + tm.describe() + " 를 건다");
        setDoneNs = tSet - t0;
        String line = head(t0, active, am) + " · 목표 모드 " + target + " = " + tm.describe()
                + " (" + (count < 0 ? "빠른 길" : "표 " + count + "개") + ", HAL 읽기 " + reads + "번, +" + ms(tPicked - t0) + ")"
                + " · setActiveConfig 끝 +" + ms(setDoneNs) + " · 되읽기 " + (back < 0 ? "못 함" : "모드 " + back)
                + (retries > 0 ? " · HAL 실패로 다시 " + retries + "번" : "");
        // 되읽은 번호가 달라도 판정으로 간다: SF 가 무엇으로 읽었는지 봐야 되돌릴지 정한다
        if (back >= 0 && back != target) say(true, "setActiveConfig 뒤에 되읽은 모드가 " + back + " (건 것은 " + target + ") — 판정은 그대로 한다 · " + line);
        else say(false, line);
        set = target;
        state = State.JUDGING;
        judgeUntil = t0 + JUDGE_LIMIT_NS;
        return JUDGE_FIRST_NS;
    }

    /** 물러난 모니터에 걸 절반도 없다: 걸지 않고 모니터의 선호 모드로 둔다 */
    private long stay(long t0, int active, HalMode am, Backoff.Plan held, String mine) {
        stage = null;
        state = State.PRESENT;
        if (backoff.took(held, mine, am, null)) say(true, fell(null));
        result(false, head(t0, active, am) + " — 물러난 모니터 (" + targetHz + "Hz 를 버티지 못했다): 걸지 않고 모니터의 선호 모드로 붙는다");
        return PRESENT_NS;
    }

    private String fell(HalMode half) {
        return "물러남: 이겨 건 연결이 " + Backoff.HOLD_NS / MS / 1000 + "초 안에 끊기고 다시 붙기를 이어서 " + Backoff.LIMIT + "번 — 이 모니터에는 이제부터 "
                + (half == null ? "걸지 않는다" : targetHz + "Hz 대신 " + half.describe() + " 를 건다") + " ('다시 시도' 나 목표를 바꾸면 지운다)";
    }

    /**
     * 지금 붙은 모니터의 지문. 모니터가 스스로 말한 값이 먼저고, 못 읽는 폰에서는 모드 표로 만든다.
     *
     * @param table 표를 읽어서라도 볼지
     * @return 지문, 모르면 null
     */
    private String look(boolean table) throws HalFailure {
        Hint.Seen s = hint.look();
        String w = s == null ? null : Backoff.whoFrom(s.who());
        if (w != null || !table) return w;
        java.util.List<HalMode> all = new java.util.ArrayList<>();
        int n = hal.configCount();
        for (int i = 0; i < n; i++) all.add(hal.mode(i));
        return Backoff.whoFrom(all);
    }

    /** 이긴 뒤 (급하지 않다): 누구인지 봐 두고, 앞 연결이 금방 끊겼으면 센다 */
    private void remember() {
        try {
            who = look(true);
        } catch (HalFailure e) {
            who = null;   // 이번 연결은 세지 않는다
        }
        int n = backoff.won(who);
        if (n > 0) say(true, "못 버팀 " + n + "번: 이겨 건 앞 연결이 " + Backoff.HOLD_NS / MS / 1000 + "초 안에 끊기고 같은 모니터가 다시 붙음 (이어서 " + Backoff.LIMIT + "번이면 물러난다)");
    }

    /**
     * 모니터가 목표의 모드를 내놓지 않는다 (설정 monitorHz 가 144·커스텀인데 모니터에 없다): 걸지 않고, 모니터는 선호 모드
     * (연결 순간의 모드)로 붙는다. 목표에서 {@value ModePick#TOLERANCE_HZ}Hz 넘게 벗어난 모드는 고르지 않는다 ({@link ModePick})
     */
    private String noTarget(int count) {
        return "같은 해상도에 " + targetHz + "Hz(±" + (int) ModePick.TOLERANCE_HZ + "Hz) 모드가 없다 (모드 " + count + "개) — 걸지 않고 모니터의 선호 모드로 붙는다";
    }

    private String head(long t0, int active, HalMode am) {
        return "연결 감지 (" + (!gated || fast ? "" : "느린 폴링, ") + "직전 폴링 " + (lastPollAt < 0 ? "없음" : ms(t0 - lastPollAt) + " 전")
                + (!gated || fast ? ", 그동안 가장 긴 폴링 간격 " + ms(maxGapNs) : "") + ")"
                + " · 지금 모드 " + active + " = " + am.describe();
    }

    // ================= 판정 =================
    private long judging() throws HalFailure {
        if (!hal.connected()) return gone(true, "판정 전에 화면이 사라짐");
        SfDump.ActiveMode m = sf.externalActiveMode();
        if (m == null) {
            if (clock.nanos() < judgeUntil) return JUDGE_NS;
            state = State.PRESENT;
            result(true, "판정 못 함: " + JUDGE_LIMIT_NS / MS / 1000 + "초 안에 SurfaceFlinger 덤프에서 외부 화면의 activeMode 를 못 읽음 — 모드 " + set + " 는 그대로 둔다");
            return PRESENT_NS;
        }
        state = State.PRESENT;   // 아래 되돌리기가 실패해도 판정을 되풀이하지 않는다
        String sees = "모드 " + m.hwcId() + " (" + m.resolution() + " " + String.format(Locale.ROOT, "%.2f", m.hz()) + "Hz)";
        if (m.hwcId() == set) {
            wins++;
            won = true;
            driftAt = clock.nanos() + DRIFT_NS;
            result(false, "이김: SurfaceFlinger 가 모니터를 " + sees + " 로 읽음 (setActiveConfig 는 연결 감지 +" + ms(setDoneNs) + " 에 끝남) · " + tally());
            remember();
            return PRESENT_NS;
        }
        losses++;
        backoff.forget();
        String line = "짐: SurfaceFlinger 는 모니터를 " + sees + " 로 읽음 (setActiveConfig 는 연결 감지 +" + ms(setDoneNs) + " 에 끝남, 늦었다)";
        set = -1;
        String undo;
        if (m.hwcId() != original) undo = "SF 의 모드가 처음 모드 " + original + " 와 달라 그대로 둠";
        else if (hal.activeConfig() == original) undo = "HAL 의 모드는 이미 " + original;
        else {
            hal.setActiveConfig(original);
            undo = "모드 " + original + " 로 되돌림";
        }
        result(true, line + " · " + undo + " · " + tally());
        return PRESENT_NS;
    }

    // ================= 연결돼 있음 =================
    private long present() throws HalFailure {
        if (!hal.connected()) return gone(false, "화면이 사라짐");
        if (won && !driftSaid && clock.nanos() >= driftAt) {
            driftAt = clock.nanos() + DRIFT_NS;
            int a = hal.activeConfig();
            if (a != set) {
                driftSaid = true;
                say(true, "걸어 둔 모드 " + set + " 가 " + a + " 로 바뀌어 있음 (화면이 다시 만들어진 것을 놓쳤거나 누가 바꿨다)");
            }
        }
        return PRESENT_NS;
    }

    private long gone(boolean warn, String what) {
        long now = clock.nanos(), real = clock.awakeOrAsleep();
        backoff.gone(real, real - realConnectedAt, won ? who : null, setMode);
        say(warn, what + " (연결 " + String.format(Locale.ROOT, "%.1f", (now - connectedAt) / 1e9) + "초)");
        state = State.ABSENT;
        set = -1;
        won = false;
        firstSeenAt = -1;
        retries = 0;
        lastPollAt = now;
        maxGapNs = 0;
        // 다시 꽂는 손·모니터 전원을 껐다 켜는 동안: 빠르게
        fastUntil = now + FAST_WINDOW_NS;
        fast = true;
        return pollNs;
    }

    // ================= 실패 · 글 =================
    private long failed(HalFailure e) {
        if (stage != null) {
            String at = stage;
            stage = null;
            if (clock.nanos() - firstSeenAt < RETRY_NS) {
                retries++;
                return 0;   // 상태는 그대로(화면 없음): 바로 다시 물어 참이면 경주를 다시 한다
            }
            // 이번 연결은 끝. 화면이 사라질 때까지 기다린다
            failures++;
            backoff.forget();
            set = -1;
            state = State.PRESENT;
            result(true, "실패: " + e.why + " (단계: " + at + ", " + RETRY_NS / MS + "ms 동안 다시 " + retries + "번) · " + tally());
            return PRESENT_NS;
        }
        if (!e.why.equals(lastDown)) {
            lastDown = e.why;
            result(true, "HAL 을 부르지 못함: " + e.why + (state == State.ABSENT ? " — " + DOWN_NS / MS / 1000 + "초마다 다시 본다" : ""));
        }
        // 화면이 있던 중이면 느려지지 않는다: 사라지는 순간을 놓치면 다음 연결의 틈도 놓친다
        return state == State.ABSENT ? DOWN_NS : PRESENT_NS;
    }

    private void say(boolean warn, String line) { report.log(warn, line); }

    /** 로그와 상태 줄 둘 다 */
    private void result(boolean warn, String line) {
        report.log(warn, line);
        report.status(line);
    }

    static String ms(long ns) { return String.format(Locale.ROOT, "%.2fms", ns / 1e6); }
}
