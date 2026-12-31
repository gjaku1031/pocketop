package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.List;

/** 칩의 한도와 창의 자리: 틀리면 폰이 멎거나 게스트가 뜨지 않는다 */
class VmSpecTest {
    private static VmSpec of(int memMb) { return new VmSpec(new File("k"), new File("i"), List.of(), memMb, 6, true); }

    @Test void 잰_칩만_2048_보다_많이_받는다() {
        assertEquals(5120, Chip.limitMb("s5e9955", "kvm.arm-protected"));
        assertEquals(5120, Chip.limitMb(" S5E9955 ", "KVM.arm-protected"));
        assertEquals(2048, Chip.limitMb("s5e9955", "halla"));
        assertEquals(2048, Chip.limitMb("s5e9955", ""));
        assertEquals(2048, Chip.limitMb("s5e9955", null));
        assertEquals(2048, Chip.limitMb("s5e9965", "kvm.arm-protected"));
        assertEquals(2048, Chip.limitMb("s5e8865", "halla"));
        assertEquals(2048, Chip.limitMb("SM8850", "gunyah"));
        assertEquals(2048, Chip.limitMb("Tensor G5", "kvm.arm-protected"));
        assertEquals(2048, Chip.limitMb(null, "kvm.arm-protected"));
        assertEquals(2048, Chip.limitMb("", null));
    }

    /** 앞의 값은 시제품으로 두 폰에서 켜 본 것이다 */
    @Test void 창은_램의_끝에_2MB_를_남기고_선다() {
        assertEquals("pocketop_window=0xdfe00000,0x20000000", of(2048).params().get(0));
        for (int mb = 1024; mb <= 5120; mb++) {
            VmSpec s = of(mb);
            long end = 0x8000_0000L + ((long) mb << 20);
            assertEquals(512L << 20, s.windowBytes());
            assertEquals(0, s.windowStart() % (2 << 20));
            assertTrue(s.windowStart() + s.windowBytes() <= end - (2 << 20), "" + mb);
        }
        assertEquals(256L << 20, of(512).windowBytes());
    }

    @Test void 안드로이드에_없는_것을_이름으로_말한다() {
        assertNull(AvfHypervisor.absent(new String[][] {{"java.util.ArrayList", "add", "size"}, {"java.util.Map$Entry", "getKey"}}));
        assertEquals("ArrayList.gone", AvfHypervisor.absent(new String[][] {{"java.util.ArrayList", "add", "gone"}}));
        assertEquals("Gone$Builder", AvfHypervisor.absent(new String[][] {{"java.util.Gone$Builder", "add"}}));
    }
}
