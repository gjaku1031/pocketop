package io.github.gjaku1031.pocketop.moonlight;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.Locale;

/**
 * 프레임 흐름 기록 (#135): 스트림 프레임 하나가 스트림 PC 에서 화면으로 나가기까지의 시각을 프레임마다 적어 둔다.
 * 끊김이 어느 단계에서 생겼는지 가르는 데 쓴다:
 * <ul>
 * <li>스트림 PC — PC 가 프레임에 찍은 시각의 간격이 벌어졌다 (캡처·인코더가 한 장을 건너뜀). 또는 찍고 나서 보내기까지가 늘었다
 * <li>망 — PC 는 고르게 보냈는데 받은 간격이 벌어졌다가 몰린다
 * <li>디코더·줄 — 디코더에 넣었는데 화면으로 보내지 않았거나 늦게 보냈다 (균형 페이싱은 박자를 기다리는 줄이 여기 든다).
 *     디코더가 자리를 내주지 않아 넣지 못하고 기다린 것도 여기다: 그동안 패킷을 받지 못해 다음 장이 늦게 받은 것으로 보인다 (F-105)
 * </ul>
 * 화면으로 보낸 뒤의 일(SurfaceFlinger 가 한 박자에 두 장을 받아 앞의 것을 버림, 한 박자 늦게 표시)은 여기서 보이지 않는다.
 * 코덱의 표시 소식(MediaCodec.OnFrameRenderedListener)은 S24U 에서 실제 표시 시각이 아니라 요청한 시각을 되돌려 주어
 * 쓰지 않는다 (docs/FINDINGS.md F-22). 표시 쪽은 SurfaceFlinger 통계로 본다 (tools/debug/moon-frames.sh).
 * <p>
 * 요청한 fps 로 최근 68초만 둔다 ({@link #capacityFor}). 적는 쪽은 수신 스레드와 프레임을 화면으로 보내는 스레드, 읽는 쪽은 통계 스레드와 메인이라
 * 잠그되, 잠금 안에서는 배열만 건드린다 (세고 글로 만드는 일은 복사본으로 밖에서 한다: 프레임을 적는 쪽이 기다리지 않게).
 * 시각은 인자로만 받고 안드로이드 클래스를 쓰지 않는다 (단위 테스트). 진짜 시각을 넣는 곳은 {@link AndroidStreamEngine}.
 */
@NotShown("디버그 인텐트의 답과 로그")
final class FrameTrace {
    /** 60fps 에서 간직하는 프레임 수 (68초). 더 빠른 스트림은 fps 에 비례해 늘린다 ({@link #capacityFor}) */
    static final int CAPACITY_AT_60 = 4096;

    /**
     * 요청한 fps 로 68초를 간직하는 칸 수 (#270: 60fps 기준 4096장이면 120fps 에서 34초뿐이라 moon-frames.sh 60 이 34초만 봤다).
     * 60fps 이하는 4096. 한 장에 64바이트(long 7개 + int 2개): 60fps 256KiB, 120fps 512KiB, 240fps 1MiB
     */
    static int capacityFor(int fps) {
        return (int) Math.max(CAPACITY_AT_60, ((long) CAPACITY_AT_60 * fps + 59) / 60);
    }

    /** 간직하는 프레임 수 ({@link #capacityFor}) */
    final int capacity;
    /** 스트림 한 프레임의 길이. 간격이 이것의 1.5배 이상이면 "긴 것", 절반 이하면 "몰림" */
    private final long frameNs;
    /** {@link #streamCadence} 가 답하려면 있어야 하는 번호가 이어진 프레임 수: 요청한 fps 로 {@value #STEADY_SECONDS}초 */
    private final int steadyRun;
    /** {@link #netHoles} 가 보는 최근 프레임 수: 요청한 fps 로 {@value WifiNap#WINDOW_SECONDS}초 */
    private final int netRun;
    private final long[] pts;
    private final int[] frame;
    /** PC 가 찍고 나서 보내기까지 쓴 시간 (0.1ms). PC 가 알려 주지 않으면 0 */
    private final int[] hostTenthMs;
    private final long[] pcMs;
    private final long[] receivedMs;
    private final long[] queuedNs;
    private final long[] releasedNs;
    /** 자체 페이서가 정한 박자 (#173·#217): SurfaceFlinger 가 집는 시각과 그 박자의 표시 시각. 없으면 0 */
    private final long[] latchNs, presentNs;
    /** 지금까지 적은 프레임 수. n 번째 프레임은 n % capacity 자리에 있다 */
    private long count;

