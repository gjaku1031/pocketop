package io.github.gjaku1031.pocketop.moonlight;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.Locale;

/**
 * 자체 페이서 (#151, #217 에서 다시 짬): 디코더가 내놓은 프레임마다 SurfaceFlinger 가 집을 박자를 하나씩 정해 준다.
 * <p>
 * SurfaceFlinger 는 기준 화면의 박자에만 버퍼를 집고, 한 박자에 두 장이 와 있으면 앞의 것을 버린다 (F-22). 그래서 프레임을
 * 받는 대로 보내되 "이 박자에 표시" 라는 시각표를 달아 보낸다: SurfaceFlinger 는 시각표가 제 표시 시각보다 뒤인 버퍼를 집지 않고
 * 다음 박자로 넘기므로, 박자마다 다른 시각표를 달면 한 박자에 한 장만 집힌다.
 * <p>
 * 전제: <b>기준 화면이 모니터다</b> (Pocketop 이 모니터를 꽂을 때마다 건다, ADR-0025). 그러면 Choreographer 가 알려 주는 박자
 * ({@link #vsync}: 집는 시각 = deadline, 표시 시각, 박자 길이)가 곧 모니터 vsync 이고, 스트림도 그 주사율로 받는다
 * ({@link StreamSettings#fpsFromMonitor}). 박자와 스트림이 같은 속도라 할 일은 하나다 — <b>이어진 프레임을 이어진 박자에 놓는다</b>.
 * 기준 화면이 폰이면 박자가 폰 것이라 모니터에서는 8초에 한 번 겹친다 (F-27): 여기서는 다루지 않고 폰 머리줄이 알린다.
 * <p>
 * 프레임은 제때 오지 않는다 (디코더·망이 한 장을 10~25ms 늦게 내놓는 일이 1분에 몇 번 있다, F-33). 이어진 박자에 닿지 못한
 * 프레임은 다음 박자로 밀리고 그 박자 하나가 빈다 (끊김). 이것을 줄이는 것이 <b>늦음 받이</b>다: 제때 온 프레임이 집는 시각보다
 * 미리 와 있는 시간. 그만큼 늦게 나온 프레임은 제 박자에 닿는다. 값은 지연이다 (받이 1ms = 지연 1ms).
 * <ul>
 * <li>새로 시작하는 프레임(처음, 스트림 PC 가 네 프레임 넘게 쉰 뒤)은 받이가 {@link #slackNs}(박자에 비례하면 {@link #slack}) 이상인 첫 박자에 놓는다. 박자는 한 칸 단위라
 * 받이는 slack ~ slack + 한 박자 사이 어디다 (스트림 PC 가 프레임을 찍는 때와 모니터 vsync 의 엇갈림이 정한다).
 * <li>스트림 PC 가 프레임을 건너뛰어 PC 간격이 k 프레임(넷까지)이면 k 박자 뒤에 놓는다 (<b>건너 이음</b>, #285). 스트림 PC 는 화면이 바뀔
 * 때만 프레임을 보낸다: 30fps 영상은 두 프레임마다, 24fps 는 2·3 프레임을 번갈아 온다. 그 간격 그대로 박자에 옮겨야 영상이 고르다.
 * 프레임마다 새로 시작하면 받이가 slack 언저리일 때 PC 시각의 흔들림(1~2ms)만으로 이웃 박자를 오가 2·2 가 3·1 로 보인다.
 * 건너 이은 자리에서 받이를 당길 때(아래 두 줄)는 프레임을 버리지 않고 빈 박자를 줄인다: 영상의 한 장면이 한 박자 짧게 보일 뿐이다.
 * <li>늦어서 밀리면 받이가 한 박자 깊어진다. 버리지 않고 둔다: 방금 그만큼 늦은 프레임이 있었다. 뒤의 프레임은 그만큼 더 버틴다.
 * <li>받이가 slack + {@link #SPAN_PERCENT}% 박자를 넘으면 넘는 만큼 당긴다: 버려서 (망이 멈췄다 몰려 온 프레임, 스트림이 박자보다 빠를 때).
 * <li>깊어진 받이가 {@link #SETTLE_NS} 동안 한 번도 쓰이지 않았으면(그동안 모든 프레임이 한 박자 앞에도 닿았으면) 한 박자 당긴다: 한 장 버려서.
 * </ul>
 * 프레임이 얼마나 늦었는지는 스트림 PC 가 찍은 시각으로 안다: (지금 − PC 시각)의 최근 바닥이 "제때" 다 ({@link #late}).
 * 스트림이 0.1초 넘게 멈췄다 돌아오면 무엇이든 새로 시작한다.
 * <p>
 * 안드로이드 클래스를 쓰지 않는다 (단위 테스트). 박자는 Choreographer 스레드가, 프레임은 렌더 스레드가 넣어 모두 잠그고 한다.
 */
