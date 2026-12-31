package io.github.gjaku1031.pocketop.relay;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;

/** 읽는 스레드가 받은 출력을 쓰는 쪽이 가져갈 때까지 쥔다. 파이프처럼 가득 차면 넣는 쪽이 기다린다. */
final class ByteQueue extends InputStream {
    /** 리눅스의 파이프(64KB)보다 크게: 표준 오류를 읽지 않는 코드가 표준 출력까지 멎게 하는 일이 파이프보다 잦지 않도록 */
    private static final int CAPACITY = 256 << 10;

    private final ArrayDeque<byte[]> chunks = new ArrayDeque<>();
    private int held;
    private int offset;   // 맨 앞 조각에서 이미 읽은 만큼
    private boolean ended;
    private IOException broken;
    private boolean closed;
    private boolean spilling;

    /** 이제부터는 가득 차도 기다리지 않고 버린다. 끝내기로 한 프로그램의 남은 출력이 끝 코드를 막지 않게 */
    synchronized void spill() {
        spilling = true;
        notifyAll();
    }

    /** 조각을 넣는다. 자리가 날 때까지 기다린다. 읽는 쪽이 닫았거나 {@link #spill} 뒤에 자리가 없으면 버린다 */
    synchronized void put(byte[] b, int len) {
        boolean interrupted = false;
        while (held > 0 && held + len > CAPACITY && !closed && !spilling) {
            try { wait(); } catch (InterruptedException e) { interrupted = true; }
        }
        if (interrupted) Thread.currentThread().interrupt();
        if (closed || len == 0 || held > 0 && held + len > CAPACITY) return;
        chunks.add(java.util.Arrays.copyOf(b, len));
        held += len;
        notifyAll();
    }

    /**
     * 더 올 것이 없다. 쥔 것은 마저 읽힌다.
     *
     * @param cause 가운데에 끊겼으면 그 까닭 (다 읽은 뒤 던진다), 제대로 끝났으면 null
     */
    synchronized void end(IOException cause) {
        ended = true;
        broken = cause;
        notifyAll();
    }

    @Override public int read() throws IOException {
        byte[] one = new byte[1];
        return read(one, 0, 1) < 0 ? -1 : one[0] & 255;
    }

    @Override public synchronized int read(byte[] to, int off, int len) throws IOException {
        java.util.Objects.checkFromIndexSize(off, len, to.length);
        if (len == 0) return 0;
        while (held == 0 && !ended && !closed) {
            try {
                wait();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new java.io.InterruptedIOException();
            }
        }
        if (closed) throw new IOException("stream closed");
        if (held == 0) {
            if (broken != null) throw new IOException(broken.getMessage(), broken);
            return -1;
        }
        byte[] first = chunks.element();
        int n = Math.min(len, first.length - offset);
        System.arraycopy(first, offset, to, off, n);
        offset += n;
        held -= n;
        if (offset == first.length) {
            chunks.remove();
            offset = 0;
        }
        notifyAll();
        return n;
    }

    @Override public synchronized int available() { return closed ? 0 : held; }

    @Override public synchronized void close() {
        closed = true;
        chunks.clear();
        held = offset = 0;
        notifyAll();
    }
}