    FrameTrace(int fps) {
        frameNs = 1_000_000_000L / Math.max(1, fps);
        steadyRun = STEADY_SECONDS * Math.max(1, fps);
        netRun = WifiNap.WINDOW_SECONDS * Math.max(1, fps);
        capacity = capacityFor(fps);
        pts = new long[capacity];
        frame = new int[capacity];
        hostTenthMs = new int[capacity];
        pcMs = new long[capacity];
        receivedMs = new long[capacity];
        queuedNs = new long[capacity];
        releasedNs = new long[capacity];
        latchNs = new long[capacity];
        presentNs = new long[capacity];
    }

    /**
     * 프레임을 디코더에 넣는다. ptsUs 는 디코더에 준 타임스탬프(화면으로 보낼 때 이것으로 프레임을 찾는다, 늘 커진다)이자 패킷을 다 모은
     * 시각이다 (nowNs 와 같은 시계). pcMs 는 스트림 PC 가 그 프레임에 찍은 시각(PC 시계), hostTenthMs 는 PC 가 찍고 나서 보내기까지
     * 쓴 시간(0.1ms, 모르면 0), receivedMs 는 첫 패킷을 받은 시각
     */
    synchronized void queued(long ptsUs, int frameNumber, long pcMs, int hostTenthMs, long receivedMs, long nowNs) {
        int i = (int) (count++ % capacity);
        pts[i] = ptsUs;
        frame[i] = frameNumber;
        this.pcMs[i] = pcMs;
        this.hostTenthMs[i] = hostTenthMs;
        this.receivedMs[i] = receivedMs;
        queuedNs[i] = nowNs;
        releasedNs[i] = 0;
        latchNs[i] = presentNs[i] = 0;
    }

    /** 최근 것부터 거슬러 타임스탬프가 ptsUs 인 프레임의 자리. 없으면 -1 (타임스탬프가 늘 커지니 더 작은 것을 만나면 없는 것이다) */
    private int find(long ptsUs) {
        long kept = Math.min(count, capacity);
        for (long back = 1; back <= kept; back++) {
            int i = (int) ((count - back) % capacity);
            if (pts[i] == ptsUs) return i;
            if (pts[i] < ptsUs) return -1;
        }
        return -1;
    }

    /**
     * 스트림 PC 가 그 프레임에 찍은 시각 (ns, PC 의 시계). 모르는 프레임이면 {@link FramePacer#NO_PC_TIME}.
     * 자체 페이서가 프레임이 이어졌는지·얼마나 늦게 나왔는지를 이것으로 안다 (#217)
     */
    synchronized long pcNs(long ptsUs) {
        int i = find(ptsUs);
        return i < 0 ? FramePacer.NO_PC_TIME : pcMs[i] * 1_000_000L;
    }

    /**
     * 자체 페이서가 그 프레임의 박자를 정했다 (#173·#217): SurfaceFlinger 가 집는 시각과 그 박자의 표시 시각.
     * 기준 화면이 모니터면 표시 시각이 곧 모니터에 나오는 시각이다 (ADR-0025). 시각표 없이 보낸 프레임은 부르지 않는다
     */
    synchronized void planned(long ptsUs, long latchNs, long presentNs) {
        int i = find(ptsUs);
        if (i < 0) return;
        this.latchNs[i] = latchNs;
        this.presentNs[i] = presentNs;
    }

    /** 디코더가 내놓은 그 프레임을 화면으로 보냈다. 모르는 프레임(밀려났거나 적은 적 없음)이면 버린다 */
    synchronized void released(long ptsUs, long nowNs) {
        int i = find(ptsUs);
        if (i >= 0) releasedNs[i] = nowNs;
    }

    /**
     * 최근 windowNs 동안 디코더에 넣고 화면으로 보낸 프레임의 받음→표시 평균 (ms, 폰 사용량 패널 #283의 '폰 안' 지연).
     * 표시는 자체 페이서가 정한 박자의 표시 시각, 그것이 없으면(다른 페이싱) 화면으로 보낸 시각이다 — 그때는 SurfaceFlinger 몫이 빠져 짧게 나온다.
     * 받은 시각은 ms 단위라 ±0.5ms. 그런 프레임이 없으면 NaN. 최근 것부터 거슬러 창 밖에서 멈춘다 (복사하지 않는다: 60fps 2초면 120장)
     */
    synchronized double recentPhoneMs(long nowNs, long windowNs) {
        long kept = Math.min(count, capacity), sum = 0;
        int n = 0;
        for (long back = 1; back <= kept; back++) {
            int i = (int) ((count - back) % capacity);
            if (queuedNs[i] < nowNs - windowNs) break;
            long end = presentNs[i] != 0 ? presentNs[i] : releasedNs[i];
            if (end == 0 || receivedMs[i] == 0) continue;
            sum += end - receivedMs[i] * 1_000_000L;
            n++;
        }
        return n == 0 ? Double.NaN : sum / 1e6 / n;
    }

