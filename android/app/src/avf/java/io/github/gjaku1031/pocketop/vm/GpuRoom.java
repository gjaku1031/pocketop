package io.github.gjaku1031.pocketop.vm;

/**
 * 우분투의 그림(창마다의 버퍼, 화면 한 장 한 장)에 폰의 메모리를 얼마나 써도 되는지. 가상 머신의 메모리와 따로 폰에서 나가므로, 여기서 막지 않으면 그림을
 * 많이 쥔 프로그램 하나가 {@link VmEngine#LOW_MB} 를 건드려 우분투가 통째로 꺼진다 (vm/venus/PROTOCOL.md "창 밖의 자원").
 */
public final class GpuRoom {
    /**
     * 아무리 남아도 이만큼까지다 (MB). 폰의 GPU 는 이것을 앱의 메모리에서 바로 읽고 쓰므로, 폰이 고정한 메모리({@code nr_foll_pin_*})와 앱의 메모리 한도에도
     * 이만큼까지 더 셀 수 있다. 셈은 docs/avf/DESIGN.md "기준 폰과 메모리"
     */
    public static final int MOST_MB = 1024;
    /** 폰에 남은 메모리가 여기까지 줄면 더 쓰지 않는다 (MB) */
    static final int STOP_MB = VmEngine.LOW_MB + 256;
    /**
     * 프로그램이 바로 잡는 GPU 메모리는 잡고 나서 이만큼이 남을 때만 준다 (MB). 초마다 수백 MB 로 늘기도 하는 몫이라 가장 먼저 멈춘다. 그 아래에서 더 나갈 것은
     * 128MB({@code OWN_EXTRA}, vm/venus/host/host.c), 가상 머신이 아직 만지지 않은 메모리(꺼졌을 때 crosvm 이 쥔 것이 1517MB 라 531MB), {@link SwapPlan#STOP_MB}
     * 까지의 스왑이다. 셈은 {@code GpuRoomTest} 에 있다
     */
    static final int OWN_STOP_MB = 2432;
    /** 놓았다 다시 잡는 것과 위의 128MB 도 여기까지만 준다 (MB) */
    static final int OWN_LEAST_MB = VmEngine.LOW_MB + 128;
    /**
     * 프로그램들에 알리는 그래픽 메모리의 크기 (MB). 0 은 드라이버가 말한 그대로다. 줄이면 게스트의 zink 이 놓은 버퍼를 덜 쥐지만(8분의 1까지), 26.2.7 전의 zink 은 작은
     * 그림 하나를 2MB 로 세어 묶음을 일찍 끊고 GPU 를 기다린다. 1024 면 작은 그림 400개쯤이다. 서버의 크롬에서는 줄여도 꼭대기가 그대로였다 (docs/avf/DESIGN.md)
     */
    static final int HEAP_MB = 0;

    private GpuRoom() { }

    /**
     * 1초에 한 번 묻는다. 남은 것의 반만 내준다: 그 1초 동안 스왑과 프로그램들의 다른 메모리도 같은 것을 저마다 쓴다. 통째로 내주면 모두가 한꺼번에 쓸 때 선을 지나친다.
     *
     * @param availableBytes 폰에 남은 메모리
     * @return 지금보다 더 써도 되는 양 (바이트)
     */
    public static long spareBytes(long availableBytes) { return Math.max(0, availableBytes - ((long) STOP_MB << 20)) / 2; }

    /** @return 렌더러를 켤 때 줄 것 (바이트): {@link #MOST_MB}, {@link #OWN_STOP_MB}, {@link #OWN_LEAST_MB}, {@link #HEAP_MB} */
    public static long[] limits() { return new long[] {(long) MOST_MB << 20, (long) OWN_STOP_MB << 20, (long) OWN_LEAST_MB << 20, (long) HEAP_MB << 20}; }
}
