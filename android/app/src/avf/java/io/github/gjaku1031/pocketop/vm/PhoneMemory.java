package io.github.gjaku1031.pocketop.vm;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 폰의 메모리의 몫들 ({@code /proc/meminfo}). 모르는 것은 -1.
 *
 * @param availableMb 앱들이 더 쓸 수 있는 것
 * @param swapFreeMb  zram 에 남은 자리
 * @param gpuMb       GPU 드라이버가 지금 쓰는 것 (삼성 Xclipse 만 적는다)
 * @param gpuPoolMb   GPU 가 쓰고 놓은 것을 드라이버가 다시 쓰려고 쥔 것. {@code availableMb} 에 들지 않는다. 위 한도가 없고, 폰의 커널이 모자랄 때 조금씩 돌려받는다 (UPSTREAM.md U-60)
 */
record PhoneMemory(long availableMb, long swapFreeMb, long gpuMb, long gpuPoolMb) {
    /** 아무것도 모른다 */
    static final PhoneMemory NONE = new PhoneMemory(-1, -1, -1, -1);
    /** 켤 때 쥔 것 가운데 이만큼까지만 남은 메모리로 친다 (MB) */
    static final int COUNT_MB = 1024;

    /** @return 지금. 읽지 못하면 {@link #NONE} */
    static PhoneMemory read() {
        try {
            return parse(new String(Files.readAllBytes(new File("/proc/meminfo").toPath()), StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            return NONE;
        }
    }

    static PhoneMemory parse(String meminfo) {
        return new PhoneMemory(mb(meminfo, "MemAvailable:"), mb(meminfo, "SwapFree:"), mb(meminfo, "GpuTotal:"), mb(meminfo, "GpuFreePagePool:"));
    }

    private static long mb(String all, String name) {
        for (String l : all.split("\n")) if (l.startsWith(name)) return Long.parseLong(l.substring(name.length()).replaceAll("\\D", "")) >> 10;
        return -1;
    }

    /**
     * 켜도 되는지 볼 때 남은 메모리에 더할 몫. S26 에서 가상 머신을 켜는 동안 3259MB 가운데 1103MB 가 돌아왔고(남은 메모리는 1058MB 줄었다),
     * 프로그램들이 949MB 를 더 쓰는 동안에는 786MB 가 돌아왔다(340MB 줄었다). 그래서 반까지, 많아도 본 만큼만 친다. 도는 동안의 선({@link VmEngine#LOW_MB}, {@link SwapPlan#STOP_MB}, {@link GpuRoom#STOP_MB})에는 더하지 않는다: 얼마나 빨리 돌아오는지 모르고,
     * 그 선들은 폰이 멎는 것을 막는다.
     *
     * @return 크기 (MB). 그런 드라이버가 아니면 0
     */
    long countedMb() { return gpuPoolMb <= 0 ? 0 : Math.min(COUNT_MB, gpuPoolMb / 2); }

    /** @return 기록에 적을 영어 한 마디 */
    String english() {
        return availableMb + " MB left on the phone" + (gpuMb < 0 ? "" : ", GPU " + gpuMb + " MB in use") + (gpuPoolMb < 0 ? "" : " and " + gpuPoolMb + " MB freed but kept by its driver")
                + (swapFreeMb < 0 ? "" : ", " + swapFreeMb + " MB of swap space free");
    }
}