    /**
     * 화면으로 보낸 가장 최근 프레임을 디코더에 넣은 시각 (ns, {@link #queued} 의 nowNs 시계). 보낸 것이 없으면 0.
     * PC 커서 확인(#281)이 읽은 영상이 PC 커서를 옮긴 뒤의 것인지 가른다
     */
    synchronized long lastShownQueuedNs() {
        long kept = Math.min(count, capacity);
        for (long back = 1; back <= kept; back++) {
            int i = (int) ((count - back) % capacity);
            if (releasedNs[i] != 0) return queuedNs[i];
        }
        return 0;
    }

    /** 간직한 프레임을 오래된 것부터 늘어놓은 복사본. 잠금은 이 복사 동안만 쥔다 */
    private Rows snapshot() { return snapshot(Integer.MAX_VALUE); }

    /** 최근 last 장까지만 복사한다 (1초마다 보는 {@link #recentCadence} 가 칸 전부를 복사하지 않게) */
    private synchronized Rows snapshot(int last) {
        int kept = (int) Math.min(Math.min(count, capacity), last);
        Rows r = new Rows(kept);
        for (int n = 0; n < kept; n++) {
            int i = (int) ((count - kept + n) % capacity);
            r.frame[n] = frame[i];
            r.hostTenthMs[n] = hostTenthMs[i];
            r.assembledNs[n] = pts[i] * 1_000;
            r.pcMs[n] = pcMs[i];
            r.receivedMs[n] = receivedMs[i];
            r.queuedNs[n] = queuedNs[i];
            r.releasedNs[n] = releasedNs[i];
            r.latchNs[n] = latchNs[i];
            r.presentNs[n] = presentNs[i];
        }
        return r;
    }

    /** sinceNs 뒤에 디코더에 넣은 프레임만 복사한다: 10초 요약이 68초 칸을 다 복사하는 동안 프레임을 적는 쪽이 기다리지 않게 (#65) */
    private synchronized Rows snapshotSince(long sinceNs) {
        int kept = (int) Math.min(count, capacity), last = 0;
        while (last < kept && queuedNs[(int) ((count - 1 - last) % capacity)] >= sinceNs) last++;
        return snapshot(last);
    }

    /** 어느 한 순간의 프레임들 (오래된 것부터) */
    private static final class Rows {
        final int[] frame, hostTenthMs;
        final long[] assembledNs, pcMs, receivedMs, queuedNs, releasedNs, latchNs, presentNs;

        Rows(int n) {
            frame = new int[n];
            hostTenthMs = new int[n];
            assembledNs = new long[n];
            pcMs = new long[n];
            receivedMs = new long[n];
            queuedNs = new long[n];
            releasedNs = new long[n];
            latchNs = new long[n];
            presentNs = new long[n];
        }
    }

