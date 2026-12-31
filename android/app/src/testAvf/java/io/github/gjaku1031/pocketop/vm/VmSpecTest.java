package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.List;

/** 칩의 한도와 창의 자리: 틀리면 폰이 멎거나 게스트가 뜨지 않는다 */
class VmSpecTest {
    private static VmSpec of(int memMb) { return new VmSpec(new File("k"), new File("i"), List.of(), memMb, 6, true, "ko_KR.UTF-8", "Asia/Seoul"); }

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

    @Test void 한도의_까닭을_칩과_하이퍼바이저로_가른다() {
        assertEquals(io.github.gjaku1031.pocketop.R.string.vm_limit_tested, Chip.why("s5e9955", "kvm.arm-protected"));
        assertEquals(io.github.gjaku1031.pocketop.R.string.vm_limit_freezes, Chip.why("s5e8865", "halla"));
        assertEquals(io.github.gjaku1031.pocketop.R.string.vm_limit_freezes, Chip.why("s5e9965", null));
        assertEquals(io.github.gjaku1031.pocketop.R.string.vm_limit_untested, Chip.why("Tensor G5", "kvm.arm-protected"));
        assertEquals(io.github.gjaku1031.pocketop.R.string.vm_limit_untested, Chip.why(null, null));
    }

    @Test void 보호되지_않는_가상_머신을_켤_수_있다고_적힌_폰에서만_된다() {
        assertEquals(true, VmFacts.able(true, "1"));
        assertEquals(true, VmFacts.able(true, "true"));
        for (String no : new String[] {"0", "false", "", null}) assertEquals(false, VmFacts.able(true, no));
        assertEquals(false, VmFacts.able(false, "1"));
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
        assertEquals(List.of(), AvfHypervisor.absent(new String[][] {{"java.util.ArrayList", "add", "size"}, {"java.util.Map$Entry", "getKey"}}));
        assertEquals(List.of("ArrayList.gone", "Gone$Builder", "ArrayList.lost"), AvfHypervisor.absent(
                new String[][] {{"java.util.ArrayList", "add", "gone"}, {"java.util.Gone$Builder", "add"}, {"java.util.ArrayList", "lost"}}));
    }

    private static List<String> guest(String lang, String zone) {
        return new VmSpec(new File("k"), new File("i"), List.of(), 2048, 6, true, lang, zone).offline().params().stream().filter(p -> p.startsWith("pocketop.")).toList();
    }

    @Test void 네트워크를_단_우분투는_앱이_길을_정해_줄_때까지_나가지_않는다() {
        VmSpec s = new VmSpec(new File("k"), new File("i"), List.of(), 2048, 6, true, "", "");
        assertEquals(1, s.params().stream().filter("pocketop.net=held"::equals).count());
        assertEquals(0, s.offline().params().stream().filter(p -> p.startsWith("pocketop.net")).count());
    }

    @Test void 언어와_시간대를_커널_인자로_넘기고_끼어들_수_있는_값은_버린다() {
        assertEquals(List.of("pocketop.lang=ko_KR.UTF-8", "pocketop.tz=Asia/Seoul"), guest("ko_KR.UTF-8", "Asia/Seoul"));
        assertEquals(List.of("pocketop.lang=en_US.UTF-8", "pocketop.tz=Etc/GMT+9"), guest("en_US.UTF-8", "Etc/GMT+9"));
        for (String bad : new String[] {"", "a b", "a init=/bin/sh", "a\nb", "\"a", "GMT+09:00", "한국", "a=b"}) assertEquals(List.of(), guest(bad, bad), bad);
        for (String path : new String[] {"/etc/passwd", "../../etc/passwd", "Asia/../../x"}) assertEquals(List.of("pocketop.lang=x"), guest("x", path), path);
    }
}
