package io.github.gjaku1031.pocketop.relay;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** 틀: 종류 1바이트, 길이 4바이트(리틀 엔디언), 내용. 번호는 게스트의 {@code vm/relay/frame.go} 와 같다. */
final class Frames {
    static final int STDIN = 0;
    static final int STDOUT = 1;
    static final int STDERR = 2;
    static final int SIZE = 3;
    static final int SIGNAL = 4;
    static final int EXIT = 5;
    static final int END = 6;
    static final int WINDOW = 7;

    static final int HEADER = 5;
    /** 내용의 상한 */
    static final int MAX = 64 << 10;
    /** 게스트가 돌려주기({@link #WINDOW}) 전에 보낼 수 있는 입력의 양 */
    static final int STDIN_WINDOW = 256 << 10;

    private Frames() { }

    static byte[] frame(int kind, byte[] body, int off, int len) {
        byte[] b = new byte[HEADER + len];
        b[0] = (byte) kind;
        putInt(b, 1, len);
        System.arraycopy(body, off, b, HEADER, len);
        return b;
    }

    static byte[] frame(int kind, byte... body) { return frame(kind, body, 0, body.length); }

    /** 창 크기의 틀: 칸, 줄, 가로 px, 세로 px 를 2바이트씩 */
    static byte[] size(int cols, int rows, int xpixel, int ypixel) {
        byte[] body = new byte[8];
        int at = 0;
        for (int v : new int[] {cols, rows, xpixel, ypixel}) {
            body[at++] = (byte) v;
            body[at++] = (byte) (v >> 8);
        }
        return frame(SIZE, body);
    }

    static void putInt(byte[] b, int at, int v) {
        for (int i = 0; i < 4; i++) b[at + i] = (byte) (v >> (8 * i));
    }

    static int getInt(byte[] b, int at) {
        return (b[at] & 255) | (b[at + 1] & 255) << 8 | (b[at + 2] & 255) << 16 | (b[at + 3] & 255) << 24;
    }

    /** 틀을 이어 읽는다. 읽은 내용은 {@link #body} 의 앞 {@link #length} 바이트이고 다음 {@link #next} 까지만 산다. */
    static final class Reader {
        private final DataInputStream in;
        private final byte[] head = new byte[HEADER];
        final byte[] body = new byte[MAX];
        int length;

        Reader(InputStream in) { this.in = new DataInputStream(in); }

        /** @return 틀의 종류. 틀과 틀 사이에서 끊겼으면 -1 */
        int next() throws IOException {
            int kind = in.read();
            if (kind < 0) return -1;
            in.readFully(head, 1, HEADER - 1);
            length = getInt(head, 1);
            if (length < 0 || length > MAX) throw new IOException("bad frame length " + length);
            in.readFully(body, 0, length);
            return kind;
        }
    }

    /** 이어진 바이트를 {@link #STDIN} 틀로 보낸다. 끝({@link #END})은 부르는 쪽이 보낸다 */
    static void writeBody(OutputStream out, byte[] b, int off, int len) throws IOException {
        for (int end = off + len; off < end; off += MAX) out.write(frame(STDIN, b, off, Math.min(MAX, end - off)));
    }

    static EOFException cut() { return new EOFException("connection to the guest was lost"); }
}
