package io.github.gjaku1031.pocketop.relay;

import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;

import java.io.FileDescriptor;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;

/**
 * {@code VirtualMachine.connectVsock} 이 준 소켓의 연결. 앱에는 이 소켓의 읽기·쓰기·옵션 읽기만 허락돼(sepolicy {@code virtualizationservice_use})
 * {@code shutdown} 으로 막힌 읽기를 깨울 수 없다. 그래서 읽고 쓰기 전에 늘 poll 로 기다리고, 닫을 때는 깨우는 파이프로 알린다.
 */
public final class FdLink implements RelayLink {
    private final ParcelFileDescriptor socket;
    /** 닫을 때 쓰는 쪽을 닫는다: 읽는 쪽이 POLLHUP 으로 깬다 */
    private final FileDescriptor[] wake;
    private final In in = new In();
    private final Out out = new Out();
    /** 지금 fd 를 쓰는 스레드의 수. 0 이 된 뒤에 닫아야 다시 쓰인 번호를 건드리지 않는다 */
    private int users;
    private boolean closed;
    private volatile int readTimeoutMs = -1;

    /**
     * 소켓을 넘겨받는다.
     *
     * @param socket 붙은 소켓. 이 연결을 닫을 때 같이 닫는다
     * @throws IOException 깨우는 파이프를 만들지 못함 (소켓은 닫는다)
     */
    public FdLink(ParcelFileDescriptor socket) throws IOException {
        this.socket = socket;
        try {
            // 막히지 않게 두어야 쓰기가 poll 뒤에 다시 막히지 않는다
            Os.fcntlInt(socket.getFileDescriptor(), OsConstants.F_SETFL, OsConstants.O_NONBLOCK);
            wake = Os.pipe();
        } catch (ErrnoException e) {
            socket.close();
            throw new IOException(e);
        }
    }

    /**
     * 소켓. 네이티브나 다른 프로세스에 넘길 때 쓴다. 막히지 않는 꼴(O_NONBLOCK)이다.
     *
     * @return 이 연결이 쥔 소켓. 닫지 말고 {@code dup} 해서 쓴다
     */
    public ParcelFileDescriptor socket() { return socket; }

    @Override public InputStream input() { return in; }

    @Override public OutputStream output() { return out; }

    @Override public void readTimeout(int ms) { readTimeoutMs = ms > 0 ? ms : -1; }

    @Override public void close() {
        synchronized (this) {
            if (closed) return;
            closed = true;
        }
        closeQuietly(wake[1]);
        release(false);
    }

    private synchronized void enter() throws IOException {
        if (closed) throw new IOException("connection closed");
        users++;
    }

    private void release(boolean used) {
        synchronized (this) {
            if (used) users--;
            if (!closed || users > 0) return;
            users = Integer.MAX_VALUE;   // 한 번만 닫는다. 닫힌 뒤에는 enter 가 막는다
        }
        closeQuietly(wake[0]);
        try {
            socket.close();
        } catch (IOException ignored) {
            // 닫기 실패로 바뀌는 것이 없다
        }
    }

    private static void closeQuietly(FileDescriptor fd) {
        try {
            Os.close(fd);
        } catch (ErrnoException ignored) {
            // 닫기 실패로 바뀌는 것이 없다
        }
    }

    /** 소켓이 읽히거나 쓰일 때까지 기다린다. 닫히면 던진다 */
    private void await(int events, int timeoutMs) throws ErrnoException, IOException {
        StructPollfd s = new StructPollfd();
        s.fd = socket.getFileDescriptor();
        s.events = (short) events;
        StructPollfd w = new StructPollfd();
        w.fd = wake[0];
        w.events = (short) OsConstants.POLLIN;
        if (Os.poll(new StructPollfd[] {s, w}, timeoutMs) == 0) throw new SocketTimeoutException();
        if (w.revents != 0) throw new IOException("connection closed");
    }

    private static boolean again(ErrnoException e) { return e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EINTR; }

    private final class In extends InputStream {
        @Override public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 255;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            enter();
            try {
                while (true) {
                    try {
                        await(OsConstants.POLLIN, readTimeoutMs);
                        int n = Os.read(socket.getFileDescriptor(), b, off, len);
                        return n == 0 ? -1 : n;
                    } catch (ErrnoException e) {
                        if (!again(e)) throw new IOException(e);
                    }
                }
            } finally {
                release(true);
            }
        }

        @Override public void close() { FdLink.this.close(); }
    }

    private final class Out extends OutputStream {
        @Override public void write(int b) throws IOException { write(new byte[] {(byte) b}, 0, 1); }

        @Override public void write(byte[] b, int off, int len) throws IOException {
            enter();
            try {
                while (len > 0) {
                    try {
                        await(OsConstants.POLLOUT, -1);
                        int n = Os.write(socket.getFileDescriptor(), b, off, len);
                        off += n;
                        len -= n;
                    } catch (ErrnoException e) {
                        if (!again(e)) throw new IOException(e);
                    }
                }
            } finally {
                release(true);
            }
        }

        @Override public void close() { FdLink.this.close(); }
    }
}
