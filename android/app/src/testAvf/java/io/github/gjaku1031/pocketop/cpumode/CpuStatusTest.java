package io.github.gjaku1031.pocketop.cpumode;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.cpulimit.CpuChoice.Look;
import io.github.gjaku1031.pocketop.text.TestTexts;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** {@code cpu status} 의 글 */
class CpuStatusTest {
    @BeforeEach void english() { TestTexts.use("en"); }

    @Test void 낮추고_있으면_앞의_한도도_말한다() {
        assertEquals("CPU performance: Reduce heat\nLowered with power saving mode\nPower saving mode: on\n"
                        + "CPU clock limits in MHz, which the phone also lowers when hot: cpu0 2764, cpu9 2688\nBefore lowering: cpu0 2764, cpu9 3801",
                CpuStatus.text(new Look(true, "Lowered with power saving mode"), "held\nsaver 1\nclock 0 2764800 2764800\nclock 9 3801600 2688000"));
    }

    @Test void 낮추지_않으면_지금_한도만() {
        assertEquals("CPU performance: Normal\nPower saving mode: off\nCPU clock limits in MHz, which the phone also lowers when hot: cpu0 2764", CpuStatus.text(new Look(false, null), "none\nsaver 0\nclock 0 0 2764800"));
    }

    @Test void 앞의_한도를_모르면_말하지_않는다() {
        assertEquals("CPU performance: Reduce heat\nPower saving mode: on\nCPU clock limits in MHz, which the phone also lowers when hot: cpu0 2764", CpuStatus.text(new Look(true, null), "held\nsaver 1\nclock 0 0 2764800"));
    }

    @Test void 상주가_답하지_않으면_모른다고_한다() { assertEquals("CPU performance: Normal\nCPU clock limits: unknown", CpuStatus.text(new Look(false, null), "")); }
}
