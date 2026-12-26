package io.github.gjaku1031.pocketop.moonlight;

import static io.github.gjaku1031.pocketop.moonlight.AudioBacklog.Fate.LATE;
import static io.github.gjaku1031.pocketop.moonlight.AudioBacklog.Fate.PLAY;
import static io.github.gjaku1031.pocketop.moonlight.AudioBacklog.Fate.TRIM;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * 밀린 소리 줄이기 ({@link AudioBacklog}). 앞의 시험들은 20분짜리 스트림의 모의로 전(상류의 40ms 문턱만)과 견준다. 망은 5ms 묶음을
 * 차례대로 넘기고, 폰은 10ms 짜리 출력 버퍼에서 4ms 씩 제 시계로 꺼내 간다. 뒤의 시험들은 규칙 하나씩과 이은 자리의 파형을 본다.
 */
class AudioBacklogTest {
    private static final int RATE = 48_000, FRAMES = 240, PACKET_MS = 5;

    // ================= 전과 견주기 =================

    /** 모의 한 번의 결과 */
    private static final class Run {
        int late, trimmed, dry;
        double dryMs, delayMs;

        @Override public String toString() {
            return String.format(Locale.US, "버림 %3d  다듬음 %3d  빔 %3d (%4.0fms)  평균 지연 %4.1fms", late, trimmed, dry, dryMs, delayMs);
        }
    }

    /**
     * 20분 스트림의 모의.
     *
     * @param ours      밀린 소리 줄이기를 쓸지. false 면 전과 같다
     * @param slowPpm   폰의 소리 시계가 PC 보다 느린 정도 (백만분율, 음수면 빠르다)
     * @param lateShare 5~35ms 늦게 오는 묶음의 비율
     * @param stallsAt  망이 110ms 멈추는 시각들 (초)
     */
    private static Run stream(boolean ours, double slowPpm, double lateShare, int... stallsAt) {
        int seconds = 1200, packets = seconds * 1000 / PACKET_MS, burst = 192, buffer = 2 * FRAMES;
        Random random = new Random(1);
        long[] delay = new long[packets];
        for (int i = 0; i < packets; i++) {
            delay[i] = random.nextInt(1000);
            if (random.nextDouble() < lateShare) delay[i] += 5_000 + random.nextInt(30_000);
        }
        for (int at : stallsAt) for (int i = 0; i < 22; i++) delay[at * 200 + i] = 110_000 - i * 5_000L;
        AudioBacklog backlog = new AudioBacklog(RATE, FRAMES, 2);
        short[] pcm = new short[FRAMES * 2];
        Run run = new Run();
        long comesAt = delay[0], samples = 0;
        int come = 0, taken = 0, ring = 0, writing = 0, underruns = 0;
        boolean started = false, empty = false;
        double nextBurst = 0, burstUs = burst * 1e6 / RATE * (1 + slowPpm / 1e6);
        for (long now = 0; now < seconds * 1_000_000L; now += 250) {
            while (come < packets && comesAt <= now) {
                come++;
                if (come < packets) comesAt = Math.max(comesAt, come * 5_000L + delay[come]);
            }
            while (true) {
                int room = Math.min(writing, buffer - ring);   // 쓰기는 자리가 날 때까지 막힌다
                ring += room;
                writing -= room;
                if (writing > 0 || taken == come) break;
                int pendingMs = (come - ++taken) * PACKET_MS;
                AudioBacklog.Fate fate = ours ? backlog.take(pcm, pendingMs, underruns) : pendingMs >= 40 ? LATE : PLAY;
                if (fate == LATE) run.late++;
                else if (fate == TRIM) run.trimmed++;
                else writing = FRAMES;
            }
            if (!started && ring == buffer) {
                started = true;
                nextBurst = now;
            }
            if (started && nextBurst <= now) {
                nextBurst += burstUs;
                if (ring < burst) {
                    if (!empty) run.dry++;
                    run.dryMs += (burst - ring) * 1000.0 / RATE;
                }
                empty = ring < burst;
                ring = Math.max(0, ring - burst);
            }
            if (now % 1_000_000 == 0) underruns = run.dry;
            run.delayMs += (come - taken) * PACKET_MS + (ring + writing) * 1000.0 / RATE;
            samples++;
        }
        run.delayMs /= samples;
        return run;
    }

