package io.github.gjaku1031.pocketop.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.PriorityQueue;
import java.util.Random;

/** 폰 미디어 음량과 데스크탑 음량을 하나로: 반올림, 메아리, 음소거, 맞춤 */
class VolumeSyncTest {
    private static final int PCT5 = VolumeSync.NORM / 20;   // KDE 소리 위젯의 한 걸음 (5%)

    @Test void 폰_단계와_데스크탑_값은_왕복해도_그대로다() {
        for (int max = 1; max <= 160; max++) {
            VolumeSync s = new VolumeSync(max);
            for (int i = 0; i <= max; i++) assertEquals(i, s.indexOf(s.rawOf(i)), "max " + max + " 단계 " + i);
            assertEquals(0, s.rawOf(0));
            assertEquals(VolumeSync.NORM, s.rawOf(max));
        }
    }

    @Test void 폰_소리_페이지와_KDE_가_같은_퍼센트를_보인다() {
        for (int max : new int[]{10, 15, 25, 30}) {
            VolumeSync s = new VolumeSync(max);
            for (int i = 0; i <= max; i++)
                assertEquals(Math.round(i * 100f / max), Math.round(s.rawOf(i) * 100f / VolumeSync.NORM), "max " + max + " 단계 " + i);
        }
    }

    @Test void 처음_붙으면_데스크탑이_폰_값을_비춘다() {
        VolumeSync s = new VolumeSync(15);
        assertTrue(s.phone(7, false, 0).none(), "데스크탑을 모르면 할 일이 없다");
        VolumeSync.Act a = s.guest(VolumeSync.NORM, false, true, 10);
        assertEquals(s.rawOf(7), a.guestRaw);
        assertNull(a.phoneIndex, "새로 뜬 pulseaudio 의 100% 를 폰에 옮기지 않는다");
        assertTrue(s.same());
    }

    @Test void 써_넣은_값이_되돌아와도_아무것도_하지_않는다() {
        VolumeSync s = synced(15, 7, 0);
        assertTrue(s.guest(s.rawOf(7), false, true, 100).none());
        // 써 넣는 중에 읽은 옛 값은 믿지 않는다 (GuestVolume 이 써 넣은 뒤 다시 읽는다)
        assertTrue(s.guest(VolumeSync.NORM, false, false, 200).none());
        assertTrue(s.same(), "믿지 않은 값은 적지도 않는다");
    }

    @Test void 위젯의_한_걸음이_폰을_한_단계_움직이고_조용해지면_맞춘다() {
        VolumeSync s = synced(15, 7, 0);
        long t = 5000;
        VolumeSync.Act a = s.guest(s.rawOf(7) + PCT5, false, true, t);
        assertEquals(Integer.valueOf(8), a.phoneIndex);
        assertNull(a.guestRaw, "끄는 동안에는 위젯을 건드리지 않는다");
        assertTrue(s.phone(8, false, t + 30).none(), "폰의 방송은 메아리다");
        assertTrue(s.settle(t + 100).none(), "아직 손길이 이어질 수 있다");
        a = s.settle(t + VolumeSync.SETTLE_MS);
        assertEquals(Integer.valueOf(s.rawOf(8)), a.guestRaw, "데스크탑을 폰 단계에 맞춘다");
        assertTrue(s.guest(s.rawOf(8), false, true, t + VolumeSync.SETTLE_MS + 300).none(), "맞춘 값의 메아리");
        assertTrue(s.same());
    }

    @Test void 같은_단계로_반올림되면_움직인_쪽으로_한_단계() {
        VolumeSync s = synced(4, 2, 0);   // 단계가 적은 폰: 5% 는 반 단계도 안 된다
        VolumeSync.Act a = s.guest(s.rawOf(2) - PCT5, false, true, 5000);
        assertEquals(Integer.valueOf(1), a.phoneIndex, "위젯이 제자리로 튕기지 않게");
        s = synced(4, 2, 0);
        assertEquals(Integer.valueOf(3), s.guest(s.rawOf(2) + PCT5, false, true, 5000).phoneIndex);
        s = synced(4, 4, 0);
        assertTrue(s.guest(s.rawOf(4) + PCT5, false, true, 5000).none(), "가장 큰 단계 위로는 없다 (맞춤이 100% 로 되돌린다)");
    }

    @Test void 폰을_꾹_누르는_동안_늦게_읽은_데스크탑_값이_폰을_되돌리지_않는다() {
        VolumeSync s = synced(15, 7, 0);
        long t = 5000;
        for (int i = 8; i <= 11; i++, t += 80) assertEquals(Integer.valueOf(s.rawOf(i)), s.phone(i, false, t).guestRaw);
        // 써 넣는 동안 읽은 값은 믿지 않는다: 차례로 (또는 건너뛰어) 되돌아와도 폰을 되돌리지 않는다
        for (int i = 8; i <= 10; i++, t += 50) assertTrue(s.guest(s.rawOf(i), false, false, t).none(), "단계 " + i);
        // 다 써 넣은 뒤 다시 읽은 값은 마지막 값이다
        assertTrue(s.guest(s.rawOf(11), false, true, t).none());
        assertTrue(s.same());
    }

