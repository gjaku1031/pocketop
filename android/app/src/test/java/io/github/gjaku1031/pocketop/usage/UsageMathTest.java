package io.github.gjaku1031.pocketop.usage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 폰 사용량 패널(#283)이 읽는 글: 글은 S24U(안드로이드 17)에서 12-01 에 받은 것 */
class UsageMathTest {
    @Test
    void proc_stat_첫_줄은_쉼을_뺀_바쁜_틱과_모든_틱() {
        long[] t = UsageMath.cpuTicks("cpu  17134261 770691 21812512 253297008 273780 4962272 883999 9306 0 0");
        long total = 17134261L + 770691 + 21812512 + 253297008 + 273780 + 4962272 + 883999 + 9306;
        assertArrayEquals(new long[]{total - 253297008 - 273780, total}, t);
        assertNull(UsageMath.cpuTicks("cpu0 1 2 3 4"), "코어 줄이 아니라 전체 줄만");
        assertNull(UsageMath.cpuTicks(null));
    }

    @Test
    void 두_표본_사이의_사용률() {
        assertEquals(25f, UsageMath.busyPct(new long[]{100, 1000}, new long[]{150, 1200}), 0.001);
        assertTrue(Float.isNaN(UsageMath.busyPct(null, new long[]{1, 2})));
        assertTrue(Float.isNaN(UsageMath.busyPct(new long[]{1, 2}, new long[]{1, 2})), "시간이 안 갔다");
    }

    @Test
    void 프로세스_stat_은_이름의_공백_괄호를_건너_utime_stime() {
        String stat = "8110 (io.github.gjaku1031.pocketop) S 1001 1001 0 0 -1 4194624 337069 0 2 0 52345 12034 0 0 10 -10 120 0 2140 0 0";
        assertEquals(52345 + 12034, UsageMath.procTicks(stat));
        String odd = "77 (pocketop (x) y) R 1 1 0 0 -1 0 0 0 0 0 7 3 0 0 20 0 1 0 5 0 0";
        assertEquals(10, UsageMath.procTicks(odd), "이름 안의 ')' 는 마지막 것까지 이름이다");
        assertEquals(-1, UsageMath.procTicks("12 (x) S 1"));
        assertEquals(-1, UsageMath.procTicks(null));
    }

    @Test
    void 백분율_하나만_든_글을_읽는다() {
        assertEquals(5f, UsageMath.percent("5\n"));
        assertEquals(37f, UsageMath.percent(" 37 %"));
        assertTrue(Float.isNaN(UsageMath.percent("")) && Float.isNaN(UsageMath.percent(null)) && Float.isNaN(UsageMath.percent("-")));
    }

    @Test
    void meminfo_는_전체와_쓸_수_있는_양() {
        String m = "MemTotal:       11350572 kB\nMemFree:          358312 kB\nMemAvailable:    4120000 kB\nBuffers: 1 kB\n";
        assertArrayEquals(new long[]{11350572, 4120000}, UsageMath.memInfo(m));
        assertNull(UsageMath.memInfo("MemTotal: 1 kB\n"));
    }

    @Test
    void gpubusy_는_바쁜_시간_나누기_전체_꺼져_있으면_0() {
        assertEquals(25f, UsageMath.gpuBusyPct("  250000  1000000\n"), 0.001);
        assertEquals(0f, UsageMath.gpuBusyPct("      0       0\n"), 0.001, "GPU 가 꺼져 쉬면 0 0");
        assertTrue(Float.isNaN(UsageMath.gpuBusyPct("x")));
    }

    @Test
    void gpuwork_줄은_그_uid_것만_active_ns() {
        assertEquals(4294644086635L, UsageMath.gpuWorkActiveNs("1 10051 4294644086635 101862219689692", 10051));
        assertEquals(-1, UsageMath.gpuWorkActiveNs("1 10049 88836214632 25398220214111", 10051));
        assertEquals(-1, UsageMath.gpuWorkActiveNs("gpu_id uid total_active_duration_ns total_inactive_duration_ns", 10051));
    }

    @Test
    void thermalservice_의_HAL_온도_줄() {
        assertArrayEquals(new String[]{"AP", "43.2"}, UsageMath.halTemp("\tTemperature{mValue=43.2, mType=0, mName=AP, mStatus=0}"));
        assertArrayEquals(new String[]{"SKIN", "38.6"}, UsageMath.halTemp("Temperature{mValue=38.6, mType=3, mName=SKIN, mStatus=0}"));
        assertNull(UsageMath.halTemp("Current cooling devices from HAL:"));
    }

    @Test
    void 삼성_서미스터는_0_1도_단위() {
        assertEquals(43.3f, UsageMath.tenthsC("433\n"), 0.001);
        assertTrue(Float.isNaN(UsageMath.tenthsC(null)));
    }
}