    /**
     * 단계마다의 수. windowNs 가 0 보다 크면 nowNs 에서 그만큼 앞까지 디코더에 넣은 프레임만, 아니면 간직한 것 모두.
     */
    Summary summary(long nowNs, long windowNs) {
        Rows r = windowNs > 0 ? snapshotSince(nowNs - windowNs) : snapshot();
        int kept = r.frame.length;
        Summary s = new Summary();
        s.frames = kept;
        if (s.frames == 0) return s;
        s.seconds = (r.queuedNs[kept - 1] - r.queuedNs[0]) / 1e9;

        // 뒤에 온 프레임이 화면으로 나간 뒤에야 "안 보냈다"고 센다: 끝쪽은 아직 디코더나 줄 안에 있다
        int lastReleased = -1;
        for (int n = 0; n < kept; n++) {
            if (r.releasedNs[n] != 0) lastReleased = n;
        }

        long heldSum = 0, heldMax = 0, stallSum = 0, stallMax = 0;
        BadSpell.Cause after = BadSpell.Cause.NET;
        int released = 0, prevReleased = -1;
        for (int n = 0; n < kept; n++) {
            if (n > 0) {
                if (isLong((r.pcMs[n] - r.pcMs[n - 1]) * 1_000_000L)) s.pcLong++;
                long got = (r.receivedMs[n] - r.receivedMs[n - 1]) * 1_000_000L;
                if (isLong(got)) s.receivedLong++;
                else if (isBunched(got)) s.receivedBunched++;
                after = blame(r, n, after, s);
            }
            long stall = Math.max(0, r.queuedNs[n] - r.assembledNs[n]);
            stallSum += stall;
            stallMax = Math.max(stallMax, stall);
            s.hostMaxMs = Math.max(s.hostMaxMs, r.hostTenthMs[n] / 10.0);
            if (r.releasedNs[n] == 0) {
                if (n < lastReleased) s.notReleased++;
                continue;
            }
            released++;
            long held = r.releasedNs[n] - r.queuedNs[n];
            heldSum += held;
            heldMax = Math.max(heldMax, held);
            if (prevReleased >= 0) {
                long gap = r.releasedNs[n] - r.releasedNs[prevReleased];
                if (isLong(gap)) s.releasedLong++;
                else if (isBunched(gap)) s.releasedBunched++;
            }
            prevReleased = n;
        }
        if (released > 0) {
            s.heldAvgMs = heldSum / 1e6 / released;
            s.heldMaxMs = heldMax / 1e6;
        }
        s.stallSumMs = stallSum / 1e6;
        s.stallMaxMs = stallMax / 1e6;
        return s;
    }

    /**
     * n 째 프레임을 받은 간격이 벌어졌거나 몰렸으면 누구 탓인지 센다 (#65, F-105). 벌어진 뒤의 몰림은 벌어지게 한 쪽의 것이다.
     * @param after 앞에서 벌어진 간격의 탓. 고르게 받으면 망으로 돌아간다 (앞선 것 없이 몰린 것은 망이다)
     */
    private BadSpell.Cause blame(Rows r, int n, BadSpell.Cause after, Summary s) {
        long pcGap = (r.pcMs[n] - r.pcMs[n - 1]) * 1_000_000L, got = (r.receivedMs[n] - r.receivedMs[n - 1]) * 1_000_000L;
        boolean lost = r.frame[n] != r.frame[n - 1] + 1;   // 잃은 프레임만큼 벌어진 PC 간격은 PC 가 건너뛴 것이 아니다
        if (isLong(pcGap) && !lost) {
            s.pcSkipped++;
            return BadSpell.Cause.PC;
        }
        if (isLong(got)) {
            // 앞의 것보다 PC 가 더 쓴 시간, 앞의 것을 디코더에 넣느라 받지 못한 시간
            long slower = r.hostTenthMs[n] == 0 || r.hostTenthMs[n - 1] == 0 ? 0 : (r.hostTenthMs[n] - r.hostTenthMs[n - 1]) * 100_000L;
            long blocked = r.queuedNs[n - 1] - r.assembledNs[n - 1];
            if (!lost && !isLong(got - slower)) {
                s.pcLate++;
                return BadSpell.Cause.PC;
            }
            if (!lost && !isLong(got - blocked)) {
                s.decoderLate++;
                return BadSpell.Cause.DECODER;
            }
            s.netLate++;
            if (got >= WifiNap.HOLE_MIN_MS * 1_000_000L && got <= WifiNap.HOLE_MAX_MS * 1_000_000L) s.netHoles++;
            return BadSpell.Cause.NET;
        }
        if (!isBunched(got)) return BadSpell.Cause.NET;
        if (after == BadSpell.Cause.NET && !isBunched(pcGap)) s.netBunched++;
        return after;
    }

    /**
     * {@link #streamCadence} 가 답하려면 번호가 이어진 프레임이 이 초만큼은 있어야 한다: PC 시각이 ms 단위라 20초면 50ppm 까지 잰다.
     * 장 수가 아니라 시간이다 (#389: 1200장으로 두면 120fps 에서 10초 · 100ppm, 144fps 에서 8.3초 · 120ppm 이라 400ppm 기준에 가깝다)
     */
    static final int STEADY_SECONDS = 20;

