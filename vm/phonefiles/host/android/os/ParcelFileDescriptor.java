package android.os;

import android.system.ErrnoException;
import android.system.Os;

import java.io.Closeable;
import java.io.FileDescriptor;
import java.io.IOException;

/** 안드로이드의 것 가운데 앱의 코드가 부르는 것만 */
public final class ParcelFileDescriptor implements Closeable {
    private static final int F_DUPFD_CLOEXEC = 1030;
    private final FileDescriptor fd;
    private boolean closed;

    private ParcelFileDescriptor(FileDescriptor fd) { this.fd = fd; }

    public static ParcelFileDescriptor adoptFd(int fd) { return new ParcelFileDescriptor(Os.wrap(fd)); }

    public static ParcelFileDescriptor dup(FileDescriptor fd) throws IOException {
        try {
            return adoptFd(Os.fcntlInt(fd, F_DUPFD_CLOEXEC, 0));
        } catch (ErrnoException e) {
            throw new IOException(e);
        }
    }

    public ParcelFileDescriptor dup() throws IOException { return dup(fd); }

    public FileDescriptor getFileDescriptor() { return fd; }

    public int getFd() {
        if (closed) throw new IllegalStateException("Already closed");
        return Os.number(fd);
    }

    @Override public synchronized void close() throws IOException {
        if (closed) return;
        closed = true;
        try {
            Os.close(fd);
        } catch (ErrnoException e) {
            throw new IOException(e);
        }
    }
}
