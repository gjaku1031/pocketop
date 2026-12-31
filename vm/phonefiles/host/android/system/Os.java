package android.system;

import java.io.FileDescriptor;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;

/**
 * 안드로이드의 {@code android.system.Os} 를 이 기계의 libc 로 잇는다. 폰 없이 앱의 진짜 코드를 진짜 파일과 소켓으로 돌리려고 쓴다.
 * 그 코드가 부르는 것만 있다.
 */
public final class Os {
    private static final Linker LINKER = Linker.nativeLinker();
    private static final Linker.Option ERRNO = Linker.Option.captureCallState("errno");
    private static final VarHandle ERRNO_AT = Linker.Option.captureStateLayout().varHandle(MemoryLayout.PathElement.groupElement("errno"));
    private static final int PATH = 4 << 10, SCRATCH = 1 << 20;
    /** 스레드마다: errno, 경로 둘, 내용이 오가는 자리 */
    private static final ThreadLocal<MemorySegment[]> LOCAL = ThreadLocal.withInitial(() -> {
        Arena a = Arena.ofAuto();
        return new MemorySegment[] {a.allocate(Linker.Option.captureStateLayout()), a.allocate(PATH), a.allocate(PATH), a.allocate(SCRATCH, 16)};
    });
    private static final ValueLayout.OfInt I = ValueLayout.JAVA_INT;
    private static final ValueLayout.OfLong L = ValueLayout.JAVA_LONG;
    private static final MemoryLayout P = ValueLayout.ADDRESS;

    private static final MethodHandle OPEN = variadic("open", 2, I, P, I, I), FCNTL = variadic("fcntl", 2, I, I, I, I),
            CLOSE = of("close", I, I), FSTAT = of("fstat", I, I, P), LSTAT = of("lstat", I, P, P), FSTATVFS = of("fstatvfs", I, I, P),
            READ = of("read", L, I, P, L), WRITE = of("write", L, I, P, L), PREAD = of("pread", L, I, P, L, L), PWRITE = of("pwrite", L, I, P, L, L),
            FTRUNCATE = of("ftruncate", I, I, L), FSYNC = of("fsync", I, I), FDATASYNC = of("fdatasync", I, I),
            MKDIR = of("mkdir", I, P, I), REMOVE = of("remove", I, P), RENAME = of("rename", I, P, P), POLL = of("poll", I, P, L, I), PIPE = of("pipe2", I, P, I);
    private static final int O_DIRECT = 0200000;
    /** 'refused': 곧바로 쓰기를 켤 수 없는 저장소 노릇. 'later': 켜지지만 쓸 때 거절하는 것 노릇 */
    private static final String DIRECT = System.getProperty("host.direct", "");
    private static final Constructor<FileDescriptor> NEW_FD;
    private static final Field FD;

    static {
        try {
            NEW_FD = FileDescriptor.class.getDeclaredConstructor(int.class);
            NEW_FD.setAccessible(true);
            FD = FileDescriptor.class.getDeclaredField("fd");
            FD.setAccessible(true);
        } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
    }

    private Os() { }

    private static MethodHandle of(String name, MemoryLayout returns, MemoryLayout... args) {
        return LINKER.downcallHandle(LINKER.defaultLookup().find(name).orElseThrow(), FunctionDescriptor.of(returns, args), ERRNO);
    }

    private static MethodHandle variadic(String name, int fixed, MemoryLayout returns, MemoryLayout... args) {
        return LINKER.downcallHandle(LINKER.defaultLookup().find(name).orElseThrow(), FunctionDescriptor.of(returns, args), ERRNO,
                Linker.Option.firstVariadicArg(fixed));
    }

