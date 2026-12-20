package io.github.gjaku1031.pocketop.input;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;

/**
 * 마우스 지연 재기: 마우스 이동 하나가 들어온 때부터 그 이동을 반영한 커서가 모니터에 표시될 때까지를 단계로 나눠 적는다.
 * <pre>
 * 사건   커널이 그 이동에 찍은 시각 (MotionEvent 의 사건 시각)
 * 받음   Pocketop 의 메인 스레드가 그 사건을 받은 때. 안드로이드가 이동을 폰 박자에 모아 넘기는 시간이 "사건→받음" 에 든다
 * 내보냄 커서 갱신을 내보낸 때. 커서 레이어면 자리 트랜잭션을 보낸 때, 오버레이면 모니터 창을 다시 그리라고 한 때
 * 표시   그 갱신이 든 합성이 모니터에 표시된 때: 같은 트랜잭션의 완료 소식이 주는 present fence (안드로이드 15), 또는
 *        같은 트랜잭션에 갈아 끼운 버퍼의 release fence (ADR-0019 와 같은 신호, {@code debug mouse probe swap})
 * </pre>
 * 이동마다 그 뒤의 Pocketop 커서 자리도 적는다 ({@link #done}): 커서는 늘 그 자리에 그린다 (커서 예측은 뺐다: 보이는 자리와 클릭이 가는 자리가 같게). 분석
 * (tools/debug/mouse-lag.py)이 박자마다 화면에 나간 자리를 되살려 흔들림을 재고, 버튼이 바뀐 때의 자리({@link #buttons})와 그 순간
 * 화면에 보인 자리를 견준다 (클릭 자리 = 보이는 자리).
 * 트랜잭션 완료 소식으로 잴 때는 커서 레이어로 나간 자리마다 잰다 ({@link #probeGap} 0): 소식이 주는 "집힌 시각" 이 같은 것끼리가 한
 * 합성이라, 박자마다 모니터에 실제로 나간 자리(그 합성의 마지막 자리)를 어림 없이 안다 (기록의 latch_ns).
 * 버퍼를 갈아 끼워 잴 때는 이동마다 재지 않는다: {@link #PROBE_GAP_NS} 보다 촘촘히 하지 않는다. 한 합성에 버퍼가 여럿 오면
 * SurfaceFlinger 는 마지막 것만 올리고 앞의 것은 버리는데, 표시 fence 는 그 가운데 첫 갈아 끼우기가 받고 나머지는 "fence 없음" 을
 * 받는다 (올린 버퍼의 fence 를 그 앞 버퍼가 놓일 때 받기 때문이다, {@code BufferLayer}). 그래서 fence 가 없는 표본은 바로 앞에
 * 표시 시각을 받은 표본과 같은 합성으로 본다 — 그 시각이 제 내보냄보다 뒤일 때만.
 * <p>
 * 안드로이드 클래스를 쓰지 않는다 (단위 테스트). 이동은 메인 스레드에서, 표시 시각은 fence 를 기다리는 스레드에서 온다.
 */
@NotShown("디버그 인텐트의 답과 로그")
public final class MouseLag implements MouseController.Trace {
    /**
     * 커서 갱신이 나간 길: 커서 레이어 (재는 길은 이것 하나다). 모니터 창(오버레이)에 그리던 길의 'O' 는 지웠고,
     * 요약의 path 설명과 tools/debug/mouse-lag.py 는 옛 기록을 읽으려고 그 표기를 그대로 둔다
     */
    public static final char LAYER = 'L';
    /**
     * 표시 시각을 재는 표본 사이의 최소 간격. 60Hz 박자(16.6ms) 하나에 많아야 둘, 120Hz(8.3ms)에 하나다: 버퍼 세 장을 돌려 쓰는
     * 레이어가 지금 화면에 올라가 있는 장을 다시 올리지 않는다
     */
    public static final long PROBE_GAP_NS = 8_400_000L;
    /** fence 가 어땠나 ({@link #shown} 의 state): 신호된 시각을 받음 · fence 없음 · 닫힌 fence · 기다려도 신호되지 않음 · 읽다 실패 */
    public static final char FENCE_OK = 'v', FENCE_NONE = 'n', FENCE_INVALID = 'i', FENCE_PENDING = 'p', FENCE_ERROR = 'e';
    /** 기록 상한: 1000Hz 마우스로 두 분 */
    static final int MAX_SAMPLES = 120_000;