    /**
     * 스트림 PC 가 실제로 보내는 한 프레임의 길이 (PC 의 시계): 번호가 하나씩 늘며 끊기지 않고 이어진 가장 긴 구간의
     * PC 시각에서 잰다 (구간의 길이 ÷ 간격 수, {@link Cadence#periodNs}). 아직 그런 구간이 없거나 구간의 간격이 한 값에 모이지 않았으면
     * 박자 없음 ({@link Cadence#steady} 가 false, 기준은 {@link #cadence}).
     * 요청한 주사율과 다를 수 있다 (#217): PC 세션이 예전 주사율의 가상 디스플레이로 이어지면(resume) 요청이 듣지 않는다.
     * 화면이 멈춰 PC 가 프레임을 건너뛴 자리(긴 간격)에서는 구간을 끊는다: 그 사이는 프레임 길이가 아니다
     */
    Cadence streamCadence() {
        Rows r = snapshot();
        int best = 0, start = 0, bestStart = 0;
        for (int n = 1; n <= r.frame.length; n++) {
            boolean joined = n < r.frame.length && r.frame[n] == r.frame[n - 1] + 1 && r.pcMs[n] > r.pcMs[n - 1]
                    && !isLong((r.pcMs[n] - r.pcMs[n - 1]) * 1_000_000L);
            if (joined) continue;
            if (n - 1 - start > best) {
                best = n - 1 - start;
                bestStart = start;
            }
            start = n;
        }
        if (best < steadyRun) return new Cadence(best, 0, 0, 0, 0);
        long[] gaps = new long[best];
        for (int k = 0; k < best; k++) gaps[k] = r.pcMs[bestStart + k + 1] - r.pcMs[bestStart + k];
        Cadence c = cadence(gaps, best);
        // 모였으면 구간 전체의 평균을 쓴다: 모인 것들만의 평균보다 정확하다 (ppm 을 잰다)
        return c.steady() ? new Cadence(best, c.near, c.centerMs, c.shortestMs, (r.pcMs[bestStart + best] - r.pcMs[bestStart]) * 1_000_000L / best) : c;
    }

    /**
     * 최근 {@value WifiNap#WINDOW_SECONDS}초(요청 fps 로 그만큼의 장 수) 프레임의 받음 구멍 (#305, {@link WifiNap#holes}): PC 는 고르게
     * 보냈는데 받은 간격만 빈 자리, 오래된 것부터. 10초마다 부르므로 칸 전부(68초)를 복사하지 않는다
     */
    java.util.List<WifiNap.Hole> netHoles() {
        Rows r = snapshot(netRun);
        return WifiNap.holes(r.pcMs, r.receivedMs);
    }

    /** {@link #recentGaps} 가 보는 최근 프레임 수와, {@link #cadence} 가 답하려면 있어야 하는 간격 수 */
    private static final int GAP_WINDOW = 240, GAP_MIN_PAIRS = 60;

    /**
     * 최근 {@value #GAP_WINDOW}장의 이웃한 프레임 사이 PC 시각 간격 (ms, 오래된 것부터). 번호가 하나씩 이어지지 않았거나 PC 시각이
     * 앞으로 가지 않은 짝은 0 (구간이 끊긴 자리, {@link #beatRun} 이 넘지 않는다)
     */
    long[] recentGaps() {
        Rows r = snapshot(GAP_WINDOW + 1);
        long[] gaps = new long[Math.max(0, r.frame.length - 1)];
        for (int i = 1; i < r.frame.length; i++) {
            if (r.frame[i] == r.frame[i - 1] + 1 && r.pcMs[i] > r.pcMs[i - 1]) gaps[i - 1] = r.pcMs[i] - r.pcMs[i - 1];
        }
        return gaps;
    }

    /**
     * 최근 프레임들의 PC 박자 (PC 의 시계, #270): 최근 {@value #GAP_WINDOW}장에서 번호가 하나씩 이어진 짝들의 PC 시각 간격이
     * 한 값에 모였으면 그 값 (모인 것들의 평균, 기준은 {@link #cadence}). 스트림 PC 의 가상 디스플레이 박자를 거칠게 읽는다:
     * 화면이 박자마다 바뀌는 동안은 한 박자에 모이고, 멈춘 화면·드문 갱신은 흩어지거나 화면 주사율보다 훨씬 느린 값에 모인다
     * ({@link Cadence#displayLike}). 짝이 {@value #GAP_MIN_PAIRS}개보다 적으면 박자 없음.
     * {@link #streamCadence} 와 달리 긴 간격에서 끊지 않는다: 요청이 120 인데 60Hz 세션이면 모든 간격이 "긴 것" 이다
     */
    Cadence recentCadence() { return recentCadence(recentGaps()); }

