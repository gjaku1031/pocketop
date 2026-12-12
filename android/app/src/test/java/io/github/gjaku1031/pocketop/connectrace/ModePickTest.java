package io.github.gjaku1031.pocketop.connectrace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 목표 모드 고르기 (#271). 표는 12-05 이 폰 + DELL S2725DC 의 HWC 모드 앞쪽 (번호 = hwcId) */
class ModePickTest {
    static final HalMode QHD60 = new HalMode(2560, 1440, 16666666, false), QHD144 = new HalMode(2560, 1440, 6944444, false),
            QHD120 = new HalMode(2560, 1440, 8333333, false), FHD120 = new HalMode(1920, 1080, 8333333, false);
    static final List<HalMode> DELL = List.of(QHD60, QHD144, QHD120, FHD120);

    /** 표를 차례로 넣는다 (지금 모드는 건너뜀). 멈춘 번호를 stoppedAt 에 */
    static ModePick pick(List<HalMode> table, int active, int hz, int[] stoppedAt) {
        ModePick p = new ModePick(table.get(active), hz);
        if (stoppedAt != null) stoppedAt[0] = -1;
        for (int i = 0; i < table.size(); i++) {
            if (i == active) continue;
            if (p.offer(i, table.get(i))) {
                if (stoppedAt != null) stoppedAt[0] = i;
                break;
            }
        }
        return p;
    }

    @Test void 같은_해상도의_120Hz_를_고르고_딱_맞으면_더_읽지_않는다() {
        int[] stop = new int[1];
        ModePick p = pick(DELL, 0, 120, stop);
        assertEquals(2, p.index());
        assertEquals(QHD120, p.mode());
        assertEquals(2, stop[0], "1080p120(3번)은 읽지 않는다");
        assertFalse(p.already());
    }

    @Test void 번호가_아니라_값으로_고른다() {
        // 같은 모니터가 다른 순서로 붙어도 (조사 4.2: 연결마다 번호가 달랐다)
        ModePick p = pick(List.of(FHD120, QHD120, QHD144, QHD60), 3, 120, null);
        assertEquals(1, p.index());
    }

    @Test void 다른_해상도의_120Hz_는_고르지_않는다() {
        assertEquals(-1, pick(List.of(QHD60, QHD144, FHD120), 0, 120, null).index());
    }

    @Test void 목표에서_1Hz_넘게_벗어나면_고르지_않는다() {
        // 120 이 없는 모니터에서 144·100 을 걸지 않는다 (졌을 때 60Hz 의 SF 와 배수가 안 맞는다)
        HalMode qhd100 = new HalMode(2560, 1440, 10000000, false);
        assertEquals(-1, pick(List.of(QHD60, QHD144, qhd100), 0, 120, null).index());
        // 목표를 144 로 주면 144 를 고른다 (R9)
        assertEquals(1, pick(DELL, 0, 144, null).index());
    }

    @Test void 가까운_것이_여럿이면_더_가까운_쪽_같으면_작은_번호() {
        HalMode ntsc = new HalMode(2560, 1440, 8341675, false);   // 119.88
        int[] stop = new int[1];
        assertEquals(2, pick(List.of(QHD60, ntsc, QHD120), 0, 120, stop).index());
        // 119.88 뿐이면 그것 (끝까지 읽는다)
        assertEquals(1, pick(List.of(QHD60, ntsc, QHD144), 0, 120, stop).index());
        assertEquals(-1, stop[0]);
        assertEquals(1, pick(List.of(QHD60, QHD120, QHD120), 0, 120, null).index());
    }

    @Test void 색_형식이_지금과_같은_쪽이_먼저() {
        HalMode yuv120 = new HalMode(2560, 1440, 8333333, true), ntsc = new HalMode(2560, 1440, 8341675, false);
        int[] stop = new int[1];
        // 딱 맞는 YUV 를 먼저 만나도 멈추지 않고, RGB 119.88 을 고른다
        ModePick p = pick(List.of(QHD60, yuv120, ntsc), 0, 120, stop);
        assertEquals(2, p.index());
        assertEquals(-1, stop[0]);
        // YUV 뿐이면 YUV 라도
        assertEquals(1, pick(List.of(QHD60, yuv120), 0, 120, null).index());
    }

    @Test void 이미_목표면_걸_것이_없다() {
        assertTrue(new ModePick(QHD120, 120).already());
        assertTrue(new ModePick(new HalMode(2560, 1440, 8341675, false), 120).already());
        assertFalse(new ModePick(QHD144, 120).already());
    }

    @Test void HAL_이_모른다는_번호는_건너뛴다() {
        ModePick p = new ModePick(QHD60, 120);
        assertFalse(p.offer(1, null));
        assertEquals(-1, p.index());
    }

    @Test void 모드_글() {
        assertEquals("2560x1440 120.00Hz", QHD120.describe());
        assertEquals("2560x1440 60.00Hz", QHD60.describe());
        assertEquals("1920x1080 120.00Hz YUV", new HalMode(1920, 1080, 8333333, true).describe());
    }
}
