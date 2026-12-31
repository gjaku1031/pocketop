package io.github.gjaku1031.pocketop.vm;

/**
 * 담은 것을 폰의 zram 으로 얼마나 빨리 보낼지 정한다. 1초에 한 번 묻는다. 보내는 일은 네이티브가 한다 (vm/swap/swap_host.c).
 * <p>
 * 폰이 받아 줄 수 없으면 그만둔다: zram 의 자리가 얼마 남지 않았거나, 보냈는데 남은 메모리가 늘지 않을 때(이미 압축된 그림 같은 것)다.
 */
final class SwapSender {
    /** 보내지 않는다 */
    static final int OFF = 0;
    /** 이만큼 나갈 때마다 얻은 것을 본다 (MB) */
    private static final int LOOK_MB = 256;
    /** 나간 것의 이만큼도 (분모) 남은 메모리로 돌아오지 않으면 헛일이다. 다른 앱이 그 사이 썼을 수도 있어 잇달아 {@link #POOR_LOOKS} 번 봐야 그만둔다 */
    private static final int POOR_PART = 8, POOR_LOOKS = 2;
    /** 헛일이면 이만큼 쉬고 다시 해 본다 (ms). 남은 메모리가 적으면 짧게: 다른 앱이 먹어 늘지 않은 것일 수 있고, 그때가 가장 급하다 */
    private static final long REST_MS = 30_000, REST_HURRY_MS = 3_000;

    private int heldBefore, outBefore = -1, poor;
    private long availableBefore, restFrom = Long.MIN_VALUE / 2;

    /**
     * @param heldMb      담은 것. {@code outMb} 도 든다
     * @param outMb       그 가운데 폰의 zram 에 나가 있는 것
     * @param availableMb 폰에 남은 메모리
     * @param zramFreeMb  폰의 zram 에 남은 자리. 모르면 -1
     * @param now         지금 (ms, 흐르기만 하면 된다)
     * @return 담은 지 이만큼(ms) 지난 것을 보낸다. {@link #OFF} 면 보내지 않는다
     */
    int afterMs(int heldMb, int outMb, long availableMb, long zramFreeMb, long now) {
        if (outBefore < 0 || outMb < outBefore) mark(heldMb, outMb, availableMb);   // 우분투가 되찾거나 버려 줄었다
        else if (outMb - outBefore >= LOOK_MB) {
            long gained = availableMb - availableBefore + heldMb - heldBefore;   // 그 사이 새로 담은 만큼은 줄었을 것이다
            poor = gained < (outMb - outBefore) / POOR_PART ? poor + 1 : 0;
            if (poor >= POOR_LOOKS) {
                poor = 0;
                restFrom = now;
            }
            mark(heldMb, outMb, availableMb);
        }
        boolean hurry = availableMb < SwapPlan.HURRY_MB;
        if (now - restFrom < (hurry ? REST_HURRY_MS : REST_MS) || zramFreeMb >= 0 && zramFreeMb < SwapPlan.ZRAM_LEFT_MB) return OFF;
        return hurry ? SwapPlan.SEND_HURRY_MS : SwapPlan.SEND_MS;
    }

    private void mark(int heldMb, int outMb, long availableMb) {
        heldBefore = heldMb;
        outBefore = outMb;
        availableBefore = availableMb;
    }
}
