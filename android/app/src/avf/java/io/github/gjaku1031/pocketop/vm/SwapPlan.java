package io.github.gjaku1031.pocketop.vm;

/**
 * 폰의 램을 우분투의 스왑으로 쓸 때의 값과 물러서는 선 (vm/swap/README.md, docs/avf/DESIGN.md "폰의 램을 스왑으로"). 폰에서 잰 뒤 고칠 것은 모두 여기 있다.
 */
final class SwapPlan {
    /** 스왑을 쓸 때의 공유 창 (MB). 끝의 {@link #AREA_MB} 는 스왑이 쓴다. 창이 384 일 때 큰 화면에서 창 여럿을 열자 꽉 차 KWin 이 죽었다 */
    static final int WINDOW_MB = 640;
    /** 창의 끝에서 스왑이 쓰는 자리 (MB). 규약은 1MB 남짓을 쓰고, 창은 2MB 단위다 */
    static final int AREA_MB = 2;
    /** 스왑의 크기 (MB). 우분투가 보는 램 1408MB 와 더해 8GB 가 된다. 폰의 메모리는 우분투가 맡긴 만큼만 들고, 폰이 그것을 압축해 둔다 */
    static final int SWAP_MB = 6784;

    /** 폰에 남은 메모리가 여기까지 줄면 더 담지 않는다 (MB). {@link VmEngine#LOW_MB} 보다 위라야 끄기 전에 멈춘다 */
    static final int STOP_MB = 2048;
    /** 그때 우분투의 쓰기를 모두 합쳐 이만큼까지 세워 두고 (ms, 이만큼 내리 풀려 있으면 다시 센다), 그래도 자리가 나지 않으면 돌려보낸다. 바로 돌려보내면 몇 초 만에 스왑의 자리가 바닥나 프로그램이 죽었다 */
    static final int FULL_WAIT_MS = 5000;

    /** 담은 지 이만큼 지난 것을 폰의 zram 으로 보낸다 (ms). 금방 되찾거나 버리는 것은 보내지 않으려는 틈이다 */
    static final int SEND_MS = 2000;
    /** 폰에 남은 메모리가 {@link #HURRY_MB} 아래면 이만큼 (ms) */
    static final int SEND_HURRY_MS = 100;
    /** S26 은 1초에 1.1GB 를 보낸다. {@link #STOP_MB} 까지 1GB 를 남기고 서두른다 (MB) */
    static final int HURRY_MB = STOP_MB + 1024;
    /** 폰의 zram 에 자리가 이만큼 (MB) 남지 않으면 보내지 않는다: 폰의 다른 앱이 쓸 것이다. 1초에 한 번 보는데 그 사이에 1GB 남짓이 나간다 */
    static final int ZRAM_LEFT_MB = 2048;
    /**
     * 켠 뒤로 폰이 붙잡은 메모리가 멀쩡할 때의 가장 큰 값({@link #pinnedMostMb})보다 이만큼 넘게 는 채로 있으면 끈다 (MB).
     */
    static final int PINNED_OVER_MB = 100;
    /** 잇달아 이만큼 봐야 끈다. 1초에 한 번 본다: 폰 전체의 값이라 다른 앱이 잠깐 붙잡은 것도 든다 */
    static final int PINNED_LOOKS = 5;
    /** 주고받는 쪽의 크기 (바이트). 폰의 쪽이 이보다 크면 버린 것을 놓을 때 옆의 것까지 지워진다 */
    static final int PAGE_BYTES = 4096;

    /**
     * 안드로이드 17 의 앱 메모리 한도 (MB). 메모리가 12GB 이고 한도를 켜 둔 폰에서 앱이 보이지 않을 때의 값이다. 보일 때는 두 배지만 늘 이것으로 셈한다: 담은 것은
     * 줄일 수 없어, 보일 때 많이 담고 뒤로 가면 안드로이드가 가상 머신을 끝낸다.
     */
    static final int APP_MB = 4096;
    /** 그 한도의 이만큼까지만 쓴다 (%): 90 부터 안드로이드가 앱을 늦춘다 */
    private static final int APP_PERCENT = 90;
    /** 그 한도와 따로 세는, 앱이 zram 에 둘 수 있는 양 (MB). 같은 폰의 값이다 */
    private static final int APP_ZRAM_MB = 4096;
    /** 그 한도에 드는 앱의 나머지: 가상 머신을 돌리는 프로세스의 몫과 앱의 화면, 렌더러 (MB). 그림은 따로다 ({@link GpuRoom#MOST_MB}) */
    private static final int APP_OWN_MB = 512;