    /** {@link #recentGaps} 의 간격들(끊긴 자리 0)의 박자: 끊긴 자리를 빼고 {@link #cadence} */
    static Cadence recentCadence(long[] gapsMs) {
        long[] joined = new long[gapsMs.length];
        int n = 0;
        for (long g : gapsMs) if (g > 0) joined[n++] = g;
        return cadence(joined, n);
    }

    /** {@link #beatRun} 이 보는 이어진 간격 수 (프레임 {@value #BEAT_RUN}+1 장) */
    static final int BEAT_RUN = 3;
    /**
     * 간격들(ms, 끊긴 자리 0) 가운데 박자 beatNs 로 이어진 구간이 있는지 (#389): 이어진 간격 {@value #BEAT_RUN}개가 저마다 박자와
     * ±(percent% + 1ms) 안이고, 그 합도 박자 {@value #BEAT_RUN}개와 ±(percent% + 1ms) 안이다. 폭 percent 는 부르는 쪽의 문턱 표에 있다
     * (다시 띄우기 판정 {@code RelaunchDecision.BEAT_PERCENT}, #406·#411 리뷰: 이 클래스는 판정을 모른다).
     * 1ms 는 PC 시각의 ms 눈금이다: 144Hz(6.94ms)는 6·7ms, 120Hz(8.33ms)는 8·9ms 로 찍힌다.
     * <ul>
     * <li>간격 하나만 보지 않는다: 60Hz 세션도 PC 시각이 흔들려 7·8ms 간격을 1분에 수십 번 낸다 (363-branch 기록, 그 뒤 간격이 길다).
     * <li>합을 보는 까닭: 눈금 1ms 는 간격 하나에는 크지만 합에서는 한 번만 든다. 144 와 165(6.06ms)처럼 가까운 주사율도 가른다.
     * <li>간격마다 보는 까닭: 박자가 짧은 세션이 장을 건너뛰면 합이 긴 박자의 것과 맞을 수 있다 (165Hz 세션의 6·12·12ms = 100Hz 의 셋 30ms).
     * </ul>
     * 12-06 실기 기록(60·120·144Hz 세션 120여 개)에서 세션의 주사율이 아닌 60·100·120·144·165 박자로는 한 번도 나오지 않았다
     */
    static boolean beatRun(long[] gapsMs, long beatNs, int percent) {
        for (int i = 0, run = 0; i < gapsMs.length; i++) {
            run = near(gapsMs[i] * 1_000_000L, beatNs, percent) ? run + 1 : 0;
            if (run < BEAT_RUN) continue;
            long sum = 0;
            for (int k = i - BEAT_RUN + 1; k <= i; k++) sum += gapsMs[k];
            if (near(sum * 1_000_000L, beatNs * BEAT_RUN, percent)) return true;
        }
        return false;
    }

    /** gapNs 가 wantNs 와 ±(percent% + 1ms) 안 */
    private static boolean near(long gapNs, long wantNs, int percent) {
        return gapNs > 0 && Math.abs(gapNs - wantNs) * 100 <= wantNs * percent + 100_000_000L;
    }

    /** 한 값에 모였다고 하려면 간격의 이만큼(%)이 그 값 근처에 있어야 한다 (#270) */
    static final int STEADY_PERCENT = 80;
    /**
     * 화면 주사율의 한 주기로 보는 가장 느린 박자 (Hz, #270). 멈춘 화면에서 스트림 PC 는 화면 주사율보다 훨씬 드물게 다시 보내는데
     * 그 간격이 한 값에 모이기도 한다: 60Hz 세션은 92ms 언저리에 82% (363-branch 기록). 120Hz 세션의 멈춘 화면은 짧은 쪽 10% 도
     * 48ms 였다 (12-06 07:37 실기, 모였는지는 기록이 없다)
     */
    static final int MIN_DISPLAY_HZ = 45;
    /**
     * PC 시각 간격(ms) gapsMs[0..n) 이 한 값에 모였는지 (#270). 가운데 절반(25~75%)의 평균을 가운데 값으로 잡고, 그 ±10% 에
     * PC 시각의 ms 눈금 1ms 를 더한 폭 안에 {@value #STEADY_PERCENT}% 이상이 있으면 모였다 — 박자는 그것들의 평균.
     * 눈금을 더하는 까닭: 120Hz 는 8·9ms 가 2:1 로 찍혀 ±10% 만으로는 66% 다 (12-06 실기 기록 7개, 1ms 를 더하면 99~100%).
     * 짝이 {@value #GAP_MIN_PAIRS}개보다 적으면 박자 없음
     */
    static Cadence cadence(long[] gapsMs, int n) {
        long[] sorted = java.util.Arrays.copyOf(gapsMs, n);
        java.util.Arrays.sort(sorted);
        long shortest = n > 0 ? sorted[0] : 0;
        if (n < GAP_MIN_PAIRS) return new Cadence(n, 0, 0, shortest, 0);
        double sum = 0;
        for (int i = n / 4; i < n - n / 4; i++) sum += sorted[i];
        double center = sum / (n - 2 * (n / 4)), tolerance = center / 10 + 1;
        int near = 0;
        long nearSum = 0;
        for (int i = 0; i < n; i++) {
            if (Math.abs(gapsMs[i] - center) > tolerance) continue;
            near++;
            nearSum += gapsMs[i];
        }
        boolean steady = near * 100L >= (long) n * STEADY_PERCENT;
        return new Cadence(n, near, center, shortest, steady ? Math.round(nearSum * 1e6 / near) : 0);
    }