final class FramePacer {
    /** 프레임 하나를 표시할 박자 */
    static final class Slot {
        /** 그 박자의 표시 시각 (기준 화면이 모니터면 모니터에 나오는 시각) */
        final long presentNs;
        /** 버퍼에 다는 시각표 (releaseOutputBuffer 의 시각): 그 박자와 앞 박자의 가운데 */
        final long stampNs;
        /** SurfaceFlinger 가 그 박자에 버퍼를 집는 시각 */
        final long latchNs;

        Slot(long presentNs, long stampNs, long latchNs) {
            this.presentNs = presentNs;
            this.stampNs = stampNs;
            this.latchNs = latchNs;
        }
    }

    /** {@link #plan} 의 답: 이 프레임은 버린다 (화면으로 보내지 않는다) */
    static final Slot DROP = new Slot(-1, -1, -1);
    /** {@link #plan} 에 주는 PC 시각: 모른다 */
    static final long NO_PC_TIME = Long.MIN_VALUE;

    /**
     * 박자가 스트림 한 프레임보다 이만큼(%) 넘게 길면 "느린 박자" 다 (#173, PR #172 리뷰): 화면이 48Hz 로 돌거나 앱의 박자가
     * 낮게 묶이면(F-02 의 앱 주사율 제한) 박자마다 한 장으로는 스트림을 다 보낼 수 없다. 그때 시각표를 달면 줄에 선 옛 프레임이
     * 표시되고 새 프레임이 소리 없이 버려진다. 시각표 없이 보내(박자마다 가장 새 것이 표시된다) 세고 경고한다
     */
    private static final int SLOW_PERCENT = 105;
    /**
     * 스트림 PC 가 찍은 간격이 한 프레임의 이만큼(%) 안이면 앞 프레임 바로 다음 프레임이다. 넘으면 PC 가 프레임을 건너뛴 것이라
     * (영상이 30·24fps 다, 화면이 멈춰 있었다, 캡처가 한 장 놓쳤다) 건너뛴 만큼 박자를 띄운다 ({@link #stride}).
     * 고르게 찍힌 간격은 PC 의 ms 시각으로 16·17ms, 가장 긴 것이 21ms 였고 (11-30·12-01 실기 9회) 한 장을 건너뛰면 33ms 다
     */
    private static final int JOINED_PERCENT = 175;
    /**
     * 건너 잇는 것은 이만큼의 프레임까지다 (15fps 로 오는 영상). 더 벌어진 간격은 영상의 박자가 아니다: 멈춘 화면을 스트림 PC 가
     * 0.1초쯤마다 다시 보내는 것(5·6프레임)이거나 손이 멈췄다 움직인 것이다. 그때는 새로 시작해 깊어진 받이를 되돌린다
     * (마우스를 다시 움직일 때의 지연이 밀렸던 한 박자만큼 길지 않게)
     */
    private static final int STEP_MAX = 4;
    /**
     * 늦음 받이가 slack 에서 박자의 이만큼(%)까지 깊어지는 것은 둔다. 100 이면 새로 시작한 자리(slack ~ slack + 한 박자)에서
     * 한 번만 밀려도 넘쳐 한 장을 버린다 (늦은 프레임 하나에 끊김 둘). 200 이면 어디서 밀려도 한 번은 버틴다.
     * 값은 지연이다: 깊어진 채 버티는 동안 한 박자 길다
     */
    static final int SPAN_PERCENT = 150;
    /** 깊어진 받이를 지켜보는 시간: 밀린 뒤에는 이만큼 한 번도 쓰이지 않아야 당긴다 */
    static final long SETTLE_NS = 60_000_000_000L;
    /** 새로 시작했거나 넘쳐서 버린 뒤에는 짧게 본다: 그때의 받이는 프레임 하나의 늦음으로 정해진 것이라 깊게 잡혔을 수 있다 */
    static final long SETTLE_FRESH_NS = 3_000_000_000L;
    /** "제때" 의 바닥을 고르는 창 ({@link #late}): 이 길이의 두 칸을 이어 본다 */
    private static final long FLOOR_NS = 5_000_000_000L;
    /** (지금 − PC 시각)이 바닥에서 이만큼 넘게 벗어나면 PC 시각이 뛴 것이다 (RTP 시각이 13시간에 한 번 돈다, PC 세션이 바뀜) */
    private static final long FLOOR_JUMP_NS = 1_000_000_000L;
    /** PC 시각은 ms 단위다: 받이를 견줄 때 그만큼은 눈감는다 */
    private static final long PC_GRAIN_NS = 1_000_000L;
    /**
     * 앞 프레임을 보낸 뒤 이만큼의 박자가 새 프레임 없이 지나갔으면 무엇이든 새로 시작한다 (0.1초). 스트림이 멈췄다 돌아온 것이다:
     * "제때" 의 바닥도 이 프레임부터 다시 잡는다. 망의 길이 늘어 프레임이 모두 늦게 오기 시작하면, 옛 바닥으로는 받이가 넘친 것으로
     * 읽혀 바닥이 옮겨 갈 때까지(10초) 줄곧 버리게 된다 — 그 일을 막는 안전장치이기도 하다
     */
    private static final int STALL_BEATS = 6;

