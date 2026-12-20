package io.github.gjaku1031.pocketop.shellinput;

import java.io.IOException;

/**
 * 입력 문을 오가는 바이트 (ADR-0037). 서로 확인한 뒤({@link InputDoor})의 말이다. 숫자는 big-endian. 안드로이드 클래스를 쓰지 않는다.
 * <p>
 * <b>앱 → 입력 상주</b>: 한 바이트 명령. {@link #HOLD} 는 뒤에 한 바이트, {@link #PHONE_KEY} 는 네 바이트가 더 온다.
 * <ul>
 * <li>{@link #HOLD} 와 종류 한 바이트 ({@link #KEYBOARD}·{@link #MOUSE}·{@link #WATCH_KEYBOARD} 비트, 하나는 있어야 한다): 바깥 장치
 *     가운데 그 종류를 독점해 나에게 보내라. {@link #WATCH_KEYBOARD} 는 {@link #KEYBOARD} 대신 쓴다: 키보드는 폰에 두고 놓고 잡는
 *     단축키만 지켜봐라 ({@link #WATCHING} 이 된다. 사용자가 그 단축키를 누르면 키보드를 쥔다). 독점은 이 말이 있을 때만 한다. 종류를 바꾸려면 새 종류로 다시 보낸다 (빠진 종류는 놓는다).
 *     글자판과 마우스가 한 장치에 있으면 키보드로 친다. 사용자가 단축키로 키보드를 놓은 동안({@link #WATCHING})에는 키보드를 쥐라는
 *     말을 따르지 않는다 (마우스는 따른다): 키보드를 다시 쥐게 하려면 {@link #RELEASE} 를 먼저 보낸다</li>
 * <li>{@link #RELEASE}: 모두 놓아라. 장치를 닫는다 (단축키도 지켜보지 않는다)</li>
 * <li>{@link #ALIVE}: 살아 있다. 장치를 쥔 동안 이 말(이나 다른 명령)이 {@link InputRelay#SILENCE_NS} 동안 없으면 상주가 놓고 끊는다</li>
 * <li>{@link #QUIT}: 끝나라. 무선 디버깅이 꺼진 동안에는 앱이 셸로 상주를 내릴 수 없어서 문으로 받는다</li>
 * <li>{@link #TALLY}: 지금까지의 누적 수를 답하라 ({@link #COUNTS})</li>
 * <li>{@link #PHONE_KEY} 와 안드로이드 키코드 2 · 누름 1/뗌 0 · 반복 횟수 1 (255 까지): 그 키를 안드로이드에 넣어라.
 *     독점한 키보드에서 읽었지만 폰의 것인 키다. 정해 둔 키({@link PhoneKeys#returned})가 아니면 끊는다.
 *     누른 채 연결이 끝나면 상주가 뗀다</li>
 * </ul>
 * <b>입력 상주 → 앱</b>: 머리 한 바이트와 정해진 길이.
 * <ul>
 * <li>{@link #EVENT} 사건 (18바이트): 장치 번호 1 · type 2 · code 2 · value 4 · 읽은 시각 8.
 *     type·code·value 는 리눅스 evdev 그대로다 (키와 버튼 EV_KEY, 이동과 휠 EV_REL, 한 묶음의 끝 EV_SYN/SYN_REPORT 만 보낸다).
 *     시각은 상주가 읽은 때의 단조 시계 ns 다 ({@code System.nanoTime}, 앱과 같은 시계). 커널이 찍은 때보다 0.1ms 쯤 늦다:
 *     자바로는 장치의 시계를 단조 시계로 바꿀 수 없다</li>
 * <li>{@link #STATE} 상태 (5바이트): 상태 1 · 열린 장치 수 1 · 독점한 장치 수 1 · 단축키를 본 횟수 1 (256 에서 0 으로). 바뀔 때마다 보낸다.
 *     횟수가 바뀌었으면 사용자가 단축키를 누른 것이다: 앱의 말로 바뀐 상태와 이것으로 가른다.
 *     {@link #WATCHING} 은 키보드가 폰의 것이라는 뜻이다: 앱은 키보드로 눌러 둔 키를 모두 뗀다.
 *     앱이 바란 마우스는 그동안에도 쥐고 있다</li>
 * <li>{@link #DEVICE} 장치 (5바이트 + 글): 장치 번호 1 · 종류 1 ({@link #KEYBOARD}·{@link #MOUSE} 비트) · 붙음 1/빠짐 0 ·
 *     글 길이 1 · 장치의 descriptor (ASCII, {@link #MAX_DESCRIPTOR} 까지. 모르거나 빠짐이면 길이 0).
 *     독점했을 때 붙음, 독점한 장치를 놓거나 그 장치가 사라지거나 사건을 잃었을 때 빠짐. 빠진 장치의 눌린 키는 앱이 뗀다.
 *     descriptor 는 안드로이드가 그 장치에 붙인 이름표다 ({@code InputDevice.getDescriptor} 와 같은 값): 앱이 같은 장치의
 *     키보드 배열을 찾는 데 쓴다</li>
 * <li>{@link #COUNTS} 누적 수 (33바이트): 32비트 여덟 개, 상주가 뜬 뒤로 센 것. 차례는 {@link #SENT_KEY_DOWN} 부터.
 *     키가 빠지는지·늦는지를 단계마다 견주려는 것이다: 앱은 이 답을 받을 때까지 받은 사건을 같은 갈래로 세어 견준다
 *     (답은 그 전에 보낸 사건 뒤에 온다). 어느 키인지는 세지 않는다</li>
 * </ul>
 */