    /** 스트림 PC 의 프레임 박자: PC 시각 간격이 한 값에 모였는지와 그 값 ({@link #cadence}) */
    static final class Cadence {
        /** 본 간격 수와, 그 가운데 가운데 값 근처에 모인 수 */
        final int pairs, near;
        /** 가운데 값 (ms, 간격 가운데 절반의 평균). 간격이 모자라면 0 */
        final double centerMs;
        /** 본 간격 가운데 가장 짧은 것 (ms, 모자라도 센다). 간격이 없으면 0 */
        final long shortestMs;
        /** 한 프레임의 길이 (ns, PC 의 시계). 간격이 모자라거나 흩어졌으면 0 */
        final long periodNs;

        Cadence(int pairs, int near, double centerMs, long shortestMs, long periodNs) {
            this.pairs = pairs;
            this.near = near;
            this.centerMs = centerMs;
            this.shortestMs = shortestMs;
            this.periodNs = periodNs;
        }

        /** 간격이 한 값에 모였다 */
        boolean steady() { return periodNs > 0; }

        double hz() { return periodNs > 0 ? 1e9 / periodNs : 0; }

        /** 화면 주사율의 한 주기로 볼 만큼 짧은 박자 ({@value #MIN_DISPLAY_HZ}Hz 이상): 멈춘 화면의 드문 재전송은 아니다 */
        boolean displayLike() { return periodNs > 0 && periodNs * MIN_DISPLAY_HZ <= 1_000_000_000L; }

        /**
         * 요청한 한 프레임(askedNs)과 percent% 넘게 다른 화면 주사율의 박자 (#270·#389): 붙은 직후의 빠른 확인이 PC 세션을
         * 다른 주사율로 보는 조건. 120 을 요청했는데 60Hz 세션이면 16.7ms, 144 를 요청했는데 120Hz 세션이면 8.33ms 에 모인다.
         * 흩어진 간격(멈춘 화면, 드문 갱신)은 판정하지 않는다. 폭 percent 는 부르는 쪽의 문턱 표에 있다
         * (다시 띄우기 판정 {@code RelaunchDecision.FAR_PERCENT}, #406·#411 리뷰: 이 클래스는 판정을 모른다)
         */
        boolean farFrom(long askedNs, int percent) {
            return displayLike() && Math.abs(periodNs - askedNs) * 100 > askedNs * percent;
        }

        /** 로그 글: 판정의 근거 */
        @Override public String toString() {
            if (pairs < GAP_MIN_PAIRS) return "번호가 이어진 PC 프레임 간격 " + pairs + "개 (모자람)";
            String share = String.format(Locale.US, "PC 프레임 간격 %d개 가운데 %d%% 가 %.1fms 근처", pairs, near * 100 / pairs, centerMs);
            if (!steady()) return share + " (흩어짐: " + STEADY_PERCENT + "% 미만)";
            return share + String.format(Locale.US, ", 박자 %.3fms (%.3f Hz)%s", periodNs / 1e6, hz(),
                    displayLike() ? "" : " — 화면 주사율로 보기엔 느림 (멈춘 화면의 재전송)");
        }
    }

    private boolean isLong(long gapNs) { return gapNs * 2 >= frameNs * 3; }

    /** 앞 프레임에 바짝 붙어 왔다 (0 미만 = 시계가 돌았거나 순서가 바뀐 것은 세지 않는다) */
    private boolean isBunched(long gapNs) { return gapNs >= 0 && gapNs * 2 <= frameNs; }