    /**
     * 기본 받이를 정한 박자 길이 (60Hz, ns). 박자가 이보다 1% 넘게 짧으면 기본 받이를 박자 길이에 비례해 줄여 쓴다 (#270):
     * 받이 16ms 는 60Hz 의 "늦게 나온 프레임을 받는 한 박자" 이고, 120Hz 에서 그대로 두면 두 박자를 기다려 지연만 는다.
     * 60Hz 언저리(59.951 포함)와 그보다 긴 박자에서는 그대로다. 닿는 여유는 비례하지 않는다: 보내고 SurfaceFlinger 에 닿기까지의
     * 물리 시간이라 박자와 상관없다 (#270 리뷰. 한 박자보다 길면 한 박자로 자르는 것은 그대로)
     */
    static final long BASE_PERIOD_NS = 16_666_667L;

    /** 집는 시각보다 이만큼은 앞서 보내야 그 박자에 닿는다고 본다 (보내고 SurfaceFlinger 에 닿기까지). 60Hz 의 값 */
    private final long marginNs;
    /** 새로 시작하는 프레임에 주는 늦음 받이. 60Hz 의 값 */
    private final long slackNs;
    /** 받이를 박자 길이에 비례해 쓰는지 (기본값일 때. set slack 으로 정한 값은 그대로 쓴다) */
    private final boolean scaleSlack;
    /** 스트림 한 프레임의 길이 */
    private final long frameNs;
    /** 마지막으로 들은 박자: 집는 시각, 그때 집은 것의 표시 시각, 박자 길이. periodNs 가 0 이면 아직 모른다 */
    private long latchNs, presentNs, periodNs;
    private boolean heard;
    /** 마지막으로 준 박자의 표시 시각. 아직 준 것이 없으면 Long.MIN_VALUE */
    private long lastPresentNs = Long.MIN_VALUE;
    /** 마지막으로 본 프레임의 PC 시각 (버린 프레임도 넣는다: 버린 자리는 박자를 쓰지 않는다) */
    private long lastPcNs = NO_PC_TIME;
    /** "제때" 의 바닥: (지금 − PC 시각)의 최소를 창 둘에 나눠 둔다. floorAtNs 는 새 창을 시작한 때 (없으면 Long.MIN_VALUE) */
    private long floorOldNs = Long.MAX_VALUE, floorNewNs = Long.MAX_VALUE, floorAtNs = Long.MIN_VALUE;
    /** 받이가 쓰였는지 지켜보기 시작한 때, 지켜볼 시간, 그동안 가장 짧았던 기다림 */
    private long watchSinceNs = Long.MIN_VALUE, watchForNs, watchMinWaitNs;
    private Stats stats = new Stats();
    // Surface 가 바뀌어 디코더를 다시 만들어도(#84) 페이서는 그대로 쓴다: 박자는 그대로이고, 디코더를 다시 만드는 동안
    // 스트림 PC 의 프레임은 버려져 다음 프레임은 PC 간격이 벌어진 "새로 시작" 이다

