package io.github.gjaku1031.pocketop.usage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 셸 고리의 출력 묶음 (#283): 폰에서 돌린 것과 같은 꼴 */
class ShellUsageTest {
    private static final int UID = 10051;

    private static void block(ShellUsage u, String up, String stat, long gpuNs, String ap, String skin) {
        u.line("@up " + up);
        u.line(stat);
        u.line("1 " + UID + " " + gpuNs + " 101862219689692");
        u.line("Current temperatures from HAL:");
        u.line("\tTemperature{mValue=" + ap + ", mType=0, mName=AP, mStatus=0}");
        u.line("\tTemperature{mValue=36.3, mType=2, mName=BAT, mStatus=0}");
        u.line("\tTemperature{mValue=" + skin + ", mType=3, mName=SKIN, mStatus=0}");
        assertTrue(u.line("@end"));
    }

    @Test
    void 두_묶음째부터_폰_CPU_와_Pocketop_GPU_를_센다() {
        ShellUsage u = new ShellUsage(UID);
        block(u, "1000.00", "cpu  100 0 100 800 0 0 0 0 0 0", 1_000_000_000L, "43.2", "38.6");
        assertTrue(Float.isNaN(u.phoneCpu), "앞 묶음이 없다");
        assertEquals(43.2f, u.apC, 0.001);
        assertEquals(38.6f, u.skinC, 0.001);
        // 2초 동안: 틱 1600 가운데 400 바쁨, GPU 0.5초
        block(u, "1002.00", "cpu  300 0 300 1800 200 0 0 0 0 0", 1_500_000_000L, "44.0", "38.7");
        assertEquals(25f, u.phoneCpu, 0.001);
        assertEquals(25f, u.pocketopGpu, 0.001);
        assertEquals(44f, u.apC, 0.001);
        assertEquals(2, u.blocks);
    }

    @Test
    void 다른_uid_의_GPU_줄과_모르는_줄은_무시하고_묶음_끝에만_알린다() {
        ShellUsage u = new ShellUsage(UID);
        assertFalse(u.line("1 10049 88836214632 25398220214111"));
        assertFalse(u.line("garbage"));
        assertFalse(u.line(null));
        assertTrue(u.line("@end"));
        assertTrue(Float.isNaN(u.pocketopGpu) && Float.isNaN(u.apC));
    }

    @Test
    void 다시_붙으면_앞_묶음과_견주지_않는다() {
        ShellUsage u = new ShellUsage(UID);
        block(u, "1000.00", "cpu  100 0 100 800 0 0 0 0 0 0", 1_000_000_000L, "43", "38");
        u.reset();
        block(u, "1002.00", "cpu  300 0 300 1400 200 0 0 0 0 0", 1_500_000_000L, "44", "38");
        assertTrue(Float.isNaN(u.phoneCpu));
    }

    @Test
    void 셸_고리는_uid_와_주기를_넣는다() {
        String s = ShellUsage.script(UID, 2);
        assertTrue(s.startsWith("u=10051; while :; do"));
        assertTrue(s.contains("sleep 2; done"));
        assertTrue(s.contains("dumpsys gpu --gpuwork") && s.contains("dumpsys thermalservice"));
    }
}