    /** 앞뒤를 재서 표로 찍고, 버린 수·빈 수·평균 지연이 하나도 늘지 않았는지 본다. 돌려주는 값은 {전, 뒤} */
    private static Run[] compare(String net, double slowPpm, double lateShare, int... stallsAt) {
        Run before = stream(false, slowPpm, lateShare, stallsAt), after = stream(true, slowPpm, lateShare, stallsAt);
        System.out.println(net + "\n  전 " + before + "\n  뒤 " + after);
        assertTrue(after.late <= before.late, "버린 수가 늘었다: " + net);
        assertTrue(after.dry <= before.dry, "출력이 빈 수가 늘었다: " + net);
        assertTrue(after.delayMs <= before.delayMs + 0.01, "소리가 더 늦어졌다: " + net);
        return new Run[] {before, after};
    }

    @Test void 고른_망에서는_아무것도_하지_않는다() {
        Run[] r = compare("고른 망", 0, 0);
        assertEquals(0, r[1].trimmed);
        assertEquals(0, r[1].dry);
    }

    @Test void 한_번_크게_멈춘_뒤_밀린_소리가_1분_남짓이면_준다() {
        Run[] r = compare("한 번 크게 멈춘 망 (5분에 110ms)", 0, 0, 300);
        assertTrue(r[0].delayMs - r[1].delayMs > 8, "평균 지연이 8ms 넘게 준다");
        assertTrue(r[1].trimmed <= 5, "남는 만큼만 뺀다: " + r[1].trimmed);
    }

    @Test void 계속_흔들리는_망에서는_받아_주던_소리를_빼지_않는다() {
        Run[] r = compare("계속 흔들리는 망 (0.3% 가 5~35ms 늦음)", 0, 0.003);
        assertEquals(r[0].dry, r[1].dry);
        compare("계속 흔들리고 두 번 크게 멈춘 망", 0, 0.003, 300, 800);
    }

    @Test void 시계가_느린_폰에서_버리던_묶음이_없어진다() {
        for (int ppm : new int[] {35, 200}) {
            Run[] r = compare("폰의 시계가 " + ppm + "ppm 느림, 두 번 멈춤", ppm, 0, 300, 800);
            int stalls = stream(false, 0, 0, 300, 800).late;
            assertTrue(r[0].late > stalls && r[1].late <= stalls + 2, "멈춤에서 버린 것만 남는다: " + r[1].late);
        }
    }

    @Test void 시계가_빠른_폰에서_더_자주_비지_않는다() {
        compare("폰의 시계가 35ppm 빠름, 두 번 멈춤", -35, 0, 300, 800);
        compare("폰의 시계가 100ppm 빠름, 두 번 멈춤", -100, 0, 300, 800);
        compare("폰의 시계가 100ppm 빠름, 붙자마자 멈춤", -100, 0, 20, 800);
    }

    // ================= 규칙 =================

    private final AudioBacklog backlog = new AudioBacklog(RATE, FRAMES, 2);
    private final short[] pcm = new short[FRAMES * 2];

    /** seconds 초 동안 밀린 양이 pendingMs 로 고를 때 뺀 묶음 수 */
    private int trims(int seconds, int pendingMs, int underruns) {
        int n = 0;
        for (int i = 0; i < seconds * 200; i++) if (backlog.take(pcm, pendingMs, underruns) == TRIM) n++;
        return n;
    }

    @Test void 일분_내내_남아_있던_소리만_뺀다() {
        assertEquals(0, trims(59, 35, 0));
        assertEquals(1, trims(1, 35, 0));
        assertEquals(0, trims(1, 0, 0), "한 번이라도 다 쓰였으면");
        assertEquals(0, trims(59, 35, 0), "1분을 다시 본다");
    }

    @Test void 여유까지만_뺀다() {
        assertEquals(0, trims(300, 10, 0));
        assertEquals(0, trims(300, AudioBacklog.MARGIN_MS, 0));
        assertTrue(trims(300, AudioBacklog.MARGIN_MS + PACKET_MS, 0) > 0);
    }

    @Test void 저절로_줄고_있으면_빼지_않는다() {
        assertEquals(0, trims(40, 35, 0) + trims(30, 30, 0) + trims(30, 25, 0) + trims(30, 20, 0));
    }

