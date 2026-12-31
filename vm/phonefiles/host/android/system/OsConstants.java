package android.system;

/** arm64 리눅스의 값. O_DIRECTORY 와 O_NOFOLLOW 는 x86 과 다르다 */
public final class OsConstants {
    public static final int O_RDONLY = 0, O_WRONLY = 1, O_RDWR = 2, O_CREAT = 0100, O_EXCL = 0200, O_TRUNC = 01000, O_NONBLOCK = 04000,
            O_NOFOLLOW = 0100000, O_CLOEXEC = 02000000;
    public static final int EINTR = 4, EAGAIN = 11, ENOENT = 2, EIO = 5, EINVAL = 22, ENOSYS = 38;
    public static final int F_GETFL = 3, F_SETFL = 4, POLLIN = 1, POLLOUT = 4;

    private OsConstants() { }

    public static boolean S_ISDIR(int mode) { return (mode & 0170000) == 0040000; }
    public static boolean S_ISREG(int mode) { return (mode & 0170000) == 0100000; }
    public static boolean S_ISLNK(int mode) { return (mode & 0170000) == 0120000; }
}