    /** 번호로 만든다. 껍데기끼리 쓴다 */
    public static FileDescriptor wrap(int fd) {
        try {
            return NEW_FD.newInstance(fd);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    /** 번호를 꺼낸다. 껍데기끼리 쓴다 */
    public static int number(FileDescriptor fd) {
        try {
            return FD.getInt(fd);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    private static MemorySegment errno() { return LOCAL.get()[0]; }

    private static MemorySegment path(int i, String s) {
        MemorySegment m = LOCAL.get()[i];
        m.setString(0, s);
        return m;
    }

    private static MemorySegment scratch() { return LOCAL.get()[3]; }

    private static long check(String what, long r) throws ErrnoException {
        if (r >= 0) return r;
        throw new ErrnoException(what, (int) ERRNO_AT.get(errno(), 0L));
    }

    private static RuntimeException broken(Throwable t) { return t instanceof RuntimeException r ? r : new IllegalStateException(t); }

    public static FileDescriptor open(String path, int flags, int mode) throws ErrnoException {
        int r;
        try { r = (int) OPEN.invokeExact(errno(), path(1, path), flags, mode); } catch (Throwable t) { throw broken(t); }
        return wrap((int) check("open", r));
    }

    public static int fcntlInt(FileDescriptor fd, int cmd, int arg) throws ErrnoException {
        if (DIRECT.equals("refused") && cmd == OsConstants.F_SETFL && (arg & O_DIRECT) != 0) throw new ErrnoException("fcntl", OsConstants.EINVAL);
        int r;
        try { r = (int) FCNTL.invokeExact(errno(), number(fd), cmd, arg); } catch (Throwable t) { throw broken(t); }
        return (int) check("fcntl", r);
    }

    /** 닫은 것을 또 닫으면 던진다: 진짜는 그 번호를 받은 다른 파일을 닫는다 */
    public static void close(FileDescriptor fd) throws ErrnoException {
        int n;
        synchronized (fd) {
            n = number(fd);
            if (n < 0) throw new IllegalStateException("두 번 닫았다");
            try { FD.setInt(fd, -1); } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        }
        int r;
        try { r = (int) CLOSE.invokeExact(errno(), n); } catch (Throwable t) { throw broken(t); }
        check("close", r);
    }

    public static StructStat fstat(FileDescriptor fd) throws ErrnoException {
        int r;
        try { r = (int) FSTAT.invokeExact(errno(), number(fd), scratch()); } catch (Throwable t) { throw broken(t); }
        check("fstat", r);
        return new StructStat(scratch());
    }

    public static StructStat lstat(String path) throws ErrnoException {
        int r;
        try { r = (int) LSTAT.invokeExact(errno(), path(1, path), scratch()); } catch (Throwable t) { throw broken(t); }
        check("lstat", r);
        return new StructStat(scratch());
    }

    public static StructStatVfs fstatvfs(FileDescriptor fd) throws ErrnoException {
        int r;
        try { r = (int) FSTATVFS.invokeExact(errno(), number(fd), scratch()); } catch (Throwable t) { throw broken(t); }
        check("fstatvfs", r);
        return new StructStatVfs(scratch());
    }

    private static int in(MethodHandle h, FileDescriptor fd, byte[] b, int off, int len, long at) throws ErrnoException {
        len = Math.min(len, SCRATCH);
        MemorySegment m = scratch();
        long r;
        try {
            r = at < 0 ? (long) h.invokeExact(errno(), number(fd), m, (long) len) : (long) h.invokeExact(errno(), number(fd), m, (long) len, at);
        } catch (Throwable t) { throw broken(t); }
        check("read", r);
        MemorySegment.copy(m, ValueLayout.JAVA_BYTE, 0, b, off, (int) r);
        return (int) r;
    }

    private static int out(MethodHandle h, FileDescriptor fd, byte[] b, int off, int len, long at) throws ErrnoException {
        len = Math.min(len, SCRATCH);
        MemorySegment m = scratch();
        MemorySegment.copy(b, off, m, ValueLayout.JAVA_BYTE, 0, len);
        long r;
        try {
            r = at < 0 ? (long) h.invokeExact(errno(), number(fd), m, (long) len) : (long) h.invokeExact(errno(), number(fd), m, (long) len, at);
        } catch (Throwable t) { throw broken(t); }
        return (int) check("write", r);
    }

    public static int read(FileDescriptor fd, byte[] b, int off, int len) throws ErrnoException { return in(READ, fd, b, off, len, -1); }
    public static int write(FileDescriptor fd, byte[] b, int off, int len) throws ErrnoException { return out(WRITE, fd, b, off, len, -1); }
    public static int pread(FileDescriptor fd, byte[] b, int off, int len, long at) throws ErrnoException { return in(PREAD, fd, b, off, len, at); }
    public static int pwrite(FileDescriptor fd, byte[] b, int off, int len, long at) throws ErrnoException {
        if (DIRECT.equals("later") && (fcntlInt(fd, OsConstants.F_GETFL, 0) & O_DIRECT) != 0) throw new ErrnoException("write", OsConstants.EINVAL);
        return out(PWRITE, fd, b, off, len, at);
    }

    public static FileDescriptor dup(FileDescriptor fd) throws ErrnoException { return wrap(fcntlInt(fd, 0, 0)); }

    public static void ftruncate(FileDescriptor fd, long size) throws ErrnoException {
        int r;
        try { r = (int) FTRUNCATE.invokeExact(errno(), number(fd), size); } catch (Throwable t) { throw broken(t); }
        check("ftruncate", r);
    }

    public static void fsync(FileDescriptor fd) throws ErrnoException {
        int r;
        try { r = (int) FSYNC.invokeExact(errno(), number(fd)); } catch (Throwable t) { throw broken(t); }
        check("fsync", r);
    }

    public static void fdatasync(FileDescriptor fd) throws ErrnoException {
        int r;
        try { r = (int) FDATASYNC.invokeExact(errno(), number(fd)); } catch (Throwable t) { throw broken(t); }
        check("fdatasync", r);
    }

    public static void mkdir(String path, int mode) throws ErrnoException {
        int r;
        try { r = (int) MKDIR.invokeExact(errno(), path(1, path), mode); } catch (Throwable t) { throw broken(t); }
        check("mkdir", r);
    }

    public static void remove(String path) throws ErrnoException {
        int r;
        try { r = (int) REMOVE.invokeExact(errno(), path(1, path)); } catch (Throwable t) { throw broken(t); }
        check("remove", r);
    }

    public static void rename(String from, String to) throws ErrnoException {
        int r;
        try { r = (int) RENAME.invokeExact(errno(), path(1, from), path(2, to)); } catch (Throwable t) { throw broken(t); }
        check("rename", r);
    }

    public static FileDescriptor[] pipe() throws ErrnoException {
        int r;
        try { r = (int) PIPE.invokeExact(errno(), scratch(), OsConstants.O_CLOEXEC); } catch (Throwable t) { throw broken(t); }
        check("pipe", r);
        return new FileDescriptor[] {wrap(scratch().get(I, 0)), wrap(scratch().get(I, 4))};
    }

    public static int poll(StructPollfd[] fds, int timeoutMs) throws ErrnoException {
        MemorySegment m = scratch();
        for (int i = 0; i < fds.length; i++) {
            m.set(I, i * 8L, number(fds[i].fd));
            m.set(ValueLayout.JAVA_SHORT, i * 8L + 4, fds[i].events);
            m.set(ValueLayout.JAVA_SHORT, i * 8L + 6, (short) 0);
        }
        int r;
        try { r = (int) POLL.invokeExact(errno(), m, (long) fds.length, timeoutMs); } catch (Throwable t) { throw broken(t); }
        check("poll", r);
        for (int i = 0; i < fds.length; i++) fds[i].revents = m.get(ValueLayout.JAVA_SHORT, i * 8L + 6);
        return r;
    }
}