    /** 표본 하나 = 받은 이동 하나 */
    private static final class Sample {
        boolean real;
        int batch;
        long oldestNs, eventNs, handleNs, applyNs;
        /** 0 = 커서 갱신이 나가지 않았다 (커서가 움직이지 않았다: 화면 끝, 숨은 커서) */
        char path;
        /** 표시 시각을 재려고 버퍼를 갈아 끼웠다 */
        boolean probed;
        /** fence 가 준 시각. 0 = 아직, 음수 = fence 없음(버려진 버퍼)·신호되지 않음 */
        long fenceNs;
        /**
         * 트랜잭션 완료 소식이 준 것: 그 트랜잭션이 든 합성을 SurfaceFlinger 가 집은 시각 (0 = 모름: 버퍼 갈아 끼우기로 쟀다,
         * 소식이 아직), 소식을 받은 때, fence 가 어땠나 (FENCE_*, 0 = 소식이 아직)
         */
        long latchNs, ackNs;
        char fence;
        /** 이동 뒤의 Pocketop 커서 자리 (모니터 px, 모르면 NaN) */
        float x = Float.NaN, y = Float.NaN;
        /** 이동이 아니라 버튼 상태가 바뀐 줄: 바뀐 뒤의 버튼 상태 (MotionEvent.BUTTON_*). 이동 줄은 -1 */
        int buttons = -1;
    }

    private final LongSupplier nanoTime;
    private final List<Sample> samples = new ArrayList<>();
    private volatile boolean recording;
    private String conditions = "";
    private long startNs, lastProbeNs;
    /** 표시 시각을 재는 표본 사이의 최소 간격 ({@link #probeGap}) */
    private long probeGapNs = PROBE_GAP_NS;
    /** 지금 처리 중인 이동 (없으면 -1): 그 처리 안에서 나간 커서 갱신만 그 이동의 것으로 적는다 */
    private int open = -1;
    private int dropped;

    /**
     * 기록하지 않는 상태로 만든다.
     *
     * @param nanoTime 받음·내보냄을 찍는 시계 (CLOCK_MONOTONIC ns, 커널의 사건 시각과 같은 시계)
     */
    public MouseLag(LongSupplier nanoTime) { this.nanoTime = nanoTime; }

    /**
     * 기록을 시작한다 (하던 기록은 버린다).
     *
     * @param conditions 기록 머리에 적을 조건 한 줄
     */
    public synchronized void start(String conditions) {
        samples.clear();
        this.conditions = conditions;
        startNs = nanoTime.getAsLong();
        lastProbeNs = 0;
        open = -1;
        dropped = 0;
        recording = true;
    }

    /**
     * 표시 시각을 재는 표본 사이의 최소 간격 (ns). 버퍼를 갈아 끼워 재면 {@link #PROBE_GAP_NS}, 트랜잭션 완료 소식으로 재면 0
     * (커서 레이어로 나간 자리마다: 버퍼를 건드리지 않아 촘촘히 재도 서로 덮지 않는다)
     *
     * @param ns 최소 간격 (ns, 음수는 0 으로)
     */
    public synchronized void probeGap(long ns) { probeGapNs = Math.max(0, ns); }

    /** @return 기록하는 중인가 (잠그지 않고 읽는다: 재지 않을 때 이동마다 바로 돌아가게) */
    public boolean recording() { return recording; }

    @Override public void moved(long eventNs, long oldestNs, int batch, boolean real) {
        if (!recording) return;
        synchronized (this) {
            if (!recording) return;
            if (samples.size() >= MAX_SAMPLES) { dropped++; open = -1; return; }
            Sample s = new Sample();
            s.real = real;
            s.batch = batch;
            s.oldestNs = oldestNs;
            s.eventNs = eventNs;
            s.handleNs = nanoTime.getAsLong();
            open = samples.size();
            samples.add(s);
        }
    }

    @Override public void done(float x, float y) {
        if (!recording) return;
        synchronized (this) {
            if (open >= 0) {
                Sample s = samples.get(open);
                s.x = x;
                s.y = y;
            }
            open = -1;
        }
    }

    @Override public void buttons(long eventNs, int buttons, float x, float y) {
        if (!recording) return;
        synchronized (this) {
            if (samples.size() >= MAX_SAMPLES) { dropped++; return; }
            Sample s = new Sample();
            s.real = true;
            s.eventNs = s.oldestNs = eventNs;
            s.handleNs = nanoTime.getAsLong();
            s.buttons = buttons;
            s.x = x;
            s.y = y;
            samples.add(s);
        }
    }

    /** @return 처리 중인 이동이 있고 그 커서 갱신이 아직 나가지 않았는가 ({@link #applied} 를 부를 만하다) */
    public boolean pending() {
        if (!recording) return false;
        synchronized (this) { return open >= 0 && samples.get(open).path == 0; }
    }

