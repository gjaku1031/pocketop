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

    private GpuRoom() { }

    /**
     * 1초에 한 번 묻는다. 남은 것의 반만 내준다: 그 1초 동안 스왑과 프로그램들의 다른 메모리도 같은 것을 저마다 쓴다. 통째로 내주면 모두가 한꺼번에 쓸 때 선을 지나친다.
     *
     * @param availableBytes 폰에 남은 메모리
     * @return 지금보다 더 써도 되는 양 (바이트). 0 이면 프로그램들이 GPU 메모리를 새로 잡는 것도 잠깐씩 세운다 (vm/venus/PROTOCOL.md)
     */
    public static long spareBytes(long availableBytes) { return Math.max(0, availableBytes - ((long) STOP_MB << 20)) / 2; }
}