public final class InputWire {
    public static final byte HOLD = 'G', RELEASE = 'R', ALIVE = 'A', QUIT = 'Q', TALLY = 'T', PHONE_KEY = 'K';
    public static final byte EVENT = 'E', STATE = 'S', DEVICE = 'D', COUNTS = 'C';
    public static final int EVENT_BYTES = 18, STATE_BYTES = 5, DEVICE_HEAD_BYTES = 5, MAX_DESCRIPTOR = 80;
    /**
     * 누적 수의 차례 ({@link #COUNTS}). 앞의 넷은 앱에 보낸 사건이다: 키·버튼의 누름(커널 반복 포함), 뗌, 이동·휠(EV_REL), 묶음 끝.
     * 그 뒤: 담았지만 보내지 못한 사건(단축키를 본 묶음의 나머지, 앱이 받지 않음), 커널이 사건을 버린 횟수(SYN_DROPPED),
     * 독점하지 않은 장치에서 본 키 사건(안드로이드로 갔다: 독점을 미룬 동안과 지켜보는 동안), 놓고 잡는 단축키를 본 횟수
     */
    public static final int SENT_KEY_DOWN = 0, SENT_KEY_UP = 1, SENT_REL = 2, SENT_SYN = 3, UNSENT = 4, KERNEL_DROPPED = 5,
            UNGRABBED_KEYS = 6, CHORDS = 7, COUNT_FIELDS = 8;
    public static final int COUNTS_BYTES = 1 + 4 * COUNT_FIELDS;
    /** 상태: 장치를 열지 않음 · 독점하려 함(눌린 키가 없는 장치부터 독점) · 단축키로 키보드를 놓고 그 단축키만 지켜봄 */
    public static final int IDLE = 0, HOLDING = 1, WATCHING = 2;
    /** 종류. {@link #WATCH_KEYBOARD} 는 {@link #HOLD} 에만 있다: 키보드를 쥐지 않고 놓고 잡는 단축키만 지켜본다 */
    public static final int KEYBOARD = io.github.gjaku1031.pocketop.input.InputCapture.Shell.KEYBOARD, MOUSE = io.github.gjaku1031.pocketop.input.InputCapture.Shell.MOUSE,
            WATCH_KEYBOARD = io.github.gjaku1031.pocketop.input.InputCapture.Shell.WATCH_KEYBOARD;   // 앱이 말하는 종류 그대로 (상수라 상주 프로세스에도 값으로 들어간다)
    /** 리눅스 evdev 의 사건 종류 (linux/input-event-codes.h) */
    public static final int EV_SYN = 0, EV_KEY = 1, EV_REL = 2;
    public static final int SYN_REPORT = 0, SYN_DROPPED = 3;

    private InputWire() { }

    /** 그 명령 뒤에 더 오는 바이트 수 */
    static int argumentBytes(byte command) { return command == HOLD ? 1 : command == PHONE_KEY ? 4 : 0; }

    /** {@link #PHONE_KEY} 한 마디 */
    static byte[] phoneKey(int code, boolean down, int repeat) {
        return new byte[]{PHONE_KEY, (byte) (code >>> 8), (byte) code, (byte) (down ? 1 : 0), (byte) Math.min(repeat, 255)};
    }