    /** 게스트의 모듈이 듣는 포트 (docs/avf/PROTOCOL.md) */
    static final int PORT = 7006;
    /** 마지막 부탁 뒤 자지 않고 지켜보는 시간 (us) */
    static final int SPIN_US = 1000;

    private SwapPlan() { }

    /** 사람이 고른 것 ({@code pocketop vm swap}) */
    enum Choice {
        /** 가상 머신에 메모리를 {@link Chip#SAFE_MB} 까지만 줄 수 있는 폰이면 쓴다 */
        AUTO, ON, OFF
    }

    /**
     * 켤 때 스왑을 얼마나 줄지.
     *
     * @param limitMb 이 폰의 가상 머신의 한도 (MB)
     * @param choice  사람이 고른 것
     * @param page    폰의 메모리 쪽의 크기 (바이트)
     * @return 크기 (MB). 쓰지 않으면 0
     */
    static int swapMb(int limitMb, Choice choice, int page) {
        if (page != PAGE_BYTES) return 0;
        return switch (choice) {
            case AUTO -> limitMb <= Chip.SAFE_MB ? SWAP_MB : 0;
            case ON -> SWAP_MB;
            case OFF -> 0;
        };
    }

    /**
     * 우분투가 다 써도 폰이 붙잡는 메모리는 여기까지다. 창은 두 번 세어진다: 게스트의 메모리로 한 번, 폰의 GPU 가 가져다 쓸 때 또 한 번. 창 밖의 그림도 GPU 가
     * 가져다 쓴다. 그림은 지금 쓰는 양이 아니라 천장으로 셈한다: 그 양은 {@code :gpu} 프로세스가 알고, 그것이 멎거나 다시 뜨는 동안의 낡은 값으로 멀쩡한
     * 가상 머신을 끄면 안 된다.
     *
     * @param memMb    가상 머신의 메모리
     * @param windowMb 공유 창
     * @return 크기 (MB)
     */
    static long pinnedMostMb(int memMb, long windowMb) { return memMb + windowMb + GpuRoom.MOST_MB; }

    /**
     * 지금 폰의 메모리를 얼마까지 써도 되는지. 1초마다 다시 정한다: 우분투가 아무리 빨리 맡겨도 그것만으로 {@link #STOP_MB} 아래로
     * 내려가지는 않는다. 그 사이 다른 앱이 쓴 만큼은 내려간다.
     * 이미 담은 것은 줄일 수 없으므로 답이 그보다 작으면 더 담지 않을 뿐이다.
     *
     * @param swapMb      스왑의 크기
     * @param heldMb      지금 담은 것. {@code availableMb} 보다 먼저 읽은 것이라야 한다
     * @param outMb       그 가운데 폰의 zram 에 나가 있는 것
     * @param availableMb 폰에 남은 메모리
     * @param memMb       가상 머신의 메모리
     * @param appMb       안드로이드가 앱에 건 한도. 없으면 {@link Integer#MAX_VALUE}
     * @return 한도 (MB)
     */
    static int allowMb(int swapMb, int heldMb, int outMb, long availableMb, int memMb, int appMb) {
        long phone = heldMb + Math.max(0, availableMb - STOP_MB);
        long app = appMb == Integer.MAX_VALUE ? appMb : Math.max(0, (long) appMb * APP_PERCENT / 100 - memMb - APP_OWN_MB - GpuRoom.MOST_MB) + Math.min(outMb, APP_ZRAM_MB * APP_PERCENT / 100);
        return (int) Math.min(swapMb, Math.min(phone, app));
    }
}
