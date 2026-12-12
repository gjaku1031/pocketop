package io.github.gjaku1031.pocketop.shellinput;

import java.io.IOException;

/**
 * 입력 문을 오가는 바이트 (ADR-0037). 서로 확인한 뒤({@link InputDoor})의 말이다. 숫자는 big-endian. 안드로이드 클래스를 쓰지 않는다.
 * <p>
 * <b>앱 → 입력 상주</b>: 한 바이트 명령.
 * <ul>
 * <li>{@link #HOLD}: 바깥 키보드·마우스를 독점해 나에게 보내라. 독점은 이 말이 있을 때만 한다.
 *     사용자가 단축키로 놓은 동안({@link #WATCHING})에는 따르지 않는다: 다시 쥐게 하려면 {@link #RELEASE} 를 먼저 보낸다</li>
 * <li>{@link #RELEASE}: 놓아라. 장치를 닫는다 (단축키도 지켜보지 않는다)</li>
 * <li>{@link #ALIVE}: 살아 있다. 장치를 쥔 동안 이 말(이나 다른 명령)이 {@link InputRelay#SILENCE_NS} 동안 없으면 상주가 놓고 끊는다</li>
 * <li>{@link #QUIT}: 끝나라. 무선 디버깅이 꺼진 동안에는 앱이 셸로 상주를 내릴 수 없어서 문으로 받는다</li>
 * </ul>
 * <b>입력 상주 → 앱</b>: 머리 한 바이트와 정해진 길이.
 * <ul>
 * <li>{@link #EVENT} 사건 (18바이트): 장치 번호 1 · type 2 · code 2 · value 4 · 읽은 시각 8.
 *     type·code·value 는 리눅스 evdev 그대로다 (키와 버튼 EV_KEY, 이동과 휠 EV_REL, 한 묶음의 끝 EV_SYN/SYN_REPORT 만 보낸다).
 *     시각은 상주가 읽은 때의 단조 시계 ns 다 ({@code System.nanoTime}, 앱과 같은 시계). 커널이 찍은 때보다 0.1ms 쯤 늦다:
 *     자바로는 장치의 시계를 단조 시계로 바꿀 수 없다</li>
 * <li>{@link #STATE} 상태 (4바이트): 상태 1 · 열린 장치 수 1 · 독점한 장치 수 1. 바뀔 때마다 보낸다.
 *     {@link #WATCHING} 을 받으면 앱은 눌러 둔 키와 버튼을 모두 뗀다 (사용자가 단축키로 폰에 돌려줬다)</li>
 * <li>{@link #DEVICE} 장치 (4바이트): 장치 번호 1 · 종류 1 ({@link #KEYBOARD}·{@link #MOUSE} 비트) · 붙음 1/빠짐 0.
 *     독점했을 때 붙음, 독점한 장치가 사라지거나 사건을 잃었을 때 빠짐. 빠진 장치의 눌린 키는 앱이 뗀다</li>
 * </ul>
 */
public final class InputWire {
    public static final byte HOLD = 'G', RELEASE = 'R', ALIVE = 'A', QUIT = 'Q';
    public static final byte EVENT = 'E', STATE = 'S', DEVICE = 'D';
    public static final int EVENT_BYTES = 18, STATE_BYTES = 4, DEVICE_BYTES = 4;
    /** 상태: 장치를 열지 않음 · 독점하려 함(눌린 키가 없는 장치부터 독점) · 단축키로 놓고 그 단축키만 지켜봄 */
    public static final int IDLE = 0, HOLDING = 1, WATCHING = 2;
    public static final int KEYBOARD = 1, MOUSE = 2;
    /** 리눅스 evdev 의 사건 종류 (linux/input-event-codes.h) */
    public static final int EV_SYN = 0, EV_KEY = 1, EV_REL = 2;
    public static final int SYN_REPORT = 0, SYN_DROPPED = 3;

    private InputWire() { }

    /** 상주가 보낼 바이트를 모으는 곳. 한 번에 보내려고 묶음마다 채웠다 비운다 */
    public static final class Out {
        private byte[] b = new byte[EVENT_BYTES * 64];
        private int n;

        public byte[] bytes() { return b; }
        public int length() { return n; }
        public void clear() { n = 0; }

        public void event(int device, int type, int code, int value, long timeNs) {
            room(EVENT_BYTES);
            b[n++] = EVENT;
            b[n++] = (byte) device;
            put16(type);
            put16(code);
            put32(value);
            put32((int) (timeNs >>> 32));
            put32((int) timeNs);
        }

        public void state(int state, int open, int grabbed) {
            room(STATE_BYTES);
            b[n++] = STATE;
            b[n++] = (byte) state;
            b[n++] = (byte) Math.min(open, 255);
            b[n++] = (byte) Math.min(grabbed, 255);
        }

        public void device(int index, int kind, boolean present) {
            room(DEVICE_BYTES);
            b[n++] = DEVICE;
            b[n++] = (byte) index;
            b[n++] = (byte) kind;
            b[n++] = (byte) (present ? 1 : 0);
        }

        private void room(int more) { if (n + more > b.length) b = java.util.Arrays.copyOf(b, Math.max(b.length * 2, n + more)); }
        private void put16(int v) { b[n++] = (byte) (v >>> 8); b[n++] = (byte) v; }
        private void put32(int v) { b[n++] = (byte) (v >>> 24); b[n++] = (byte) (v >>> 16); b[n++] = (byte) (v >>> 8); b[n++] = (byte) v; }
    }

    /** 앱이 받는 것 */
    public interface Sink {
        void event(int device, int type, int code, int value, long timeNs);
        void state(int state, int open, int grabbed);
        void device(int index, int kind, boolean present);
    }

    /** 앱 쪽: 받은 바이트를 메시지로 푼다. 메시지가 읽기 사이에 걸쳐 와도 된다 */
    public static final class Decoder {
        private final byte[] part = new byte[EVENT_BYTES];
        private int have;

        /** 모르는 머리가 오면 IOException: 앱은 연결을 끊는다 (어긋난 뒤의 바이트를 사건으로 읽지 않게) */
        public void feed(byte[] b, int off, int len, Sink sink) throws IOException {
            for (int i = off; i < off + len; i++) {
                part[have++] = b[i];
                int need = size(part[0]);
                if (need < 0) throw new IOException("unknown message head " + (part[0] & 0xff));
                if (have < need) continue;
                have = 0;
                switch (part[0]) {
                    case EVENT: sink.event(part[1] & 0xff, get16(2), get16(4), get32(6), ((long) get32(10) << 32) | (get32(14) & 0xffffffffL)); break;
                    case STATE: sink.state(part[1] & 0xff, part[2] & 0xff, part[3] & 0xff); break;
                    default: sink.device(part[1] & 0xff, part[2] & 0xff, part[3] != 0); break;
                }
            }
        }

        private static int size(byte head) {
            switch (head) {
                case EVENT: return EVENT_BYTES;
                case STATE: return STATE_BYTES;
                case DEVICE: return DEVICE_BYTES;
                default: return -1;
            }
        }

        private int get16(int i) { return ((part[i] & 0xff) << 8) | (part[i + 1] & 0xff); }
        private int get32(int i) { return (get16(i) << 16) | get16(i + 2); }
    }
}