    /** 상주가 보낼 바이트를 모으는 곳. 한 번에 보내려고 묶음마다 채웠다 비운다 */
    public static final class Out {
        private byte[] b = new byte[EVENT_BYTES * 64];
        private int n;

        /**
         * 모은 바이트. 배열은 채울 때 바뀔 수 있어 보낼 때마다 다시 얻는다.
         *
         * @return 버퍼 (앞의 {@link #length} 바이트만 뜻이 있다)
         */
        public byte[] bytes() { return b; }
        /**
         * 모은 길이.
         *
         * @return 지금까지 채운 바이트 수
         */
        public int length() { return n; }
        /** 보낸 뒤 비운다 (버퍼는 그대로 다시 쓴다). */
        public void clear() { n = 0; }

        /**
         * {@link #EVENT} 한 마디를 담는다.
         *
         * @param device 장치 번호 (0 ~ 255)
         * @param type   evdev 사건 종류 ({@link #EV_KEY}·{@link #EV_REL}·{@link #EV_SYN})
         * @param code   evdev 코드 (키 번호, REL_X 같은 축)
         * @param value  evdev 값 (키는 1 누름·0 뗌·2 커널 반복, 축은 움직인 양)
         * @param timeNs 상주가 읽은 때 (단조 시계 ns)
         */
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

        /**
         * {@link #STATE} 한 마디를 담는다. 수는 255 에서 자른다.
         *
         * @param state   {@link #IDLE}·{@link #HOLDING}·{@link #WATCHING}
         * @param open    열린 장치 수
         * @param grabbed 독점한 장치 수
         * @param chords  놓고 잡는 단축키를 본 횟수 (아래 8비트만 보낸다)
         */
        public void state(int state, int open, int grabbed, int chords) {
            room(STATE_BYTES);
            b[n++] = STATE;
            b[n++] = (byte) state;
            b[n++] = (byte) Math.min(open, 255);
            b[n++] = (byte) Math.min(grabbed, 255);
            b[n++] = (byte) chords;
        }

        /**
         * {@link #DEVICE} 한 마디를 담는다. descriptor 가 ASCII 가 아니거나 {@value #MAX_DESCRIPTOR} 자를 넘으면 모르는 것(빈 글)으로 보낸다.
         *
         * @param index      장치 번호 (0 ~ 255)
         * @param kind       {@link #KEYBOARD}·{@link #MOUSE} 비트
         * @param present    붙음이면 참, 빠짐이면 거짓
         * @param descriptor 안드로이드가 그 장치에 붙인 이름표 (모르면 빈 글, null 은 안 된다)
         */
        public void device(int index, int kind, boolean present, String descriptor) {
            String d = descriptor.length() <= MAX_DESCRIPTOR && descriptor.chars().allMatch(c -> c > 0x20 && c < 0x7f) ? descriptor : "";
            room(DEVICE_HEAD_BYTES + d.length());
            b[n++] = DEVICE;
            b[n++] = (byte) index;
            b[n++] = (byte) kind;
            b[n++] = (byte) (present ? 1 : 0);
            b[n++] = (byte) d.length();
            for (int i = 0; i < d.length(); i++) b[n++] = (byte) d.charAt(i);
        }

        /**
         * {@link #COUNTS} 한 마디를 담는다.
         *
         * @param counts 누적 수 ({@link #COUNT_FIELDS} 개 이상, 차례는 {@link #SENT_KEY_DOWN} 부터)
         */
        public void counts(int[] counts) {
            room(COUNTS_BYTES);
            b[n++] = COUNTS;
            for (int i = 0; i < COUNT_FIELDS; i++) put32(counts[i]);
        }

        private void room(int more) { if (n + more > b.length) b = java.util.Arrays.copyOf(b, Math.max(b.length * 2, n + more)); }
        private void put16(int v) { b[n++] = (byte) (v >>> 8); b[n++] = (byte) v; }
        private void put32(int v) { b[n++] = (byte) (v >>> 24); b[n++] = (byte) (v >>> 16); b[n++] = (byte) (v >>> 8); b[n++] = (byte) v; }
    }

