package io.github.gjaku1031.pocketop.moonlight;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayDeque;
import java.util.Locale;

/**
 * 디코더 멈춤 감시: MediaCodec 이 프레임을 계속 받는데 내놓지 않으면 키프레임을 일찍 요청하고, 다시 내놓기 시작하면 그동안
 * 삼킨 프레임을 "디코더 안에 있는 것" 에서 뺀다. 상류 Nightjar 의 고침(커밋 {@code 6c48bc70}, Nightjar #291 의
 * {@code MediaCodecRecovery})의 판정 조건과 문턱을 따라 우리 디코더에 맞게 다시 썼다 (android/moonlight/UPSTREAM.md).
 * <p>
 * 일부 하드웨어 디코더는 오류 없이 입력만 받고 출력을 멈춘다. 상류 Artemis 와 우리 디코더에는 이 상태를 찾는 것이 없어
 * 화면이 굳은 채 다음 손실이나 다시 붙을 때까지 머문다. 60fps 면 0.25초에 15장이 쌓인다.
 * <ul>
 * <li>멈춤: 마지막 출력 뒤 {@value #MIN_INPUTS}장 넘게, {@value #MIN_MS}ms 넘게 입력만 들어갔다. 입력 사이가 {@value #INPUT_GAP_MS}ms
 *     넘게 벌어지면 처음부터 다시 잰다 (멈춘 화면이라 스트림 PC 가 드물게 보내는 것, 망이 몰아 준 것은 멈춤이 아니다).
 * <li>렌더 스레드가 마지막 출력 뒤에 "꺼낼 것 없음" 을 보았어야 한다 ({@link #emptyPoll}). 못 보았으면 디코더가 아니라 화면으로
 *     보내는 쪽이 막힌 것이다: 꺼내지 못했을 뿐 디코더 안에 다 된 프레임이 있을 수 있다.
 * <li>디코더를 (다시) 설정한 뒤 한 장도 내놓지 않았으면 보지 않는다 (시작할 때는 IDR 을 기다리는 길이 따로 있다).
 * <li>같은 출력 수에서는 한 번만 요청한다. 다시 내놓은 뒤 또 멈추면 또 요청한다: 요청이 쏟아지지 않는다.
 * <li>되살아남: 요청 뒤 넣은 키프레임의 타임스탬프 이상인 출력이 나왔다. 그 출력이 실제로 넣은 프레임이어야 한다 (최근
 *     {@value #KEPT}장 안에서 찾는다. 코덱이 지어낸 타임스탬프나 늦게 온 옛 출력은 넘긴다). 그 앞에서 나오지 않은 것은 버려진 것이다.
 * </ul>
 * 상류의 1초 감시(2초에 요청, 4초에 flush, 그 뒤 reset)는 가져오지 않았다: 우리 디코더에는 그 감시가 없었고, 이번에 들인 것은
 * 일찍 요청하는 쪽이다. 요청한 키프레임까지 삼키면 화면은 전처럼 굳은 채다 (그 기록은 로그에 남는다).
 * <p>
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험). 입력 스레드와 렌더 스레드가 부르므로 모두 잠그고 한다. 시각은 인자로만 받는다.
 */
@NotShown("로그에만 나가는 글")
final class DecoderStall {
    /** 멈춤으로 보려면 마지막 출력 뒤 이만큼 넘게 넣었어야 한다 (상류 STALL_MIN_INPUTS) */
    static final int MIN_INPUTS = 12;
    /** 멈춤으로 보려면 마지막 출력 뒤 첫 입력부터 이만큼 지났어야 한다 (ms, 상류 STALL_MIN_MS) */
    static final int MIN_MS = 250;
    /** 입력 사이가 이만큼 넘게 벌어지면 처음부터 다시 잰다 (ms, 상류 STALL_INPUT_GAP_MS) */
    static final int INPUT_GAP_MS = 100;
    /** 되살아난 출력이 넣은 프레임인지 찾아보는 최근 입력 수. 상류는 지연 기록의 대기 목록에서 찾는다 */
    static final int KEPT = 512;