    @Test void 데스크탑을_끌어올리는_동안_늦은_폰_방송이_위젯을_되돌리지_않는다() {
        VolumeSync s = synced(15, 3, 0);
        long t = 5000;
        int raw = s.rawOf(3);
        int[] sent = new int[6];
        for (int k = 0; k < 6; k++, t += 40) {
            raw += PCT5;
            VolumeSync.Act a = s.guest(raw, false, true, t);
            assertNull(a.guestRaw);
            sent[k] = a.phoneIndex;
        }
        for (int i : sent) assertTrue(s.phone(i, false, t += 20).none(), "단계 " + i);
        assertEquals(Integer.valueOf(s.rawOf(sent[5])), s.settle(t + VolumeSync.SETTLE_MS).guestRaw);
    }

    @Test void 데스크탑_음소거가_폰으로_가고_단계는_그대로다() {
        VolumeSync s = synced(15, 7, 0);
        VolumeSync.Act a = s.guest(s.rawOf(7), true, true, 5000);
        assertEquals(Boolean.TRUE, a.phoneMute);
        assertNull(a.phoneIndex);
        // 음소거된 폰은 단계를 0 으로 알린다: 데스크탑 막대를 0 으로 내리지 않는다
        assertTrue(s.phone(0, true, 5030).none());
        assertTrue(s.settle(5000 + VolumeSync.SETTLE_MS).none());
        assertTrue(s.same());
        a = s.guest(s.rawOf(7), false, true, 9000);
        assertEquals(Boolean.FALSE, a.phoneMute);
    }

    @Test void 폰_음소거가_데스크탑으로_간다() {
        VolumeSync s = synced(15, 7, 0);
        VolumeSync.Act a = s.phone(0, true, 5000);
        assertEquals(Boolean.TRUE, a.guestMute);
        assertNull(a.guestRaw, "음량은 그대로");
        assertTrue(s.guest(s.rawOf(7), true, true, 5300).none());
        a = s.phone(7, false, 9000);
        assertEquals(Boolean.FALSE, a.guestMute);
    }

    @Test void 데스크탑에서_음소거한_것은_우분투를_다시_켜도_음소거다() {
        VolumeSync s = synced(15, 7, 0);
        assertEquals(Boolean.TRUE, s.guest(s.rawOf(7), true, true, 5000).phoneMute);
        s.guestLost();
        VolumeSync.Act a = s.guest(VolumeSync.NORM, false, true, 60_000);
        assertEquals(Boolean.TRUE, a.guestMute, "새로 뜬 데스크탑이 소리를 켜 놓아도 폰의 음소거를 비춘다");
        assertNull(a.phoneMute, "폰의 음소거를 풀지 않는다");
        // 앱까지 새로 뜬 때: 음소거된 폰은 단계를 0 으로 알린다
        s = new VolumeSync(15);
        s.phone(0, true, 0);
        a = s.guest(s.rawOf(7), true, true, 10);
        assertNull(a.guestMute, "이미 음소거다");
        assertNull(a.phoneMute);
        assertNull(a.phoneIndex);
    }

    @Test void 백퍼센트_넘은_데스크탑은_폰_가장_큰_단계이고_맞추면_백퍼센트() {
        VolumeSync s = synced(15, 14, 0);
        assertEquals(Integer.valueOf(15), s.guest(VolumeSync.NORM * 3 / 2, false, true, 5000).phoneIndex);
        assertEquals(Integer.valueOf(VolumeSync.NORM), s.settle(5000 + VolumeSync.SETTLE_MS).guestRaw);
    }

    @Test void pulseaudio_가_다시_뜨면_폰_값을_다시_비추고_폰은_그대로() {
        VolumeSync s = synced(15, 5, 0);
        s.guestLost();
        VolumeSync.Act a = s.guest(VolumeSync.NORM, false, true, 6000);
        assertNull(a.phoneIndex, "100% 로 돌아간 것을 사람이 올린 것으로 보면 폰이 가장 크게 된다");
        assertEquals(Integer.valueOf(s.rawOf(5)), a.guestRaw);
    }

    /** 메아리가 끝없이 오가지 않고, 손길이 끝나면 두 쪽이 같아진다: 늦음을 섞어 여러 번 */
    @Test void 어떤_순서로_와도_흔들리지_않고_같아진다() {
        for (int seed = 0; seed < 2000; seed++) {
            Sim sim = new Sim(new Random(seed), new int[]{4, 15, 25, 150}[seed % 4]);
            sim.run();
            assertTrue(sim.s.same(), "seed " + seed + ": 맞춤이 끝나지 않음");
            // 음소거된 폰은 단계를 0 으로만 알려 그 아래 단계를 모른다 (풀면 알린다): 음소거 중에는 음소거만 견준다
            if (!sim.phoneMute) assertEquals(sim.s.rawOf(sim.phoneIdx), sim.guestRaw, "seed " + seed + ": 데스크탑이 폰과 다름");
            assertEquals(sim.phoneMute, sim.guestMute, "seed " + seed + ": 음소거가 다름");
            assertTrue(sim.phoneSets + sim.guestSets <= 3 * sim.touches + 4, "seed " + seed + ": 써 넣기가 너무 많다 (흔들림) " + sim.phoneSets + "+" + sim.guestSets + " / 손길 " + sim.touches);
        }
    }