    /**
     * 여유·받이를 박자와 상관없이 그대로 쓴다.
     * @param marginNs 닿는 여유
     * @param slackNs  새로 시작하는 프레임에 주는 늦음 받이
     * @param frameNs  스트림 한 프레임의 길이
     */
    FramePacer(long marginNs, long slackNs, long frameNs) {
        this(marginNs, slackNs, frameNs, false);
    }

    /** @param scaleSlack 받이가 60Hz 기준의 기본값이라 박자 길이에 비례해 쓴다 ({@link #BASE_PERIOD_NS}) */
    FramePacer(long marginNs, long slackNs, long frameNs, boolean scaleSlack) {
        this.marginNs = marginNs;
        this.slackNs = slackNs;
        this.frameNs = frameNs;
        this.scaleSlack = scaleSlack;
    }

    /** 60Hz 기준 값을 그 박자 길이에 맞게: 박자가 60Hz 보다 1% 넘게 짧을 때만 비례해 줄인다. 박자를 모르면 그대로 */
    static long scaled(long valueNs, long periodNs) {
        if (periodNs <= 0 || periodNs * 100 >= BASE_PERIOD_NS * 99) return valueNs;
        return valueNs * periodNs / BASE_PERIOD_NS;
    }

    /** 지금 박자에서 쓰는 늦음 받이 */
    private long slack() { return scaleSlack ? scaled(slackNs, periodNs) : slackNs; }

    /**
     * 박자 소식: SurfaceFlinger 가 버퍼를 집는 시각 하나, 그때 집은 것이 표시되는 시각, 박자 길이.
     * 박자 길이를 모르면 0 을 준다: 앞 소식과의 간격에서 읽는다 (소식을 건너뛰고 받았으면 그 배수로 본다)
     */
    synchronized void vsync(long latchNs, long presentNs, long periodNs) {
        if (periodNs <= 0 && heard) {
            long gap = presentNs - this.presentNs;
            long beats = this.periodNs > 0 ? Math.max(1, Math.round((double) gap / this.periodNs)) : 1;
            periodNs = gap > 0 ? gap / beats : this.periodNs;
        }
        this.latchNs = latchNs;
        this.presentNs = presentNs;
        this.periodNs = Math.max(0, periodNs);
        heard = true;
    }

