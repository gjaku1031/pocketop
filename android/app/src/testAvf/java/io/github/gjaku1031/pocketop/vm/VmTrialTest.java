package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 시험용 고르기: 잘못 읽으면 켰다고 믿고 잰 값이 엉뚱한 것이 된다 */
class VmTrialTest {
    @Test void 고르지_않으면_아무것도_바꾸지_않는다() {
        for (String no : new String[] {null, "", "  "}) assertEquals(VmTrial.NONE, VmTrial.of(no));
    }

    @Test void 낱말을_섞어_고른다() {
        assertEquals(new VmTrial(VmTrial.Group.TOP, -10, true, List.of("relax_domain_level=0"), List.of()), VmTrial.of(" top, nice=-10,boost,param=relax_domain_level=0 "));
        assertEquals(new VmTrial(VmTrial.Group.BACK, 0, false, List.of(), List.of()), VmTrial.of("back"));
    }

    @Test void 모르는_낱말은_켠_것으로_치지_않고_남긴다() {
        assertEquals(new VmTrial(VmTrial.Group.ANY, 0, false, List.of(), List.of("nice=-21", "nice=5", "nice=x", "TOP", "param=")), VmTrial.of("nice=-21,nice=5,nice=x,TOP,param="));
    }

    @Test void cpu_의_묶음만_본다() {
        assertTrue(VmTrial.inTopApp(List.of("3:cpuset:/foreground", "2:cpu:/top-app", "0::/uid_10000/pid_1")));
        assertTrue(VmTrial.inTopApp(List.of("2:cpu,cpuacct:/top-app")));
        assertFalse(VmTrial.inTopApp(List.of("3:cpuset:/top-app", "2:cpu:/foreground")));
        assertFalse(VmTrial.inTopApp(List.of()));
    }

    static class With { boolean boostUclamp; }

    static class Without { }

    @Test void 부스트의_칸은_있는_자리에만_켜고_없으면_지나간다() throws Exception {
        With raw = new With(), cpus = new With();
        assertEquals("With", AvfHypervisor.boost(raw, cpus));
        assertTrue(raw.boostUclamp && !cpus.boostUclamp);
        assertEquals("With", AvfHypervisor.boost(new Without(), cpus));
        assertTrue(cpus.boostUclamp);
        assertNull(AvfHypervisor.boost(new Without(), new Without()));
    }
}
