package io.github.gjaku1031.pocketop.vm;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 켤 가상 머신 하나의 모양.
 *
 * @param kernel  커널 (ARM64 Image)
 * @param initrd  첫 파일 시스템
 * @param disks   디스크 이미지. 차례대로 {@code /dev/vda}, {@code /dev/vdb}. 모두 읽고 쓴다
 * @param memMb   메모리 (MB). 공유 창이 이 안에 든다
 * @param swapMb  폰의 램을 이만큼 스왑으로 준다 (MB, {@link SwapPlan}). 0 이면 주지 않는다
 * @param cpus    코어 수
 * @param network 네트워크를 달지
 * @param lang    우분투를 깔 때 정할 언어 ({@code ko_KR.UTF-8})
 * @param zone    우분투를 깔 때 정할 시간대 ({@code Asia/Seoul})
 */
record VmSpec(File kernel, File initrd, List<File> disks, int memMb, int swapMb, int cpus, boolean network, String lang, String zone) {
    /** 커널 인자의 값으로 넣어도 되는 글. 빈칸이나 따옴표가 있으면 다른 인자가 끼어들 수 있다 */
    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9_./+-]+");
    /** 게스트의 RAM 이 시작하는 자리. crosvm 의 aarch64 배치에서 고정이다 */
    private static final long RAM_START = 0x8000_0000L;
    private static final long MB = 1 << 20;
    /** 창의 자리와 크기를 맞추는 단위 (MB): 게스트의 큰 페이지 */
    private static final int ALIGN_MB = 2;
    private static final int WINDOW_MB = 512;

    /** @return 게스트와 나눠 쓰는 메모리 (바이트): 그래픽의 창과 그 뒤에 붙는 스왑의 자리. 램의 반을 넘지 않는다 */
    long sharedBytes() { return Math.min(swapMb == 0 ? WINDOW_MB : SwapPlan.WINDOW_MB, memMb / 2 / ALIGN_MB * ALIGN_MB) * MB; }

    /** @return 게스트의 그래픽 메모리를 우리와 나눠 쓰는 창의 크기 (바이트). 스왑의 자리는 여기서 시작한다 */
    long windowBytes() { return sharedBytes() - swapAreaBytes(); }

    private long swapAreaBytes() { return swapMb == 0 ? 0 : SwapPlan.AREA_MB * MB; }

    /** @return 창이 시작하는 게스트의 물리 주소. 램의 끝 2MB 는 crosvm 이 제 자료를 두므로 비켜 둔다 */
    long windowStart() { return RAM_START + (memMb / ALIGN_MB * ALIGN_MB - ALIGN_MB) * MB - sharedBytes(); }

    /**
     * 커널 인자. {@code arm64.nompam} 은 삼성 칩에서 부팅을 멈추는 MPAM 레지스터를 건드리지 않게 한다. 커널의 글은 드라이버가 오르기 전에는
     * {@code earlycon} 이, 오른 뒤에는 {@code ttyS0} 이 이어받아 한 번씩 찍는다. {@code hvc0} 은 쓰지 않는다: 글마다 메모리를 얻어야 해서,
     * 메모리가 모자라 죽는 때의 글을 잃는다. {@code panic=0} 이라 커널이 죽으면 그 자리에 서 있고, 앱이 콘솔의 글을 보고 끈다.
     * 언어와 시간대는 우분투를 까는 쪽이 읽는다. 쓸 수 없는 값이면 넣지 않는다: 고쳐 넣으면 다른 이름이 된다.
     *
     * @return 빈칸으로 나눈 인자들
     */
    List<String> params() {
        List<String> all = new ArrayList<>(List.of(String.format(Locale.ROOT, "pocketop_window=0x%x,0x%x", windowStart(), sharedBytes()) + (swapMb == 0 ? "" : String.format(Locale.ROOT, ",0x%x", swapAreaBytes())),
                "arm64.nompam", "earlycon", "console=ttyS0", "panic=0"));
        // 앱이 폰의 VPN 을 보고 길을 정해 줄 때까지 밖으로 나가지 않는다 (vm/session/net, net/Way)
        if (network) all.add("pocketop.net=held");
        if (swapMb != 0) all.add("pocketop.swap");
        if (SAFE.matcher(lang).matches()) all.add("pocketop.lang=" + lang);
        // 게스트는 /usr/share/zoneinfo 아래의 파일로 찾는다
        if (SAFE.matcher(zone).matches() && !zone.startsWith("/") && !zone.contains("..")) all.add("pocketop.tz=" + zone);
        return all;
    }

    /** @return 네트워크만 뺀 같은 것 */
    VmSpec offline() { return new VmSpec(kernel, initrd, disks, memMb, swapMb, cpus, false, lang, zone); }
}