    /**
     * 처리 중인 이동의 커서 갱신을 지금 path 로 내보낸다. 표시 시각을 잴 표본이면 그 번호 — 부른 쪽이 같은 트랜잭션에 버퍼를
     * 갈아 끼우고 fence 의 시각을 {@link #shown} 으로 알린다.
     *
     * @param path 내보낸 길의 표기 ({@link #LAYER}, 기록의 path 칸)
     * @return 표시 시각을 잴 표본의 번호. 재지 않는 표본·처리 중인 이동이 없음·이미 내보냄이면 -1
     */
    public int applied(char path) {
        if (!recording) return -1;
        synchronized (this) {
            int id = open;
            if (id < 0 || samples.get(id).path != 0) return -1;
            Sample s = samples.get(id);
            s.path = path;
            s.applyNs = nanoTime.getAsLong();
            if (s.applyNs - lastProbeNs < probeGapNs) return -1;
            lastProbeNs = s.applyNs;
            s.probed = true;
            return id;
        }
    }

    /**
     * 표본 id 의 버퍼가 모니터에 표시된 시각을 적는다 (버퍼 갈아 끼우기로 잴 때).
     *
     * @param id {@link #applied} 가 준 번호
     * @param ns 표시된 시각 (ns). fence 가 없거나 신호되지 않았으면 0 이하
     */
    public void shown(int id, long ns) {
        shown(id, ns, 0, 0, ns > 0 ? FENCE_OK : FENCE_NONE);
    }

    /**
     * 표본 id 의 트랜잭션 완료 소식을 적는다.
     *
     * @param id      {@link #applied} 가 준 번호
     * @param ns      그 합성이 모니터에 표시된 시각 (ns, fence 가 없거나 신호되지 않았으면 0 이하)
     * @param latchNs SurfaceFlinger 가 그 합성을 집은 시각 (ns, 모르면 0 이하)
     * @param ackNs   소식을 받은 때 (ns)
     * @param fence   fence 가 어땠나 (FENCE_*)
     */
    public synchronized void shown(int id, long ns, long latchNs, long ackNs, char fence) {
        if (id < 0 || id >= samples.size()) return;
        Sample s = samples.get(id);
        s.fenceNs = ns > 0 ? ns : -1;
        s.latchNs = Math.max(0, latchNs);
        s.ackNs = ackNs;
        s.fence = fence;
    }

    /** 이동을 더 적지 않는다. 이미 내보낸 표본의 표시 시각은 {@link #finish} 까지 받는다 */
    public synchronized void stop() {
        recording = false;
        open = -1;
    }

    /**
     * 기록을 끝내고 결과를 낸다. 그 뒤의 이동은 적지 않는다.
     *
     * @return 끝난 기록 (원시 표와 요약)
     */
    public synchronized Result finish() {
        recording = false;
        open = -1;
        Result r = new Result(conditions, startNs, nanoTime.getAsLong(), dropped);
        long lastDirect = 0;
        for (int i = 0; i < samples.size(); i++) {
            Sample s = samples.get(i);
            long shown = 0;
            char how = '-';
            if (s.probed) {
                if (s.fenceNs > 0 && s.fenceNs >= s.applyNs) {
                    shown = lastDirect = s.fenceNs;
                    how = 'D';
                } else if (s.fenceNs <= 0 && lastDirect > s.applyNs) {
                    // 같은 합성에 앞서 갈아 끼운 버퍼가 표시 fence 를 받았다 (클래스 주석)
                    shown = lastDirect;
                    how = 'S';
                } else {
                    how = '?';
                }
            }
            r.add(i, s, shown, how);
        }
        samples.clear();
        return r;
    }

    /** 끝난 기록: 원시 표(TSV)와 요약 한 줄 */
    public static final class Result {
        private final String conditions;
        private final long startNs, endNs;
        private final int dropped;
        private final List<String> rows = new ArrayList<>();
        private int real, synthetic, probed, same, unknown, presses;
        private final Stat wait = new Stat(), work = new Stat(), show = new Stat(), total = new Stat();

        private Result(String conditions, long startNs, long endNs, int dropped) {
            this.conditions = conditions;
            this.startNs = startNs;
            this.endNs = endNs;
            this.dropped = dropped;
        }

        private void add(int seq, Sample s, long shown, char how) {
            if (s.buttons >= 0) {
                // 버튼 줄: 단계마다의 지연에는 넣지 않는다. batch 칸에 바뀐 뒤의 버튼 상태
                presses++;
                rows.add(seq + "\t3\t" + s.buttons + "\t" + s.oldestNs + "\t" + s.eventNs + "\t" + s.handleNs + "\t-\t0\t0\t-"
                        + "\t" + px(s.x) + "\t" + px(s.y) + "\t" + px(s.x) + "\t" + px(s.y) + "\t0" + ack(s));
                return;
            }
            if (s.real) real++; else synthetic++;
            if (s.real) wait.add(s.handleNs - s.eventNs);
            if (s.path != 0) work.add(s.applyNs - s.handleNs);
            if (how == 'D' || how == 'S') {
                probed++;
                if (how == 'S') same++;
                show.add(shown - s.applyNs);
                // 원 그리기의 사건 시각은 그 박자의 시각이라 입력이 기다린 시간이 없다: 받은 때부터 센다
                total.add(shown - (s.real ? s.eventNs : s.handleNs));
            } else if (how == '?') {
                unknown++;
            }
            rows.add(seq + "\t" + (s.real ? 1 : 0) + "\t" + s.batch + "\t" + s.oldestNs + "\t" + s.eventNs + "\t" + s.handleNs + "\t"
                    + (s.path == 0 ? '-' : s.path) + "\t" + s.applyNs + "\t" + shown + "\t" + how
                    + "\t" + px(s.x) + "\t" + px(s.y) + "\t" + px(s.x) + "\t" + px(s.y) + "\t0" + ack(s));
        }