    @Test void 크게_멈춘_뒤에는_1분을_다시_본다() {
        assertTrue(trims(62, 35, 0) > 0);
        for (int pendingMs = 70; pendingMs >= 40; pendingMs -= PACKET_MS) assertEquals(LATE, backlog.take(pcm, pendingMs, 0));
        assertEquals(0, trims(55, 35, 0), "멈춤이 잦으면 밀린 소리가 다음 멈춤을 조금 줄여 준다");
        assertTrue(trims(10, 35, 0) > 0);
    }

    @Test void 출력이_비면_여유를_늘리고_위_한도에서_멈춘다() {
        trims(4, 0, 3);
        assertEquals(10, backlog.marginMs(), "처음 읽은 수는 소리가 오기 전의 것이다");
        for (int n = 4; n < 10; n++) trims(4, 0, n);
        assertEquals(AudioBacklog.MARGIN_MAX_MS, backlog.marginMs());
        assertEquals(0, trims(120, 30, 9), "늘린 여유 안쪽은 빼지 않는다");
    }

    @Test void 크게_멈춰서_빈_것은_여유로_막을_수_없어_세지_않는다() {
        trims(4, 0, 0);
        assertEquals(LATE, backlog.take(pcm, 100, 0));
        trims(4, 35, 1);
        assertEquals(10, backlog.marginMs());
    }

    @Test void 오래_비지_않으면_여유를_줄이고_다시_비면_그_아래로는_줄이지_않는다() {
        int clean = AudioBacklog.CLEAN_MS / 1000;
        trims(4, 0, 0);
        trims(4, 0, 1);
        assertEquals(15, backlog.marginMs());
        trims(clean + 4, 0, 1);
        assertEquals(10, backlog.marginMs());
        trims(4, 0, 2);
        trims(3 * clean, 0, 2);
        assertEquals(15, backlog.marginMs());
    }

    // ================= 이은 자리 =================

    /** 440Hz 소리의 n 번째 묶음. 왼쪽과 오른쪽은 서로 뒤집힌 것이다 */
    private static short[] tone(int n) {
        short[] pcm = new short[FRAMES * 2];
        for (int f = 0; f < FRAMES; f++) {
            pcm[2 * f] = (short) Math.round(20_000 * Math.sin(2 * Math.PI * 440 * (n * FRAMES + f) / RATE));
            pcm[2 * f + 1] = (short) -pcm[2 * f];
        }
        return pcm;
    }

    /** 이어 붙인 소리에서 같은 채널의 이웃한 샘플이 가장 크게 뛴 값 */
    private static int largestStep(List<short[]> played) {
        int largest = 0;
        int[] last = {played.get(0)[0], played.get(0)[1]};
        for (short[] pcm : played) {
            for (int i = 0; i < pcm.length; i++) {
                largest = Math.max(largest, Math.abs(pcm[i] - last[i % 2]));
                last[i % 2] = pcm[i];
            }
        }
        return largest;
    }

    @Test void 뺀_자리와_버린_자리의_파형이_끊기지_않는다() {
        List<short[]> smooth = new ArrayList<>(), cut = new ArrayList<>(), whole = new ArrayList<>();
        int trimmed = 0, late = 0;
        for (int n = 0; n < 70 * 200; n++) {
            short[] pcm = tone(n);
            // 첫 초에 일곱 묶음을 잇달아 버리고, 1분 뒤부터 2초마다 한 묶음씩 뺀다
            AudioBacklog.Fate fate = backlog.take(pcm, n >= 100 && n < 107 ? 70 : 35, 0);
            whole.add(tone(n));
            if (fate == TRIM) trimmed++;
            if (fate == LATE) late++;
            if (fate != PLAY) continue;
            smooth.add(pcm);
            cut.add(tone(n));
        }
        assertEquals(7, late);
        assertTrue(trimmed > 0);
        int natural = largestStep(whole);
        assertTrue(largestStep(cut) > 5 * natural, "그냥 이으면 뛴다: " + largestStep(cut));
        assertTrue(largestStep(smooth) < natural * 1.2, "이은 자리: " + largestStep(smooth) + ", 원래 소리: " + natural);
    }
}