    /**
     * {@link #plan} 의 답을 디코더에 넘길 시각표로 (ns, releaseOutputBuffer 의 시각, MediaCodecDecoderRenderer.PocketopPacer.stamp 의 약속):
     * 정한 박자의 시각표, 박자를 정하지 못했으면(null) 0 (지금 바로 보낸다), 버리라면 -1
     */
    static long stampOf(Slot slot) {
        if (slot == null) return 0;
        if (slot == DROP) return -1;
        return slot.stampNs;
    }

    /**
     * 지금 디코더가 내놓은 프레임을 표시할 박자. 박자를 아직 모르거나 스트림보다 느리면 null (시각표 없이 지금 바로 보낸다).
     *
     * @param pcNs 스트림 PC 가 이 프레임에 찍은 시각 (ns, PC 의 시계. 모르면 {@link #NO_PC_TIME})
     */
    synchronized Slot plan(long nowNs, long pcNs) {
        stats.frames++;
        if (periodNs <= 0) {
            stats.unknown++;
            return null;
        }
        if (periodNs * 100 > frameNs * SLOW_PERCENT) {
            stats.slow++;
            return null;
        }
        // 닿는 여유의 상한은 한 박자다 (#173): 설정은 16ms 까지 받는데 120Hz 에서는 한 박자(8.3ms)를 넘는다
        long margin = Math.min(marginNs, periodNs), slack = slack();
        // 박자 번호는 마지막 소식의 박자를 0 으로 센다. reach = 여유를 두고 닿을 수 있는 첫 박자
        long reach = beatAt(nowNs + margin);
        boolean has = lastPresentNs != Long.MIN_VALUE;
        // 마지막으로 준 박자의 번호 (박자 소식이 조금 고쳐져도 같은 박자로 읽히게 반올림)
        long last = has ? Math.floorDiv(lastPresentNs - presentNs + periodNs / 2, periodNs) : 0;
        boolean stalled = has && reach > last + STALL_BEATS;
        if (stalled) floorAtNs = Long.MIN_VALUE;
        long lateNs = late(nowNs, pcNs);
        // 앞 프레임에서 몇 프레임 뒤에 찍혔나 (0 = 이어지지 않는다: 새로 시작)
        int stride = has && !stalled ? stride(pcNs, reach, last) : 0;
        boolean joined = stride > 0;
        // 새로 시작한다면 설 박자: 제때 왔다면 받이가 slack 이상이었을 첫 박자 (이 프레임이 늦은 만큼은 받이에서 쓴다)
        long freshBeat = beatAt(nowNs - lateNs + slack);
        long target;
        if (joined) {
            // 이어진 프레임은 이어진 박자에: PC 가 건너뛴 만큼은 박자를 띄운다 (건너 이음). 닿지 못하면 밀린다
            target = Math.max(reach, last + stride);
        } else {
            target = Math.max(reach, freshBeat);
            if (has) target = Math.max(target, last + 1);
        }
        // 건너 이은 자리에서는 빈 박자를 줄여 여기까지 당길 수 있다 (프레임을 버리지 않고)
        long shallow = stride > 1 ? Math.max(reach, Math.max(freshBeat, last + 1)) : target;
        boolean pulled = false;
        long limitNs = slack + periodNs * SPAN_PERCENT / 100 + PC_GRAIN_NS;
        if (held(target, nowNs, lateNs) > limitNs) {
            if (shallow < target) {
                target = shallow;
                pulled = true;
            }
            // 건너 이은 프레임은 건너뛴 박자만큼은 늦게 놓여도 뒤의 프레임을 늦추지 않는다 (다음 프레임이 빈 박자를 줄여 당긴다):
            // 그만큼은 버리지 않고 늦게라도 보인다. 30fps 영상에서 한 장을 버리면 네 박자가 빈다
            if (held(target, nowNs, lateNs) > limitNs + (stride > 1 ? (stride - 1) * periodNs : 0)) {
                stats.flooded++;
                return drop(pcNs, nowNs);
            }
        }
        boolean pushed = joined && target > last + stride;
        if (unused(nowNs, target, lateNs, margin, pushed, !joined)) {
            if (stride <= 1) {
                stats.drained++;
                return drop(pcNs, nowNs);
            }
            // 건너 이은 자리다 (밀리지 않았으니 앞 프레임과의 사이에 빈 박자가 있다): 버리지 않고 빈 박자 하나를 줄여 당긴다
            target--;
            pulled = true;
            settled();
        }
        long waitNs = latchNs + target * periodNs - nowNs;
        // 이 프레임이 제때 왔다면 기다렸을 시간 = 지금의 늦음 받이
        long heldNs = waitNs + lateNs;
        if (!joined) stats.fresh++;
        else {
            if (stride > 1) stats.stepped++;
            if (pulled) stats.pulled++;
            if (pushed) {
                stats.pushed++;
                stats.emptyBeats += target - last - stride;
            }
        }
        long present = presentNs + target * periodNs;
        lastPresentNs = present;
        lastPcNs = pcNs;
        stats.sent++;
        stats.heldSumNs += heldNs;
        stats.leadSumNs += present - nowNs;
        stats.leadMaxNs = Math.max(stats.leadMaxNs, present - nowNs);
        stats.lateMaxNs = Math.max(stats.lateMaxNs, lateNs);
        return new Slot(present, present - periodNs / 2, latchNs + target * periodNs);
    }