        /** 트랜잭션 완료 소식의 세 칸: 집힌 시각, 소식을 받은 때, fence 가 어땠나 (없으면 0 0 -) */
        private static String ack(Sample s) {
            return "\t" + s.latchNs + "\t" + s.ackNs + "\t" + (s.fence == 0 ? '-' : s.fence);
        }

        /** 자리 한 칸 (소수 한 자리, 없으면 -) */
        private static String px(float v) { return Float.isNaN(v) ? "-" : String.format(Locale.US, "%.1f", v); }

        /** @return 받은 이동 수 (진짜 마우스 + 원 그리기) */
        public int moves() { return real + synthetic; }

        /** @return 원시 기록 줄들 (tools/debug/mouse-lag.py 가 읽는다). 시각은 모두 CLOCK_MONOTONIC ns, 없는 값은 0 */
        public List<String> tsv() {
            List<String> out = new ArrayList<>();
            out.add("# pocketop mouse lag v5");
            out.add("# 조건: " + conditions);
            out.add(String.format(Locale.US, "# 기록 %.1f초, 이동 %d (진짜 %d · 원 그리기 %d), 상한을 넘겨 버린 이동 %d",
                    (endNs - startNs) / 1e9, moves(), real, synthetic, dropped));
            out.add("# real: 1 진짜 마우스 · 0 원 그리기 · 3 버튼이 바뀜 (batch 칸 = 바뀐 뒤의 버튼 상태, x y = 클릭이 간 자리)"
                    + " | path: L 커서 레이어 · O 오버레이(모니터 창) · - 커서 갱신 없음 | how: D fence 를 직접 받음 · S 앞 표본과 같은 합성 · ? 못 잼 · - 재지 않음"
                    + " | x y: 이동 뒤의 Pocketop 커서 자리 (모니터 px, 없으면 -) · drawn: 그린 자리 = x y, target: 0 (커서 예측을 뺀 뒤로 옛 기록과 열만 맞춘다, #256)"
                    + " | latch: 트랜잭션 완료 소식의 집힌 시각 (같은 값 = 같은 합성, 0 = 모름) · ack: 소식을 받은 때 · fence: v 신호됨 · n 없음 · i 닫힘 · p 신호 안 됨 · e 실패 · - 소식 없음");
            out.add("seq\treal\tbatch\toldest_ns\tevent_ns\thandle_ns\tpath\tapply_ns\tshown_ns\thow\tx\ty\tdrawn_x\tdrawn_y\ttarget_ns\tlatch_ns\tack_ns\tfence");
            out.addAll(rows);
            return out;
        }

        /** @return 요약 한 줄 (logcat 의 답) */
        public String summary() {
            if (moves() == 0) return "이동 0 — 기록하는 동안 마우스가 움직이지 않았다 (마우스 잡기가 켜져 있나, 원 그리기를 같이 보냈나)";
            return "이동 " + moves() + " (진짜 " + real + " · 원 그리기 " + synthetic + "), 표시 시각 잰 것 " + probed
                    + " (같은 합성 " + same + " · 못 잼 " + unknown + ")"
                    + (presses > 0 ? ", 버튼 바뀜 " + presses : "")
                    + (dropped > 0 ? ", 상한을 넘겨 버린 이동 " + dropped : "")
                    + " | 사건→받음 " + wait + " | 받음→내보냄 " + work + " | 내보냄→모니터 표시 " + show
                    + " | " + (real > 0 ? "사건" : "받음") + "→모니터 표시 " + total;
        }
    }

    /** 평균과 최대 (ms) */
    private static final class Stat {
        private long n, sum, max = Long.MIN_VALUE;

        void add(long ns) {
            n++;
            sum += ns;
            if (ns > max) max = ns;
        }

        @Override public String toString() {
            if (n == 0) return "표본 없음";
            return String.format(Locale.US, "평균 %.1f · 최대 %.1f ms", sum / (double) n / 1e6, max / 1e6);
        }
    }
}
