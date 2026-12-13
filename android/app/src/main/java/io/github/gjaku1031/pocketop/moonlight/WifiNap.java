package io.github.gjaku1031.pocketop.moonlight;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 와이파이 쉼 알아보기 (#305, F-36, GLOSSARY "와이파이 쉼"): LTE 가 붙어 있는 동안 와이파이 라디오가 2.05~2.3초마다 0.2초씩 쉬는 것을
 * 문라이트 프레임 흐름에서 알아보고, 폰 머리줄에 한 줄을 띄울지 정하는 순수 module. 사용자 결정(12-06): 알려 주기만 한다 —
 * 그 멈춤을 가리는 지연 큰 받이는 만들지 않는다.
 * <p>
 * 꼴: 스트림 PC 는 고르게 보냈는데(PC 간격이 짧다) 폰이 받은 간격만 {@value #HOLE_MIN_MS}~{@value #HOLE_MAX_MS}ms 비는 자리
 * ({@link #holes}, 받음 구멍)가 {@value #BEAT_MIN_MS}~{@value #BEAT_MAX_MS}ms 간격으로 {@value #RUN}번 이상 잇달아 온다
 * ({@link #napRun}). 펌웨어의 2000TU(2.048초) 타이머로 보이는 박자다 (F-36: 12-02 ping 실측 간격 2.05~2.29초, 멈춤 0.22~0.31초).
 * 글의 할 일은 모바일 데이터가 켜져 있으면 그것을 끄기, 꺼져 있으면 공유기 채널 바꾸기다 (#65: 꺼 두어도 통화·문자로 LTE 가 붙을 때 쉰다).
 * 여기서 보는 것은 멈춤의 박자뿐이고 그 순간의 까닭은 재지 않는다. 그래서 화면의 글은 증상과 해 볼 일만 말하고 LTE 탓이라고 하지 않는다.
 * <ul>
 * <li>PC 도 쉰 자리(멈춘 화면·드문 갱신: PC 간격이 받음 간격의 절반을 넘음)는 구멍이 아니다.
 * <li>한 번뿐인 멈춤(남의 앱의 훑기 1.6초, 망 혼잡)은 박자가 없어 알리지 않는다.
 * </ul>
 * <p>
 * 스레드: 연결마다 통계 스레드의 {@link Watch} 가 10초마다 본다 ({@link RelaunchDecision.Watch} 와 같은 자리). 본 것은 메인 스레드의
 * {@link Notice} 로 넘기고 ({@link MoonlightStream.Events#wifiNap}), 머리줄은 Notice 가 보이는 동안 글을 띄운다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 테스트).
 */
@NotShown("디버그 인텐트의 답과 로그")
final class WifiNap {
    private WifiNap() { }

    // ================= 문턱 표 =================
    /** 받음 구멍의 가장 짧은 길이 (ms): 60fps 한 프레임의 9배. 측정 도구(wifi-pause.py)의 "멈춤" 문턱과 같다 */
    static final long HOLE_MIN_MS = 150;
    /** 받음 구멍의 가장 긴 길이 (ms): 라디오 쉼은 0.2~0.3초다. 훑기(1.6초)·망 끊김은 넣지 않는다 */
    static final long HOLE_MAX_MS = 600;
    /** 이웃한 구멍 사이 (시작에서 시작까지, ms). 2.048초 ± 받은 시각의 흔들림(한 프레임)과 F-36 의 실측 2.05~2.29초를 품고 그 밖은 좁힌다 */
    static final long BEAT_MIN_MS = 1_950, BEAT_MAX_MS = 2_400;
    /**
     * 그 간격으로 잇달아 온 구멍이 이만큼이면 와이파이 쉼이다 (F-36: LTE 묶음 하나에 네댓 번, 11초에 다섯 번). 셋이면 구멍이 평균
     * 10초에 하나인 혼잡한 망에서 우연히 시간당 한 번쯤 맞는다 (#416 리뷰 모의)
     */
    static final int RUN = 4;
    /** 10초마다 보는 최근 프레임의 길이 (초): 박자 넷(6초 남짓)을 품고, 68초 칸 전부를 복사하지 않게 ({@link FrameTrace#netHoles}) */
    static final int WINDOW_SECONDS = 15;
    /**
     * 마지막으로 본 뒤 머리줄 글을 두는 시간 (ms). 멈춤이 그쳤는데 글이 남아 있으면 지금도 멈추는 것으로 읽힌다 (사용자 12-13).
     * 10초마다 보므로 마지막 멈춤부터는 길어야 1분 10초다
     */
    static final long SHOW_MS = 60_000;

    // ================= 받음 구멍 =================
    /** 받음 구멍 하나: 앞 프레임을 받은 시각과 다음 프레임까지 빈 길이 */
    static final class Hole {
        final long atMs, lengthMs;

        Hole(long atMs, long lengthMs) {
            this.atMs = atMs;
            this.lengthMs = lengthMs;
        }
    }

    /**
     * 프레임들(오래된 것부터)의 받음 구멍: 받은 시각 간격이 {@value #HOLE_MIN_MS}~{@value #HOLE_MAX_MS}ms 인데 PC 시각 간격은 그 절반
     * 이하인 자리. 시각이 0(모름)인 짝은 건너뛴다. 번호가 이어졌는지는 보지 않는다: 쉬는 동안 잃은 프레임이 있어도 PC 간격이 짧으면 망 쪽이다
     */
    static List<Hole> holes(long[] pcMs, long[] receivedMs) {
        List<Hole> out = new ArrayList<>();
        for (int i = 1; i < receivedMs.length; i++) {
            if (receivedMs[i] == 0 || receivedMs[i - 1] == 0 || pcMs[i] == 0 || pcMs[i - 1] == 0) continue;
            long got = receivedMs[i] - receivedMs[i - 1];
            if (got < HOLE_MIN_MS || got > HOLE_MAX_MS) continue;
            if ((pcMs[i] - pcMs[i - 1]) * 2 > got) continue;
            out.add(new Hole(receivedMs[i - 1], got));
        }
        return out;
    }

    /** 박자로 이어진 구멍들 ({@link #napRun}) */
    static final class Run {
        final int count;
        final long firstMs, lastMs, minBeatMs, maxBeatMs, minHoleMs, maxHoleMs;

        Run(List<Hole> holes, int from, int to) {
            count = to - from + 1;
            firstMs = holes.get(from).atMs;
            lastMs = holes.get(to).atMs;
            long minB = Long.MAX_VALUE, maxB = 0, minH = Long.MAX_VALUE, maxH = 0;
            for (int i = from; i <= to; i++) {
                long h = holes.get(i).lengthMs;
                minH = Math.min(minH, h);
                maxH = Math.max(maxH, h);
                if (i == from) continue;
                long b = holes.get(i).atMs - holes.get(i - 1).atMs;
                minB = Math.min(minB, b);
                maxB = Math.max(maxB, b);
            }
            minBeatMs = minB;
            maxBeatMs = maxB;
            minHoleMs = minH;
            maxHoleMs = maxH;
        }

        /** 로그 글: 판정의 근거 */
        @Override public String toString() {
            return String.format(Locale.US, "PC 는 고르게 보냈는데 받음이 %d~%dms 빈 자리 %d번, 간격 %.2f~%.2f초 (%.1f초 동안)",
                    minHoleMs, maxHoleMs, count, minBeatMs / 1e3, maxBeatMs / 1e3, (lastMs - firstMs) / 1e3);
        }
    }

    /**
     * 구멍들(오래된 것부터) 가운데 이웃한 간격이 모두 {@value #BEAT_MIN_MS}~{@value #BEAT_MAX_MS}ms 인 구멍이 {@value #RUN}개 이상 이어진
     * 가장 최근 구간. 없으면 null. 사이에 다른 구멍이 끼면 거기서 끊는다
     */
    static Run napRun(List<Hole> holes) {
        Run best = null;
        int start = 0;
        for (int i = 1; i <= holes.size(); i++) {
            boolean joined = i < holes.size() && onBeat(holes.get(i).atMs - holes.get(i - 1).atMs);
            if (joined) continue;
            if (i - start >= RUN) best = new Run(holes, start, i - 1);
            start = i;
        }
        return best;
    }

    private static boolean onBeat(long gapMs) { return gapMs >= BEAT_MIN_MS && gapMs <= BEAT_MAX_MS; }

    // ================= 통계 스레드: 연결마다 =================
    /**
     * 연결 하나에서 와이파이 쉼을 보는 눈 (통계 스레드만 쓴다, 엔진 Link 마다 하나). 10초마다 최근 {@value #WINDOW_SECONDS}초의 구멍을 받아,
     * 박자로 이어진 구간({@link #napRun})의 마지막 구멍이 앞서 답한 것보다 새로우면 답한다: 쉼이 이어지는 동안은 10초마다 다시 답해
     * 머리줄 글이 남게 하고, 이미 답한 구간을 다음 검사에서 다시 답하지 않는다
     */
    static final class Watch {
        /** 앞서 답한 구간의 마지막 구멍 (받은 시각 ms). 없으면 0 */
        private long toldMs;

        /** 새로 본 와이파이 쉼. 없으면 null */
        Run see(List<Hole> holes) {
            Run r = napRun(holes);
            if (r == null || r.lastMs <= toldMs) return null;
            toldMs = r.lastMs;
            return r;
        }
    }

    // ================= 메인 스레드: 머리줄 =================
    /**
     * 머리줄에 글을 둘지 (메인 스레드). 연결이 바뀌거나 끊겨도 잊지 않는다: 끊김이 잦아 사용자가 끊은 뒤에도 할 일이 보이게.
     * VPN 탓 손실({@link VpnLoss})도 이것을 쓴다
     */
    static final class Notice {
        private final long showMs;
        private long seenMs;
        private boolean seen;
        /** 마지막으로 봤을 때 모바일 데이터가 켜져 있었다 */
        private boolean mobileData;

        /** @param showMs 마지막으로 본 뒤 글을 두는 시간 (ms) */
        Notice(long showMs) { this.showMs = showMs; }

        /**
         * 와이파이 쉼을 봤다. nowMs 는 깊은 잠에도 흐르는 시계 ({@link MoonlightStream.Engine#elapsedMs}, 운영 SystemClock.elapsedRealtime):
         * 폰이 잠든 동안 멈추는 시계면 깨어난 뒤에도 글이 남는다
         */
        void seen(long nowMs) {
            seen = true;
            seenMs = nowMs;
        }

        void seen(long nowMs, boolean mobileData) {
            seen(nowMs);
            this.mobileData = mobileData;
        }

        boolean mobileData() { return mobileData; }

        /** 머리줄에 글을 둔다: 마지막으로 본 지 showMs 안 */
        boolean showing(long nowMs) { return seen && nowMs - seenMs < showMs; }
    }
}