    /**
     * 간직한 프레임을 오래된 것부터 한 줄씩 (tools/debug/moon-frames.py 가 읽는다).
     * 시각은 CLOCK_MONOTONIC (received 만 ms, pc 는 스트림 PC 의 시계 ms). 없는 시각은 0.
     * latch·present 는 자체 페이서가 정한 박자의 것 (집는 시각, 표시 시각: 기준 화면이 모니터면 모니터에 나오는 시각, #217).
     * 실제로 그 박자에 표시됐는지는 SurfaceFlinger 통계가 말한다 (moon-frames.sh 의 `시각표→표시`).
     * host 는 PC 가 찍고 나서 보내기까지 쓴 시간, assembled 는 패킷을 다 모은 시각 (queued 까지가 디코더의 자리를 기다린 시간)
     */
    String csv() {
        Rows r = snapshot();
        StringBuilder sb = new StringBuilder(r.frame.length * 132 + 128);
        sb.append("frame,pc_ms,received_ms,queued_ns,released_ns,latch_ns,present_ns,host_us,assembled_ns\n");
        for (int n = 0; n < r.frame.length; n++) {
            sb.append(r.frame[n]).append(',').append(r.pcMs[n]).append(',').append(r.receivedMs[n]).append(',')
                    .append(r.queuedNs[n]).append(',').append(r.releasedNs[n]).append(',')
                    .append(r.latchNs[n]).append(',').append(r.presentNs[n]).append(',')
                    .append(r.hostTenthMs[n] * 100).append(',').append(r.assembledNs[n]).append('\n');
        }
        return sb.toString();
    }

    /** 단계마다의 수. "긴 것" 은 앞 프레임과의 간격이 스트림 한 프레임의 1.5배 이상, "몰림" 은 절반 이하 */
    static final class Summary {
        /** 센 프레임 수와 그 프레임들이 걸친 시간 */
        int frames;
        double seconds;
        /** 스트림 PC 가 찍은 시각의 간격이 긴 것: PC 가 프레임을 건너뛰었다 */
        int pcLong;
        /** 받은 시각의 간격이 긴 것·몰린 것: PC 간격이 고른데 이것만 있으면 망 */
        int receivedLong, receivedBunched;
        /** 디코더에 넣고 화면으로 보내기까지: 디코드 시간 + (균형 페이싱이면) 박자를 기다린 시간 */
        double heldAvgMs, heldMaxMs;
        /** 디코더에 넣었는데 화면으로 보내지 않은 수 (디코더가 내놓지 않았거나, 더 새 프레임에 밀려 버려짐) */
        int notReleased;
        /** 화면으로 보낸 시각의 간격이 긴 것·몰린 것 */
        int releasedLong, releasedBunched;
        /** 벌어지거나 몰린 것을 누구 탓인지 가른 수 ({@link #blame}): PC 가 건너뜀, PC 가 늦게 보냄, 디코더에 막혀 늦게 받음, 망이 늦음·몰아 줌 */
        int pcSkipped, pcLate, decoderLate, netLate, netBunched;
        /** 망이 늦은 것 가운데 0.15~0.6초 빈 자리 (와이파이 쉼의 꼴, {@link WifiNap}) */
        int netHoles;
        /** 디코더가 자리를 내주기를 기다린 시간의 합과 가장 긴 것, PC 가 한 장에 쓴 가장 긴 시간 */
        double stallSumMs, stallMaxMs, hostMaxMs;

        @Override public String toString() {
            return String.format(Locale.US, "프레임 흐름 %.1f초 %d장 | PC 간격 긴 것 %d | 받음 긴 것 %d · 몰림 %d"
                            + " | 넣음→내보냄 %.1f/%.1f ms(평균/최대), 화면으로 안 보냄 %d, 내보냄 긴 것 %d · 몰림 %d"
                            + " | 탓: PC 건너뜀 %d · PC 늦음 %d (최대 %.1f ms) · 디코더에 막힘 %d (기다림 합 %.0f · 최대 %.1f ms) · 망 늦음 %d · 망 몰림 %d",
                    seconds, frames, pcLong, receivedLong, receivedBunched,
                    heldAvgMs, heldMaxMs, notReleased, releasedLong, releasedBunched,
                    pcSkipped, pcLate, hostMaxMs, decoderLate, stallSumMs, stallMaxMs, netLate, netBunched);
        }
    }
}
