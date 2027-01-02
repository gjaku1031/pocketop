package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

class GpuRoomTest {
    private static final long MB = 1 << 20;

    @Test void 남은_메모리가_선에_닿으면_더_쓰지_않는다() {
        assertEquals(0, GpuRoom.spareBytes(GpuRoom.STOP_MB * MB));
        assertEquals(0, GpuRoom.spareBytes(0));
        assertEquals(150 * MB, GpuRoom.spareBytes((GpuRoom.STOP_MB + 300) * MB), "스왑과 프로그램들이 나머지를 쓴다");
    }

    @Test void 그림이_다_써도_가상_머신을_끄는_선은_남는다() {
        long available = 5000 * MB;
        assertTrue(available - GpuRoom.spareBytes(available) > VmEngine.LOW_MB * MB);
    }

    /**
     * 그림이 많은 쪽 하나로 5초에 2~3GB 가 줄어 꺼진 일의 셈이다. GPU 메모리 2500MB, 가상 머신이 아직 만지지 않은 531MB(2048 − 그때의 1517), 스왑 1000MB 를 한꺼번에 바라고,
     * 폰은 아무 앱도 정리하지 못한다. 주는 규칙은 host.c 의 own_fits 를 옮긴 것이고,
     * 렌더러와 같은 사례를 풀어 맞는지 본다 ({@link #렌더러와_같은_사례를_같게_푼다}).
     */
    private static final class Phone {
        /** 폰에 남은 것, 드라이버가 쥔 것, 프로그램들이 쓰는 것 (MB) */
        double left, pool, own = 1000;
        /** 가상 머신과 스왑이 쓰는 것 가운데 커널이 드라이버가 쥔 것에서 돌려받아 대는 몫. 폰에서 0.54 와 0.83 을 봤다 */
        double share;
        double mark = Double.MAX_VALUE, keep = GpuRoom.OWN_KEEP_MB;

        Phone(double left, double pool, double share) {
            this.left = left;
            this.pool = pool;
            this.share = share;
        }

        boolean fits(double mb) {
            double fresh = Math.max(0, mb - pool), then = Math.max(0, pool - mb);
            if (left >= GpuRoom.OWN_STOP_MB + fresh) {
                keep = Math.min(GpuRoom.OWN_KEEP_MB, then);
                mark = own + mb + then - keep;
            } else {
                keep = Math.min(keep, pool);
                double before = own + pool - keep, after = own + mb + Math.max(0, then - keep);
                mark = Math.min(mark, before);
                if (fresh > 0 && left < GpuRoom.OWN_LEAST_MB + fresh || after > before + 1e-6 && after > mark + GpuRoom.OWN_EXTRA_MB) return false;
            }
            return true;
        }

        boolean take(double mb) {
            boolean fits = fits(mb);
            if (fits) give(mb);
            return fits;
        }

        void give(double mb) {
            left -= Math.max(0, mb - pool);
            pool = Math.max(0, pool - mb);
            own += mb;
        }

        void other(double mb) {
            double back = Math.min(pool, mb * share);
            pool -= back;
            left -= mb - back;
        }

        /**
         * @param limited  규칙대로 준다. 아니면 바라는 대로
         * @param gpu      GPU 메모리를 잡는 빠르기 (초마다 MB)
         * @param swapRate 스왑에 맡기는 빠르기
         * @param touch    가상 머신이 메모리를 새로 만지는 빠르기
         * @return 20초 동안 가장 적을 때 남은 메모리 (MB)
         */
        double least(boolean limited, double gpu, double swapRate, double touch) {
            final double step = 0.01;
            double least = left, got = 0, touched = 0, held = 0;
            double[] raw = new double[2000];
            int allow = 0;
            for (int i = 0; i < raw.length; i++) {
                if (i % 25 == 0) allow = SwapPlan.allowMb(6784, (int) held, 0, (long) left, 2048, Integer.MAX_VALUE);   // 모자랄 때는 0.25초마다
                double o = Math.min(gpu * step, 2500 - got);
                if (o > 0 && !limited) give(o);
                if (o > 0 && (!limited || take(o))) got += o;
                double w = Math.min(touch * step, 531 - touched);
                raw[i] = Math.max(0, Math.min(swapRate * step, Math.min(1000, allow) - held));
                touched += w;
                held += raw[i];
                other(w + raw[i]);
                if (i >= 10) left += raw[i - 10] * (1 - 1 / 2.9);   // 0.1초 지난 것은 폰이 압축한다
                least = Math.min(least, left);
            }
            return least;
        }
    }