    /** 박자 beat 에 놓으면 받이가 얼마인가: 이 프레임이 제때 왔다면 그 박자를 기다렸을 시간 */
    private long held(long beat, long nowNs, long lateNs) {
        return latchNs + beat * periodNs - nowNs + lateNs;
    }

    /** t 나 그 뒤에 처음 집는 박자의 번호 (마지막 소식의 박자가 0) */
    private long beatAt(long tNs) {
        return -Math.floorDiv(latchNs - tNs, periodNs);
    }

    /**
     * 앞 프레임에서 몇 프레임 뒤에 찍힌 프레임인가: 1 = 바로 다음, k = PC 가 k-1 장을 건너뛰었다, 0 = 이어지지 않는다 (PC 시각이 거꾸로
     * 갔다, {@link #STEP_MAX} 프레임 넘게 벌어졌다). PC 시각을 모르면 박자로 본다: 닿을 수 있는 첫 박자가 앞 프레임의 다음다음 안이면 바로 다음
     */
    private int stride(long pcNs, long reach, long last) {
        if (pcNs == NO_PC_TIME || lastPcNs == NO_PC_TIME) return reach <= last + 2 ? 1 : 0;
        long gap = pcNs - lastPcNs;
        if (gap < 0) return 0;
        if (gap * 100 < frameNs * JOINED_PERCENT) return 1;
        long steps = (gap + frameNs / 2) / frameNs;
        return steps > STEP_MAX ? 0 : (int) Math.max(2, steps);
    }

    /** 버린다: 버린 프레임은 박자를 쓰지 않아 뒤의 프레임이 한 박자씩 당겨진다. 그 뒤의 받이는 짧게 지켜본다 */
    private Slot drop(long pcNs, long nowNs) {
        stats.dropped++;
        lastPcNs = pcNs;
        settled();
        return DROP;
    }

    /** 받이를 당겼다 (버려서, 또는 빈 박자를 줄여서): 당긴 뒤의 받이는 짧게 지켜본다 */
    private void settled() {
        watchSinceNs = Long.MIN_VALUE;
        watchForNs = SETTLE_FRESH_NS;
    }