    /** 앱이 받는 것 */
    public interface Sink {
        /**
         * 사건 하나를 받았다 (메인 스레드).
         *
         * @param device 상주의 장치 번호
         * @param type   evdev 사건 종류
         * @param code   evdev 코드
         * @param value  evdev 값
         * @param timeNs 상주가 읽은 때 (단조 시계 ns, 앱과 같은 시계)
         */
        void event(int device, int type, int code, int value, long timeNs);
        /**
         * 상주의 상태가 바뀌었다.
         *
         * @param state   {@link #IDLE}·{@link #HOLDING}·{@link #WATCHING}
         * @param open    열린 장치 수
         * @param grabbed 독점한 장치 수
         * @param chords  단축키를 본 횟수 (0~255 를 돈다: 앞의 값과 다르면 사용자가 눌렀다)
         */
        void state(int state, int open, int grabbed, int chords);
        /**
         * 장치가 붙거나 빠졌다.
         *
         * @param index      상주의 장치 번호 (같은 번호가 다시 오면 앞의 장치는 빠진 것이다)
         * @param kind       {@link #KEYBOARD}·{@link #MOUSE} 비트
         * @param present    붙음이면 참
         * @param descriptor 안드로이드의 장치 이름표, 모르면 빈 글
         */
        void device(int index, int kind, boolean present, String descriptor);
        /**
         * {@link #TALLY} 의 답이 왔다.
         *
         * @param counts 상주의 누적 수 ({@link #COUNT_FIELDS} 개, 차례는 {@link #SENT_KEY_DOWN} 부터)
         */
        void counts(int[] counts);
    }

    /** 앱 쪽: 받은 바이트를 메시지로 푼다. 메시지가 읽기 사이에 걸쳐 와도 된다 */
    public static final class Decoder {
        private final byte[] part = new byte[Math.max(EVENT_BYTES, DEVICE_HEAD_BYTES + MAX_DESCRIPTOR)];
        private int have;

        /**
         * 받은 바이트를 넣는다. 다 찬 메시지마다 sink 를 부르고, 걸친 나머지는 다음 부름까지 쥔다.
         *
         * @param b    받은 바이트
         * @param off  b 에서 읽기 시작할 곳
         * @param len  읽을 길이
         * @param sink 푼 메시지를 받을 쪽
         * @throws IOException 모르는 머리나 너무 긴 글이 왔다: 앱은 연결을 끊는다 (어긋난 뒤의 바이트를 사건으로 읽지 않게)
         */
        public void feed(byte[] b, int off, int len, Sink sink) throws IOException {
            for (int i = off; i < off + len; i++) {
                part[have++] = b[i];
                int need = size();
                if (need < 0) throw new IOException("unknown message head " + (part[0] & 0xff));
                if (have < need) continue;
                have = 0;
                switch (part[0]) {
                    case EVENT: sink.event(part[1] & 0xff, get16(2), get16(4), get32(6), ((long) get32(10) << 32) | (get32(14) & 0xffffffffL)); break;
                    case STATE: sink.state(part[1] & 0xff, part[2] & 0xff, part[3] & 0xff, part[4] & 0xff); break;
                    case COUNTS: {
                        int[] counts = new int[COUNT_FIELDS];
                        for (int c = 0; c < COUNT_FIELDS; c++) counts[c] = get32(1 + 4 * c);
                        sink.counts(counts);
                        break;
                    }
                    default:
                        sink.device(part[1] & 0xff, part[2] & 0xff, part[3] != 0,
                                new String(part, DEVICE_HEAD_BYTES, need - DEVICE_HEAD_BYTES, java.nio.charset.StandardCharsets.US_ASCII));
                        break;
                }
            }
        }

        /** 읽는 중인 메시지의 길이. 장치는 글 길이 바이트까지 와야 안다 */
        private int size() {
            switch (part[0]) {
                case EVENT: return EVENT_BYTES;
                case STATE: return STATE_BYTES;
                case COUNTS: return COUNTS_BYTES;
                case DEVICE: {
                    if (have < DEVICE_HEAD_BYTES) return DEVICE_HEAD_BYTES;
                    int text = part[DEVICE_HEAD_BYTES - 1] & 0xff;
                    return text > MAX_DESCRIPTOR ? -1 : DEVICE_HEAD_BYTES + text;
                }
                default: return -1;
            }
        }

        private int get16(int i) { return ((part[i] & 0xff) << 8) | (part[i + 1] & 0xff); }
        private int get32(int i) { return (get16(i) << 16) | get16(i + 2); }
    }
}
