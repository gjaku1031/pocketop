package io.github.gjaku1031.pocketop.relay;

/** 입력 기록 12바이트를 만든다: {@code op} 1, {@code slot} 1, {@code code} 2, {@code x} 4, {@code y} 4 (리틀 엔디언). 뜻은 {@code docs/avf/PROTOCOL.md} "입력". */
public final class InputRecord {
    /** 기록 하나의 바이트 수 */
    public static final int SIZE = 12;
    /** 붙으면 게스트가 먼저 보내는 {@link #PING} 의 {@code code}: 이 꼴의 판 */
    public static final int FORMAT = 1;

    /** 한 묶음의 끝. 이때까지의 기록이 한꺼번에 데스크탑에 간다 */
    public static final int SYN = 0;
    /** 키. {@code code} = 리눅스 키 코드, {@code x} = 1 눌림, 0 뗌 */
    public static final int KEY = 1;
    /** 마우스를 절대 자리(0~65535)로 */
    public static final int MOVE = 2;
    /** 마우스 단추. {@code code} = 0x110 왼쪽, 0x111 오른쪽, 0x112 가운데, 0x113, 0x114 */
    public static final int BUTTON = 3;
    /** 휠. {@code x} 는 오른쪽이 +, {@code y} 는 위가 +, 한 칸 = 120 */
    public static final int WHEEL = 4;
    /** 손가락 닿음과 움직임. {@code slot} = 0~9, 자리는 0~65535 */
    public static final int TOUCH = 5;
    /** 손가락 뗌 */
    public static final int TOUCH_UP = 6;
    /** 눌린 것을 모두 뗌 */
    public static final int RESET = 7;
    /** 앞의 기록을 다 넣은 뒤 그대로 돌려받는다 */
    public static final int PING = 8;

    private InputRecord() { }

    /**
     * 기록 하나를 버퍼에 쓴다. 여럿을 모아 한 번에 보내려고 자리를 받는다.
     *
     * @param to   쓸 버퍼
     * @param at   쓸 자리. 뒤로 {@link #SIZE} 바이트가 있어야 한다
     * @param op   종류
     * @param slot 손가락 번호. 안 쓰면 0
     * @param code 키나 단추. 안 쓰면 0
     * @param x    첫 값
     * @param y    둘째 값
     */
    public static void put(byte[] to, int at, int op, int slot, int code, int x, int y) {
        to[at] = (byte) op;
        to[at + 1] = (byte) slot;
        to[at + 2] = (byte) code;
        to[at + 3] = (byte) (code >> 8);
        Frames.putInt(to, at + 4, x);
        Frames.putInt(to, at + 8, y);
    }

    /**
     * 받은 기록의 첫 값.
     *
     * @param record {@link #SIZE} 바이트
     * @return {@code x}
     */
    public static int x(byte[] record) { return Frames.getInt(record, 4); }
}