    /**
     * 이 프레임이 제때보다 얼마나 늦게 나왔나. 제때 = (지금 − PC 시각)의 최근 바닥: 스트림 PC 는 프레임을 고른 간격으로 찍으니,
     * 그 값이 가장 작았던 프레임이 PC·망·디코더를 막힘 없이 지난 프레임이다. 바닥은 {@link #FLOOR_NS} 두 칸(5~10초)의 최소로 둔다:
     * PC 와 폰의 시계가 수십 ppm 어긋나고(10초에 0.5ms 안쪽), 망의 길이 바뀌면 그만큼 옮겨 가야 한다. PC 시각을 모르면 0
     */
    private long late(long nowNs, long pcNs) {
        if (pcNs == NO_PC_TIME) return 0;
        long off = nowNs - pcNs;
        long floor = Math.min(floorOldNs, floorNewNs);
        if (floorAtNs == Long.MIN_VALUE || Math.abs(off - floor) > FLOOR_JUMP_NS) {
            floorOldNs = floorNewNs = off;
            floorAtNs = nowNs;
        } else if (nowNs - floorAtNs >= FLOOR_NS) {
            floorOldNs = floorNewNs;
            floorNewNs = off;
            floorAtNs = nowNs;
        } else {
            floorNewNs = Math.min(floorNewNs, off);
        }
        return off - Math.min(floorOldNs, floorNewNs);
    }

    /**
     * 깊어진 받이가 쓰이지 않은 채 오래 서 있었나 (그러면 이 프레임을 버려 한 박자 당긴다).
     * 쓰이지 않았다 = 지켜본 동안 모든 프레임이 한 박자 앞에도 닿았다 (가장 짧았던 기다림이 한 박자 + 닿는 여유 이상).
     * 당긴 뒤의 받이가 slack 보다 얕아지면 당기지 않는다: 새로 시작해도 그 자리로 돌아온다.
     * 밀리거나 새로 시작하면 처음부터 다시 지켜본다
     */
    private boolean unused(long nowNs, long target, long lateNs, long margin, boolean pushed, boolean fresh) {
        long waitNs = latchNs + target * periodNs - nowNs, heldNs = waitNs + lateNs;
        if (pushed || fresh || watchSinceNs == Long.MIN_VALUE) {
            // 밀린 프레임 자신의 기다림은 넣지 않는다: 그 프레임 때문에 깊어진 받이를 그 뒤로 쓰는지를 본다
            if (pushed) watchForNs = SETTLE_NS;
            else if (fresh || watchForNs == 0) watchForNs = SETTLE_FRESH_NS;
            watchSinceNs = nowNs;
            watchMinWaitNs = pushed ? Long.MAX_VALUE : waitNs;
            return false;
        }
        watchMinWaitNs = Math.min(watchMinWaitNs, waitNs);
        if (nowNs - watchSinceNs < watchForNs) return false;
        boolean spare = watchMinWaitNs >= periodNs + margin && heldNs - periodNs >= slack() - PC_GRAIN_NS;
        watchSinceNs = nowNs;
        watchForNs = SETTLE_NS;
        watchMinWaitNs = waitNs;
        return spare;
    }

    /** 박자 길이 (ns). 아직 모르면 0 */
    synchronized long periodNs() {
        return periodNs;
    }


    /** 지난번 읽은 뒤로 센 것 (읽으면 새로 센다) */
    synchronized Stats stats() {
        Stats s = stats;
        s.periodNs = periodNs;
        s.marginNs = periodNs > 0 ? Math.min(marginNs, periodNs) : marginNs;
        s.slackNs = slack();
        s.frameNs = frameNs;
        if (s.sent > 0) {
            s.heldAvgMs = s.heldSumNs / 1e6 / s.sent;
            s.leadAvgMs = s.leadSumNs / 1e6 / s.sent;
            s.leadMaxMs = s.leadMaxNs / 1e6;
            s.lateMaxMs = s.lateMaxNs / 1e6;
        }
        stats = new Stats();
        return s;
    }