    /** 요청한 까닭: 마지막 출력 뒤 넣은 장 수와 그 시간 */
    static final class Request {
        final int accepted;
        final long elapsedMs;

        Request(int accepted, long elapsedMs) {
            this.accepted = accepted;
            this.elapsedMs = elapsedMs;
        }

        @Override public String toString() {
            return String.format(Locale.US, "출력 없이 %d장을 %dms 동안 받음", accepted, elapsedMs);
        }
    }

    /** 되살아남: 요청한 키프레임이 나왔는지(아니면 그 뒤 프레임), 요청부터 걸린 시간, 정리한(나오지 않은) 앞 프레임 수 */
    static final class Recovery {
        final boolean onKeyframe;
        final long afterMs;
        final int skipped;

        Recovery(boolean onKeyframe, long afterMs, int skipped) {
            this.onKeyframe = onKeyframe;
            this.afterMs = afterMs;
            this.skipped = skipped;
        }

        @Override public String toString() {
            return String.format(Locale.US, "%s 다시 나옴, 요청부터 %dms, 나오지 않은 앞 프레임 %d장 정리",
                    onKeyframe ? "요청한 키프레임부터" : "요청한 키프레임 뒤 프레임부터", afterMs, skipped);
        }
    }

    /** 요청 뒤 처음 넣은 키프레임 */
    private static final class Key {
        final long ptsUs, requestNs;
        final int inputsBefore;

        Key(long ptsUs, long requestNs, int inputsBefore) {
            this.ptsUs = ptsUs;
            this.requestNs = requestNs;
            this.inputsBefore = inputsBefore;
        }
    }

    /** 디코더를 (다시) 설정한 뒤 넣은 수·내놓은 수, 나오지 않아 정리한 수 */
    private int inputs, outputs, skipped;
    /** 최근 입력의 타임스탬프: k 번째 입력이 k % KEPT 자리에 */
    private final long[] recent = new long[KEPT];
    /** 렌더 스레드가 "꺼낼 것 없음" 을 본 때의 출력 수. 보지 못했으면 -1 */
    private int emptyAt = -1;
    /** 재는 중인 창: 시작할 때의 출력 수·입력 수·시각. 시각이 음수면 재지 않는 중 */
    private int watchOut, watchIn;
    private long watchNs = -1, previousInputNs;
    /** 요청한 때의 출력 수 (그 수에서는 다시 요청하지 않는다)와 시각. 요청한 키프레임을 넣으면 시각은 -1 */
    private int requestedAt = -1;
    private long requestedNs = -1;
    /** 넣었지만 아직 나오지 않은 요청 키프레임들 (먼저 넣은 것부터). 늦게 나와 또 멈추면 둘이 될 수 있다 */
    private final ArrayDeque<Key> keys = new ArrayDeque<>();
    /** 연결 뒤 멈춤으로 요청한 수 (통계 스레드가 읽는다) */
    private long requests;

    /** 디코더를 (다시) 설정했거나 flush·reset 해 안이 비었다. 디코더를 만지는 스레드들이 멈춘 채 부른다 */
    synchronized void reset() {
        inputs = outputs = skipped = 0;
        emptyAt = -1;
        watchNs = -1;
        requestedAt = -1;
        requestedNs = -1;
        keys.clear();
    }

