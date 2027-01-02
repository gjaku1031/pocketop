package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.List;

/** 칩의 한도와 창의 자리: 틀리면 폰이 멎거나 게스트가 뜨지 않는다 */
class VmSpecTest {
    private static VmSpec of(int memMb) { return of(memMb, 0); }

    private static VmSpec of(int memMb, int swapMb) { return new VmSpec(new File("k"), new File("i"), List.of(), memMb, swapMb, 6, true, "ko_KR.UTF-8", "Asia/Seoul"); }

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
        assertTrue(Chip.halla("s5e8865", "halla") && Chip.halla("s5e9965", null));
        assertEquals(false, Chip.halla("s5e9955", "kvm.arm-protected") || Chip.halla(null, null));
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

    /** 콘솔이 둘이거나 부팅 콘솔이 남으면 커널의 글이 줄마다 되풀이된다 */
    @Test void 커널의_글은_한_곳에만_찍힌다() {
        List<String> params = of(2048).params();
        assertEquals(List.of("console=ttyS0"), params.stream().filter(p -> p.startsWith("console=")).toList());
        assertTrue(params.contains("earlycon"), "드라이버가 오르기 전에 멎은 부팅도 글을 남겨야 한다");
        assertTrue(!params.contains("keep_bootcon"));
    }

    @Test void 스왑의_자리는_창의_끝에서_떼고_커널에_따로_알린다() {
        VmSpec s = of(2048, 4096);
        assertEquals("pocketop_window=0xd7e00000,0x28000000,0x200000", s.params().get(0));
        assertTrue(s.params().contains("pocketop.swap"));
        assertEquals(640L << 20, s.sharedBytes());
        assertEquals(638L << 20, s.windowBytes(), "그래픽이 스왑의 자리를 쓰면 안 된다");
        assertEquals(4096, s.offline().swapMb());
        assertTrue(of(2048).params().stream().noneMatch(p -> p.equals("pocketop.swap")));
    }

    @Test void 메모리를_더_줄_수_있는_폰에서는_고르지_않으면_스왑을_쓰지_않는다() {
        assertEquals(SwapPlan.SWAP_MB, SwapPlan.swapMb(2048, SwapPlan.Choice.AUTO, 4096));
        assertEquals(0, SwapPlan.swapMb(5120, SwapPlan.Choice.AUTO, 4096));
        assertEquals(SwapPlan.SWAP_MB, SwapPlan.swapMb(5120, SwapPlan.Choice.ON, 4096));
        assertEquals(0, SwapPlan.swapMb(2048, SwapPlan.Choice.OFF, 4096));
        for (SwapPlan.Choice c : SwapPlan.Choice.values()) assertEquals(0, SwapPlan.swapMb(2048, c, 16384), "쪽이 16KB 면 옆의 것까지 지워진다");
    }

    @Test void 담는_한도는_폰에_남길_메모리와_앱의_한도를_넘지_않는다() {
        int none = Integer.MAX_VALUE;
        assertEquals(3000, SwapPlan.allowMb(4096, 0, 0, 5048, 2048, none));
        assertEquals(1500, SwapPlan.allowMb(4096, 1000, 0, 2548, 2048, none), "이미 담은 것에 남은 것만큼 더");
        assertEquals(1000, SwapPlan.allowMb(4096, 1000, 0, 1700, 2048, none), "모자라면 지금에서 멈춘다");
        assertEquals(4096, SwapPlan.allowMb(4096, 0, 0, 20_000, 2048, none));
        assertEquals(102, SwapPlan.allowMb(4096, 0, 0, 20_000, 2048, SwapPlan.APP_MB));
        assertEquals(102, SwapPlan.allowMb(4096, 3000, 0, 20_000, 2048, SwapPlan.APP_MB));
        assertEquals(102 + 1000, SwapPlan.allowMb(4096, 1500, 1000, 20_000, 2048, SwapPlan.APP_MB), "zram 에 나간 것은 그 한도에 들지 않는다");
        assertEquals(102 + 3686, SwapPlan.allowMb(6784, 6000, 6000, 20_000, 2048, SwapPlan.APP_MB), "zram 의 몫에도 한도가 있다");
        assertTrue(2048 + 512 + GpuRoom.MOST_MB + 102 <= SwapPlan.APP_MB * 90 / 100, "그림을 가득 써도 앱의 한도 안이다");
        assertTrue(SwapPlan.STOP_MB > VmEngine.LOW_MB);
    }

    @Test void 앱의_메모리_한도가_없다고_분명히_말할_때만_없는_것이다() {
        assertTrue(VmHints.none("Memory limiter\n  disabled\n"));
        assertTrue(VmHints.none("Unknown command: memory-limiter"));
        for (String on : new String[] {null, "", "Memory limiter\n  enabled", "Error"}) assertEquals(false, VmHints.none(on));
    }

    @Test void 안드로이드에_없는_것을_이름으로_말한다() {
        assertEquals(List.of(), AvfHypervisor.absent(new String[][] {{"java.util.ArrayList", "add", "size"}, {"java.util.Map$Entry", "getKey"}}));
        assertEquals(List.of("ArrayList.gone", "Gone$Builder", "ArrayList.lost"), AvfHypervisor.absent(
                new String[][] {{"java.util.ArrayList", "add", "gone"}, {"java.util.Gone$Builder", "add"}, {"java.util.ArrayList", "lost"}}));
    }

    private static List<String> guest(String lang, String zone) {
        return new VmSpec(new File("k"), new File("i"), List.of(), 2048, 0, 6, true, lang, zone).offline().params().stream().filter(p -> p.startsWith("pocketop.")).toList();
    }

    @Test void 네트워크를_단_우분투는_앱이_길을_정해_줄_때까지_나가지_않는다() {
        VmSpec s = new VmSpec(new File("k"), new File("i"), List.of(), 2048, 0, 6, true, "", "");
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
