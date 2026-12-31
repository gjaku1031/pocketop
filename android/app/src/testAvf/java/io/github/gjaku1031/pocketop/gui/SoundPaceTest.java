package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.Random;

class SoundPaceTest {
    private static final int RATE = 48_000, PACKET = 1024;

    /** 게스트가 제 시계로 보내는 소리를 폰의 시계로 내는 흉내 */
    private static final class Phone {
        final SoundPace pace = new SoundPace();
        /** 폰의 시계가 게스트보다 몇 배 빠른지 */
        final double speed;
        final float[] in = new float[SoundPace.MAX * 2];
        double pending, at, highest;
        long sent;
        float last, jump;
        int holes;
        boolean joined;

        Phone(double speed) { this.speed = speed; }

        /** 게스트의 시계로 sent 표본째까지의 묶음이 late 초 늦게 왔다 */
        void packet(double late) {
            double now = Math.max(at, (sent + PACKET) / (double) RATE + late);
            double left = pending - (now - at) * RATE * speed;
            at = now;
            if (left < 0 && joined) holes++;
            if (left < 0) last = 0;   // 비어서 이미 소리가 없다
            pending = Math.max(0, left);
            for (int i = 0; i < PACKET; i++, sent++) in[i * 2] = in[i * 2 + 1] = tone(sent);
            int n = pace.take(in, PACKET, (int) pending, joined);
            joined = true;
            for (int i = 0; i < n; i += 2) {
                jump = Math.max(jump, Math.abs(pace.out[i] - last));
                last = pace.out[i];
                assertEquals(last, pace.out[i + 1], "왼쪽과 오른쪽이 어긋났다");
            }
            pending += n / 2.0;
            highest = Math.max(highest, pending);
        }

        void minutes(double m, Random jitter, double most) {
            for (long until = sent + (long) (m * 60 * RATE); sent < until; ) packet(jitter.nextDouble() * most);
        }
    }

    /** 440Hz. 이웃한 표본은 많아야 0.029 다르다 */
    private static float tone(long k) { return (float) (0.5 * Math.sin(2 * Math.PI * 440 * (k % RATE) / RATE)); }

    private static double ms(double frames) { return frames * 1000 / RATE; }

    @Test void 폰의_시계가_느려도_한_시간_뒤에_소리가_밀리지_않는다() {
        Phone p = new Phone(0.9998);
        p.minutes(60, new Random(1), 0.008);
        assertEquals(0, p.holes, p.pace.toString());
        assertTrue(ms(p.highest) < 75, "가장 많이 밀린 양 " + ms(p.highest) + "ms, " + p.pace);
        assertTrue(p.jump < 0.06, "튄 크기 " + p.jump);
    }

    @Test void 폰의_시계가_빨라도_한_시간_동안_비지_않는다() {
        Phone p = new Phone(1.0002);
        p.minutes(60, new Random(2), 0.008);
        assertEquals(0, p.holes, p.pace.toString());
        assertTrue(p.jump < 0.06, "튄 크기 " + p.jump);
    }

    @Test void 자주_늦으면_여유를_배워_비지_않게_된다() {
        Phone p = new Phone(1);
        p.minutes(5, new Random(3), 0.045);
        int learned = p.holes;
        p.minutes(30, new Random(4), 0.045);
        assertTrue(learned <= 6, "배우는 동안 빈 수 " + learned);
        assertEquals(learned, p.holes, "배운 뒤에 빈 수");
        assertTrue(ms(p.highest) < 150, "가장 많이 밀린 양 " + ms(p.highest));
    }

    @Test void 멎었다_깨면_밀린_것을_버리고_지금_소리로_돌아온다() {
        Phone p = new Phone(1);
        p.minutes(1, new Random(5), 0.008);
        double behind = p.sent / (double) RATE + 1.5;   // 1.5초 동안 온 것을 한꺼번에 받는다
        while (p.sent / (double) RATE < behind) p.packet(Math.max(0, behind - (p.sent + PACKET) / (double) RATE));
        p.highest = 0;
        p.minutes(0.1, new Random(6), 0.008);
        double settled = p.pending;
        p.minutes(1, new Random(7), 0.008);
        assertTrue(ms(settled) < 80, "6초 뒤에 밀린 양 " + ms(settled));
        assertTrue(p.jump < 0.06, "튄 크기 " + p.jump);
    }

    @Test void 쉬다가_새로_시작한_것은_빈_것으로_치지_않는다() {
        SoundPace pace = new SoundPace();
        float[] in = new float[SoundPace.MAX * 2];
        int first = pace.take(in, PACKET, 0, false), again = pace.take(in, PACKET, 0, false);
        assertEquals(first, again);
        assertEquals(0, pace.dry());
        assertTrue(first > PACKET * 2, "무음을 앞세운다");
        pace.take(in, PACKET, 0, true);
        assertEquals(1, pace.dry());
        assertTrue(pace.take(in, PACKET, 0, false) > first, "비면 여유를 늘린다");
    }

    @Test void 가장_큰_묶음도_넘치지_않는다() {
        SoundPace pace = new SoundPace();
        float[] in = new float[SoundPace.MAX * 2];
        for (int i = 0; i < 10; i++) assertTrue(pace.take(in, SoundPace.MAX, 0, true) <= SoundPace.OUT);
    }
}