    /**
     * 입력 스레드: 키프레임이 아닌 프레임을 넣기 전. 멈춤이면 그 까닭을 주고, 그러면 이 프레임은 넣지 말고 키프레임을 요청한다.
     * 아니면 null. 디코더가 복구 중이거나 IDR 을 기다리는 중이면 부르지 않는다 (그 길이 이미 요청한다)
     */
    synchronized Request check(long nowNs) {
        if (watchNs < 0 || outputs != watchOut || nowNs - previousInputNs > INPUT_GAP_MS * 1_000_000L) {
            watchOut = outputs;
            watchIn = inputs;
            watchNs = nowNs;
        }
        previousInputNs = nowNs;
        long elapsedNs = nowNs - watchNs;
        if (outputs == 0 || elapsedNs < MIN_MS * 1_000_000L || inputs - watchIn < MIN_INPUTS) return null;
        if (emptyAt != outputs) {
            // 렌더 스레드가 마지막 출력 뒤 디코더가 빈 것을 보지 못했다: 화면으로 보내는 쪽이 막힌 것이다
            watchNs = -1;
            return null;
        }
        if (outputs == requestedAt) return null;
        requestedAt = outputs;
        requestedNs = nowNs;
        requests++;
        return new Request(inputs - watchIn, elapsedNs / 1_000_000L);
    }

    /** 입력 스레드: 프레임 하나를 디코더에 넣는다 (넣기 전에 부른다: 렌더 스레드가 그 출력을 먼저 볼 수 있다) */
    synchronized void queued(long ptsUs, boolean keyframe) {
        recent[inputs % KEPT] = ptsUs;
        if (keyframe) {
            watchNs = -1;
            if (requestedNs >= 0) {
                if (keys.size() == KEPT) keys.removeFirst();
                keys.addLast(new Key(ptsUs, requestedNs, inputs));
                requestedNs = -1;
            }
        }
        inputs++;
    }

    /** 입력 스레드: {@link #queued} 로 알린 프레임을 디코더가 받지 않았다 */
    synchronized void rejected(long ptsUs) {
        if (inputs > 0) inputs--;
        Key last = keys.peekLast();
        if (last != null && last.ptsUs == ptsUs) {
            keys.removeLast();
            requestedNs = last.requestNs;
        }
    }

    /** 렌더 스레드: 디코더가 프레임 하나를 내놓았다 (화면으로 보내든 버리든). 요청 뒤 되살아난 첫 출력이면 그 기록 */
    synchronized Recovery output(long ptsUs, long nowNs) {
        Recovery recovery = null;
        Key first = keys.peekFirst();
        if (first != null && ptsUs >= first.ptsUs) {
            int before = inputIndex(ptsUs);
            Key key = null;
            if (before >= 0 || hasKey(ptsUs)) {
                while (!keys.isEmpty() && keys.peekFirst().ptsUs <= ptsUs) key = keys.removeFirst();
            }
            if (key != null) {
                // 지난 입력이 KEPT 장을 넘어 되살아난 프레임을 못 찾으면 요청한 키프레임 자리로 센다 (타임스탬프가 같을 때만 여기 온다)
                if (before < 0) before = key.inputsBefore;
                int gone = Math.max(0, before - outputs - skipped);
                skipped += gone;
                recovery = new Recovery(ptsUs == key.ptsUs, (nowNs - key.requestNs) / 1_000_000L, gone);
            }
        }
        outputs++;
        return recovery;
    }

    /** 렌더 스레드: 디코더에 꺼낼 것이 없었다 (기다렸다 빈손). 출력마다 첫 번만 부르면 된다 */
    synchronized void emptyPoll() {
        emptyAt = outputs;
    }

    /** 디코더 안에 있다고 보는 장 수: 넣은 것 − 나온 것 − 나오지 않고 버려진 것 */
    synchronized int inDecoder() {
        return inputs - outputs - skipped;
    }

    /** 연결 뒤 멈춤으로 키프레임을 요청한 수 */
    synchronized long requests() {
        return requests;
    }

    /** ptsUs 인 프레임이 몇 번째 입력인지 (그 앞에 넣은 수). 최근 KEPT 장에 없으면 -1. 타임스탬프는 늘 커진다 */
    private int inputIndex(long ptsUs) {
        for (int k = inputs - 1; k >= 0 && k >= inputs - KEPT; k--) {
            long pts = recent[k % KEPT];
            if (pts == ptsUs) return k;
            if (pts < ptsUs) return -1;
        }
        return -1;
    }

    private boolean hasKey(long ptsUs) {
        for (Key k : keys) if (k.ptsUs == ptsUs) return true;
        return false;
    }
}