    @Test void 그림이_많은_쪽이_초마다_수백_MB_를_바라도_끄는_선에_닿지_않는다() {
        assertTrue(new Phone(3446, 0, 0).least(false, 600, 400, 265) < VmEngine.LOW_MB, "막지 않으면 꺼진다");
        for (double touch : new double[] {60, 265, 1000})   // 천천히 만지면 다른 것이 다 내려간 뒤까지 이어진다
            for (double gpu : new double[] {600, 1100, 1500})   // 1100 은 폰에서 1초마다 적은 빠르기 (GpuTotal 이 3초에 3.3GB)
                assertTrue(new Phone(3446, 0, 0).least(true, gpu, 1000, touch) > VmEngine.LOW_MB + 128);
    }

    /** 쥐고 있던 것에서 내주는 것이 나중에 가상 머신과 스왑의 몫을 빼앗지 않는지. 3072·2048 은 켜 주는 가장 적은 값, 2014·945 는 거기서 켠 뒤의 값이다 */
    @Test void 드라이버가_쥔_것에서_내줘도_끄는_선에_닿게_하지_않는다() {
        for (double[] at : new double[][] {{3072, 2048}, {2014, 945}, {2400, 2500}, {2100, 2500}, {2600, 1000}})
            for (double share : new double[] {0, 0.5, 0.83})
                for (double touch : new double[] {60, 1000})
                    for (double gpu : new double[] {600, 1500}) {
                        double alone = new Phone(at[0], at[1], share).least(true, 0, 1000, touch), with = new Phone(at[0], at[1], share).least(true, gpu, 1000, touch);
                        assertTrue(with >= Math.min(alone, VmEngine.LOW_MB + 64) - 1, at[0] + " " + at[1] + " " + share + ": " + with + ", GPU 가 없으면 " + alone);
                    }
    }

    @Test void 놓은_만큼은_얼마든지_다시_잡는다() {
        for (double pool : new double[] {0, 100, 900}) {
            Phone phone = new Phone(4000, pool, 0);
            phone.take(1);
            phone.left = 2200;
            for (int i = 0; i < 10; i++) {
                phone.own -= 400;
                phone.pool += 400;
                assertTrue(phone.take(400), pool + ": " + i);
            }
        }
    }

    /** 켜는 선을 낮춘 만큼 켠 뒤에 쓸 것도 있어야 한다: 패널과 브라우저가 128MB 를 나눠 쓰지 않는다 */
    @Test void 켜_주는_가장_적은_값에서도_프로그램들이_뜬다() {
        Phone phone = new Phone(2014, 945, 0.5);
        for (int i = 0; i < 500; i++) assertTrue(phone.take(1));
    }

    /** 꼴은 그 파일의 머리에 있다. 렌더러는 {@code vm/venus/test/bad-guest.c} 의 short-total 에서 푼다 */
    @Test void 렌더러와_같은_사례를_같게_푼다() throws IOException {
        Phone phone = new Phone(0, 0, 0);
        Map<Integer, Integer> held = new HashMap<>();
        int answers = 0;
        for (String line : Files.readAllLines(Path.of("../../vm/venus/testdata/own-room.txt"))) {
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] w = line.split(" ");
            if (w[0].equals("limits")) {
                assertArrayEquals(GpuRoom.limits(), Arrays.stream(w).skip(1).mapToLong(mb -> Long.parseLong(mb) << 20).toArray());
                continue;
            }
            if (w[0].equals("phone")) {
                phone.left = Integer.parseInt(w[1]);
                phone.pool = Integer.parseInt(w[2]);
                continue;
            }
            String[] range = w[1].split("-");
            for (int i = Integer.parseInt(range[0]); i <= Integer.parseInt(range[range.length - 1]); i++)
                for (int n = w[0].equals("again") ? Integer.parseInt(w[3]) : 1; n > 0; n--) {
                    if (!w[0].equals("take")) phone.own -= held.remove(i);
                    if (w[0].equals("free")) continue;
                    int mb = Integer.parseInt(w[2]);
                    boolean fits = phone.fits(mb);
                    assertEquals(!w[3].equals("no"), fits, line + ": " + i);
                    answers++;
                    if (!fits) continue;
                    phone.own += mb;
                    held.put(i, mb);
                }
        }
        assertTrue(answers > 100);
    }
}
