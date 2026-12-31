package io.github.gjaku1031.pocketop.ninep;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/** 요청이나 답 하나의 바이트. 수는 모두 리틀 엔디언이고 글은 2바이트 길이가 앞에 붙은 UTF-8 이다 */
final class Message {
    /** 길이 4, 종류 1, 이름표 2 */
    static final int HEAD = 7;
    private static final int NAME_MAX = 255;

    /** 담는 곳. 커지기만 한다 */
    byte[] bytes = new byte[8 << 10];
    private ByteBuffer b = wrap(bytes);

    private static ByteBuffer wrap(byte[] a) { return ByteBuffer.wrap(a).order(ByteOrder.LITTLE_ENDIAN); }

    /** @param size 있어야 할 바이트 */
    void room(int size) {
        if (bytes.length >= size) return;
        bytes = java.util.Arrays.copyOf(bytes, size);
        ByteBuffer was = b;
        b = wrap(bytes);
        b.position(was.position());
    }

    // ---- 읽기. 모자라면 BufferUnderflowException ----

    /** @param size 받은 메시지의 크기. 머리 다음부터 읽게 한다 */
    void received(int size) { b.limit(size).position(HEAD); }

    int u8() { return b.get() & 0xff; }

    int u16() { return b.getShort() & 0xffff; }

    int i32() { return b.getInt(); }

    long u32() { return b.getInt() & 0xffffffffL; }

    long i64() { return b.getLong(); }

    int position() { return b.position(); }

    void skipText() { data(u16()); }

    /** @return n 바이트가 시작하는 자리. 지나간다 */
    int data(long n) {
        int at = b.position();
        if (n < 0 || n > b.remaining()) throw new BufferUnderflowException();
        b.position(at + (int) n);
        return at;
    }

    /** @return 폴더 안의 이름 하나. 다른 폴더로 갈 수 있는 것은 여기서 막는다 */
    String name() throws NineError {
        int n = u16();
        ByteBuffer raw = ByteBuffer.wrap(bytes, data(n), n);
        if (n > NAME_MAX) throw new NineError(NineError.ENAMETOOLONG);
        String s;
        try {
            // 자바의 글로 바꿨다가 되돌려도 같은 바이트여야 한다. 고쳐 읽으면 다른 파일을 만진다
            s = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(raw).toString();
        } catch (CharacterCodingException e) {
            throw new NineError(NineError.EILSEQ);
        }
        if (s.isEmpty() || s.equals(".") || s.equals("..") || s.indexOf('/') >= 0 || s.indexOf('\0') >= 0) throw new NineError(NineError.EINVAL);
        return s;
    }

    // ---- 쓰기 ----

    /** 답을 시작한다. 길이는 {@link #finish} 가 적는다 */
    Message begin(int type, int tag) {
        b.clear();
        return i32(0).u8(type).u16(tag);
    }

    /** @return 다 적은 크기 */
    int finish() {
        b.putInt(0, b.position());
        return b.position();
    }

    Message u8(int v) { b.put((byte) v); return this; }

    Message u16(int v) { b.putShort((short) v); return this; }

    Message i32(int v) { b.putInt(v); return this; }

    Message i64(long v) { b.putLong(v); return this; }

    Message text(byte[] utf8) { u16(utf8.length); b.put(utf8); return this; }

    /** 이미 적은 자리를 고친다 */
    void i32At(int at, int v) { b.putInt(at, v); }

    void u16At(int at, int v) { b.putShort(at, (short) v); }

    void to(int position) { b.position(position); }
}