    /** 페이서가 프레임들을 어떻게 보냈는지 */
    static final class Stats {
        /** 디코더가 내놓은 프레임 수 (보냄·버림·박자 모름·박자 느림의 합) */
        int frames;
        /** 박자를 정해 보낸 프레임 수 */
        int sent;
        /** 그 가운데 새로 시작한 것 (처음, 스트림 PC 가 네 프레임 넘게 쉰 뒤) */
        int fresh;
        /** 그 가운데 건너 이은 것: 스트림 PC 가 프레임을 건너뛴 만큼 박자를 띄워 놓았다 (30·24fps 영상은 프레임마다) */
        int stepped;
        /** 건너 이은 것 가운데 깊은 받이를 당기느라 빈 박자를 줄여 놓은 것. 영상에서는 한 장면이 한 박자 짧게 보였다 */
        int pulled;
        /** 그 가운데 늦게 나와 이어진 박자에 닿지 못하고 밀린 것. 끊김이다: 모니터에 앞 장면이 한 박자 더 보였다 */
        int pushed;
        /** 밀려서 새 프레임 없이 지나간 박자 수 */
        long emptyBeats;
        /** 버린 프레임 (flooded + drained) */
        int dropped;
        /** 늦음 받이가 한도를 넘어 버림 (망이 멈췄다 몰려 옴, 스트림이 박자보다 빠름) */
        int flooded;
        /** 깊어진 받이가 쓰이지 않아 당기려고 버림 */
        int drained;
        /** 박자를 아직 몰라 시각표 없이 바로 보냄 */
        int unknown;
        /** 박자가 스트림보다 느려 시각표 없이 바로 보냄 ({@link #warning}) */
        int slow;
        /** 보낸 프레임의 늦음 받이 평균, 가장 늦게 나온 프레임이 늦은 정도 */
        double heldAvgMs, lateMaxMs;
        /** 보낸 때부터 표시 예정 시각까지 (집는 시각을 기다림 + 집힌 뒤 표시까지) */
        double leadAvgMs, leadMaxMs;
        /** 박자 길이 (0 = 아직 모름), 실제로 쓴 닿는 여유 (한 박자를 넘지 않는다), 늦음 받이의 기본, 스트림 한 프레임의 길이 */
        long periodNs, marginNs, slackNs, frameNs;
        private long heldSumNs, leadSumNs, leadMaxNs, lateMaxNs;

        /** 박자가 스트림보다 느려 시각표 없이 보낸 것이 있으면 경고 한 줄, 없으면 null */
        @NotShown("로그에만 나가는 글")
        String warning() {
            if (slow == 0) return null;
            return String.format(Locale.US, "자체 페이서: 박자(%.2f Hz)가 스트림(%.2f fps)보다 느려 %d장을 시각표 없이 보냈다 — 박자마다 가장 새 것만"
                            + " 표시되고 나머지는 SurfaceFlinger 가 버린다 (화면 주사율·앱 주사율 제한 확인)",
                    1e9 / periodNs, 1e9 / frameNs, slow);
        }

        @NotShown("로그에만 나가는 글")
        @Override public String toString() {
            return String.format(Locale.US, "자체 페이서 %d장 (박자 %.4f ms, 닿는 여유 %.1f ms, 늦음 받이 %.0f ms 부터): 보냄 %d · 새로 시작 %d"
                            + " · 건너 이음 %d (당겨 놓음 %d) · 늦어서 밀림 %d (빈 박자 %d) · 버림 %d (넘침 %d · 당김 %d) · 박자 모름 %d · 박자 느림 %d"
                            + " | 늦음 받이 평균 %.1f ms · 가장 늦은 프레임 %.1f ms | 보냄→표시 예정 %.1f/%.1f ms(평균/최대)",
                    frames, periodNs / 1e6, marginNs / 1e6, slackNs / 1e6, sent, fresh, stepped, pulled, pushed, emptyBeats, dropped, flooded, drained,
                    unknown, slow,
                    heldAvgMs, lateMaxMs, leadAvgMs, leadMaxMs);
        }
    }
}