    @Test void 사람의_손길이_없으면_아무것도_쓰지_않는다() {
        VolumeSync s = synced(15, 7, 0);
        for (long t = 3000; t < 20000; t += 500) {
            assertTrue(s.phone(7, false, t).none());
            assertTrue(s.guest(s.rawOf(7), false, true, t + 1).none());
            assertTrue(s.settle(t + 2).none());
        }
        assertFalse(s.settleDelay(30000) > 0);
    }

    /** 폰 단계 idx 로 맞춰진 상태 (모두 메아리 기간이 지난 뒤) */
    private static VolumeSync synced(int max, int idx, long t) {
        VolumeSync s = new VolumeSync(max);
        s.phone(idx, false, t);
        s.guest(VolumeSync.NORM, false, true, t);
        s.guest(s.rawOf(idx), false, true, t + 100);
        assertTrue(s.same());
        return s;
    }

    /**
     * 가짜 폰과 데스크탑. 폰 방송은 0~60ms, 게스트 pactl 쓰기는 50~600ms 뒤에 들어가고 그 일을 50~400ms 뒤에 읽는다.
     * 사람은 폰 단추·KDE 위젯·음소거를 섞어 몇 번 만진다.
     */
    private static final class Sim {
        final Random r;
        final VolumeSync s;
        final int max;
        long t;
        int phoneIdx, guestRaw = VolumeSync.NORM;
        boolean phoneMute, guestMute;
        int phoneSets, guestSets, touches;
        long settleToken;
        private long seq;
        private final PriorityQueue<long[]> q = new PriorityQueue<>((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
        private final java.util.Map<Long, Runnable> jobs = new java.util.HashMap<>();

        Sim(Random r, int max) {
            this.r = r;
            this.max = max;
            s = new VolumeSync(max);
            phoneIdx = r.nextInt(max + 1);
        }

        void at(long when, Runnable job) { long id = seq++; jobs.put(id, job); q.add(new long[]{when, id}); }

        void phoneEvent() { at(t + r.nextInt(60), () -> apply(s.phone(phoneMute ? 0 : phoneIdx, phoneMute, t))); }

        /** 써 넣는 중인 게스트 쓰기 수: 읽는 때에 0 이어야 믿는다 (GuestVolume 의 queued·written) */
        int writing;

        void guestEvent() { at(t + 50 + r.nextInt(350), () -> apply(s.guest(guestRaw, guestMute, writing == 0, t))); }

        void apply(VolumeSync.Act a) {
            if (a.phoneIndex != null) { phoneIdx = a.phoneIndex; phoneMute = false; phoneSets++; phoneEvent(); }
            if (a.phoneMute != null) { phoneMute = a.phoneMute; phoneSets++; phoneEvent(); }
            if (a.guestRaw != null || a.guestMute != null) {
                guestSets++;
                writing++;
                Integer raw = a.guestRaw;
                Boolean mute = a.guestMute;
                at(t + 50 + r.nextInt(550), () -> {
                    if (raw != null) guestRaw = raw;
                    if (mute != null) guestMute = mute;
                    guestEvent();   // pulse 의 change 일
                    writing--;
                    guestEvent();   // 써 넣은 뒤 다시 읽기
                });
            }
            // GuestVolume 처럼: 앞의 맞춤을 거두고, 남은 때가 있을 때만 다시 건다
            long wait = s.settleDelay(t);
            if (wait > 0) {
                long token = ++settleToken;
                at(t + wait, () -> { if (token == settleToken) apply(s.settle(t)); });
            }
        }

        void run() {
            phoneEvent();
            guestEvent();
            long when = 1000;
            int n = 2 + r.nextInt(8);
            for (int k = 0; k < n; k++) {
                when += r.nextInt(900);
                touches++;
                int kind = r.nextInt(5);
                at(when, () -> {
                    switch (kind) {
                        case 0: phoneIdx = Math.min(max, phoneIdx + 1); phoneMute = false; phoneEvent(); break;
                        case 1: phoneIdx = Math.max(0, phoneIdx - 1); phoneMute = false; phoneEvent(); break;
                        case 2: guestRaw = Math.min(VolumeSync.NORM * 3 / 2, guestRaw + PCT5); guestEvent(); break;
                        case 3: guestRaw = Math.max(0, guestRaw - PCT5); guestEvent(); break;
                        default:
                            if (r.nextBoolean()) { phoneMute = !phoneMute; phoneEvent(); } else { guestMute = !guestMute; guestEvent(); }
                    }
                });
            }
            int steps = 0;
            while (!q.isEmpty()) {
                long[] e = q.poll();
                t = Math.max(t, e[0]);
                jobs.remove(e[1]).run();
                assertTrue(++steps < 10_000, "끝나지 않음");
            }
        }
    }
}
