package io.github.gjaku1031.pocketop.phonefiles;

import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import android.system.StructStatVfs;
import android.system.StructTimespec;

import io.github.gjaku1031.pocketop.ninep.NineError;
import io.github.gjaku1031.pocketop.ninep.Tree;

import java.io.Closeable;
import java.io.FileDescriptor;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 폰의 폴더 하나를 {@link Tree} 로 낸다. <b>이 폴더 밖으로는 나가지 않는다.</b>
 * <p>
 * 경로를 이어 붙여 열지 않는다. 자리마다 fd 를 쥐고, 그 안의 것은 {@code /proc/self/fd/<fd>/<이름>} 으로 한 칸씩만 연다(안드로이드의 자바에는
 * {@code openat} 이 없고, 이것이 같은 일을 한다). 마지막 칸은 링크를 따라가지 않게 열고, 가운데 칸은 이미 연 fd 라서 폰의 다른 앱이 걷는 도중에 폴더를 링크로
 * 바꿔 놓아도 다른 데로 가지 않는다. 이름에 {@code /} 와 {@code ..} 이 없는 것은 {@code ninep} 이 본다.
 * <p>
 * <b>{@code Android} 폴더에서는 {@code media} 만 보인다.</b> {@code data}·{@code obb} 는 다른 앱의 것이고, 안드로이드가 막지 않는 우리 앱의 것도 우분투에 줄
 * 까닭이 없다. 막을 이름을 세지 않고 되는 이름 하나를 세는 까닭: 폰의 저장소는 대소문자를 가리지 않고 보이지 않는 글자도 넘겨서, 같은 폴더를 여러 이름으로 열 수 있다.
 */
final class PhoneDisk implements Tree {
    /** 붙잡기만 하고 내용은 열지 않는다. {@link OsConstants} 에 없다. arm64 와 x86 이 같은 값이다 */
    private static final int O_PATH = 010000000;
    /** 읽고 쓰는 것을 모아 두지 않는다. {@link OsConstants} 에 없다. arm64 의 값이고 x86 은 다르다 (이 판은 arm64 만 있다) */
    private static final int O_DIRECT = 0200000;
    /** 파일 시스템이 자리를 나눠 주는 크기 */
    private static final int BLOCK = 4096;
    private static final String ANDROID = "Android", MEDIA = "media";

    /** 폴더가 있는 자리 */
    private enum Place { TOP, ANDROID, INSIDE }

    /** 일하기 전에 부른다. 우분투가 쓰면 안 되면 던진다 */
    interface Gate {
        void check() throws IOException;
    }

    /** 닫지 않는다: 다른 스레드가 이 번호로 이름을 여는 사이 닫으면 그 번호가 다른 폴더가 된다. 막는 것은 {@link #gate} 가 한다 */
    private final Spot top;
    private final Gate gate;

    /**
     * 폴더를 연다.
     *
     * @param dir  낼 폴더의 경로
     * @param gate 일마다 묻는 문
     * @throws IOException 열 수 없다
     */
    PhoneDisk(String dir, Gate gate) throws IOException {
        this.gate = gate;
        ParcelFileDescriptor fd = hold(dir, 0);
        try {
            top = new Spot(fd, Os.fstat(fd.getFileDescriptor()), Place.TOP);
        } catch (ErrnoException e) {
            fd.close();
            throw error(e);
        }
        if (top.kind != Kind.DIR) {
            fd.close();
            throw new NineError(NineError.ENOTDIR);
        }
    }

    private static NineError error(ErrnoException e) { return new NineError(e.errno); }

    /** {@link Files} 는 오류 번호를 주지 않는다 */
    private static NineError error(IOException e) {
        return e instanceof NineError n ? n : new NineError(e instanceof AccessDeniedException ? NineError.EACCES : NineError.EIO);
    }

    /** 안드로이드의 {@link Os#open} 은 번호를 알려 주지 않는 fd 를 준다. 번호가 있어야 그 안의 이름을 열 수 있다 */
    private static ParcelFileDescriptor hold(String path, int more) throws IOException {
        FileDescriptor raw;
        try {
            raw = Os.open(path, O_PATH | OsConstants.O_CLOEXEC | more, 0);
        } catch (ErrnoException e) {
            throw error(e);
        }
        try {
            return ParcelFileDescriptor.dup(raw);
        } finally {
            shut(raw);
        }
    }

    private static void shut(FileDescriptor fd) throws NineError {
        try {
            Os.close(fd);
        } catch (ErrnoException e) {
            throw error(e);
        }
    }

    private static String at(ParcelFileDescriptor fd) { return "/proc/self/fd/" + fd.getFd(); }

    private static Kind kind(StructStat s) {
        if (OsConstants.S_ISDIR(s.st_mode)) return Kind.DIR;
        if (OsConstants.S_ISREG(s.st_mode)) return Kind.FILE;
        return OsConstants.S_ISLNK(s.st_mode) ? Kind.LINK : Kind.OTHER;
    }

    private static Time time(StructTimespec t) { return new Time(t.tv_sec, t.tv_nsec); }

    private static Attr attr(StructStat s) {
        return new Attr(kind(s), s.st_ino, s.st_nlink, s.st_size, s.st_blocks, time(s.st_atim), time(s.st_mtim), time(s.st_ctim));
    }

    @Override public Node root() throws IOException { return top.copy(); }

    @Override public Space space() throws IOException {
        gate.check();
        try {
            StructStatVfs s = Os.fstatvfs(top.fd.getFileDescriptor());
            return new Space(s.f_frsize, s.f_blocks, s.f_bfree, s.f_bavail);
        } catch (ErrnoException e) {
            throw error(e);
        }
    }

    /** 맨 위 폴더 안의 {@code Android} 인가. 이름이 아니라 같은 폴더인지로 본다 */
    private boolean isAndroid(StructStat s) throws NineError {
        StructStat a = find(at(top.fd) + "/" + ANDROID);
        return a != null && a.st_ino == s.st_ino && a.st_dev == s.st_dev;
    }

    /** @return 그 이름의 모습, 없으면 null. <b>볼 수 없는 것은 던진다</b>: 없는 것으로 치면 백업하는 프로그램이 지워진 줄 안다 */
    private static StructStat find(String path) throws NineError {
        try {
            return Os.lstat(path);
        } catch (ErrnoException e) {
            if (e.errno == OsConstants.ENOENT) return null;
            throw error(e);
        }
    }

    /** 붙잡은 자리 하나 */
    private final class Spot implements Node {
        private final ParcelFileDescriptor fd;
        private final Kind kind;
        private final long dev;
        private final Place place;

        Spot(ParcelFileDescriptor fd, StructStat s, Place place) {
            this.fd = fd;
            this.kind = PhoneDisk.kind(s);
            this.dev = s.st_dev;
            this.place = place;
        }

        private Spot(ParcelFileDescriptor fd, Spot like) {
            this.fd = fd;
            this.kind = like.kind;
            this.dev = like.dev;
            this.place = like.place;
        }

        private String in(String name) { return at(fd) + "/" + name; }

        /** 고칠 수 있는 이름인지 본다 */
        private void checkChange(String name) throws IOException {
            gate.check();
            if (kind != Kind.DIR) throw new NineError(NineError.ENOTDIR);
            if (place == Place.ANDROID) throw new NineError(NineError.EACCES);
            if (place != Place.TOP) return;
            if (name.equalsIgnoreCase(ANDROID)) throw new NineError(NineError.EACCES);
            StructStat now = find(in(name));
            if (now != null && isAndroid(now)) throw new NineError(NineError.EACCES);
        }

        @Override public Kind kind() { return kind; }

        @Override public Attr attr() throws IOException {
            gate.check();
            try {
                return PhoneDisk.attr(Os.fstat(fd.getFileDescriptor()));
            } catch (ErrnoException e) {
                throw error(e);
            }
        }

        @Override public Node copy() throws IOException { return new Spot(fd.dup(), this); }

        @Override public Node child(String name) throws IOException {
            gate.check();
            if (place == Place.ANDROID && !name.equals(MEDIA)) throw new NineError(NineError.EACCES);
            ParcelFileDescriptor got = hold(in(name), OsConstants.O_NOFOLLOW);
            try {
                StructStat s = Os.fstat(got.getFileDescriptor());
                // 다른 파일 시스템이 얹힌 자리는 폰의 저장소가 아니다 (안드로이드는 Android/data 를 그렇게 얹는다)
                if (s.st_dev != dev) throw new NineError(NineError.EACCES);
                Spot spot = new Spot(got, s, place == Place.TOP && isAndroid(s) ? Place.ANDROID : Place.INSIDE);
                got = null;
                return spot;
            } catch (ErrnoException e) {
                throw error(e);
            } finally {
                if (got != null) got.close();
            }
        }

        @Override public Attr look(String name) throws IOException {
            gate.check();
            StructStat s = find(in(name));
            return s == null ? null : PhoneDisk.attr(s);
        }

        @Override public void enter() throws IOException {
            gate.check();
            shut(openAt(at(fd), OsConstants.O_RDONLY));
        }

        @Override public List<String> names(int most) throws IOException {
            gate.check();
            List<String> names = new ArrayList<>();
            try (DirectoryStream<Path> all = Files.newDirectoryStream(Paths.get(at(fd)))) {
                for (Path p : all) {
                    String name = p.getFileName().toString();
                    if (place == Place.ANDROID && !name.equals(MEDIA)) continue;
                    if (names.size() >= most) throw new NineError(NineError.ENOMEM);
                    names.add(name);
                }
            } catch (DirectoryIteratorException e) {
                throw error(e.getCause());
            } catch (IOException e) {
                throw error(e);
            }
            return names;
        }

        @Override public Open open(boolean read, boolean write, boolean truncate) throws IOException {
            gate.check();
            // 커널이 이 이름을 우리가 쥔 바로 그 파일로 잇는다. 종류는 쥘 때 보았고 바뀌지 않는다
            return new Opened(openAt(at(fd), mode(read, write) | (truncate ? OsConstants.O_TRUNC : 0)));
        }

        @Override public Made create(String name, boolean read, boolean write, boolean truncate, boolean exclusive) throws IOException {
            checkChange(name);
            FileDescriptor made = openAt(in(name), mode(read, write) | OsConstants.O_CREAT | OsConstants.O_NOFOLLOW | OsConstants.O_NONBLOCK
                    | (truncate ? OsConstants.O_TRUNC : 0) | (exclusive ? OsConstants.O_EXCL : 0));
            boolean kept = false;
            try {
                StructStat s = Os.fstat(made);
                if (PhoneDisk.kind(s) != Kind.FILE || s.st_dev != dev) throw new NineError(NineError.EACCES);
                Made m = new Made(new Spot(ParcelFileDescriptor.dup(made), s, Place.INSIDE), new Opened(made));
                kept = true;
                return m;
            } catch (ErrnoException e) {
                throw error(e);
            } finally {
                if (!kept) shut(made);
            }
        }

        @Override public void mkdir(String name) throws IOException {
            checkChange(name);
            try {
                Os.mkdir(in(name), 0770);
            } catch (ErrnoException e) {
                throw error(e);
            }
        }

        @Override public void remove(String name, boolean dir) throws IOException {
            checkChange(name);
            try {
                if (OsConstants.S_ISDIR(Os.lstat(in(name)).st_mode) != dir) throw new NineError(dir ? NineError.ENOTDIR : NineError.EISDIR);
                Os.remove(in(name));
            } catch (ErrnoException e) {
                throw error(e);
            }
        }

        @Override public void rename(String name, Node to, String then) throws IOException {
            if (!(to instanceof Spot there)) {
                PhoneFolder.move(this, name, to, then);
                return;
            }
            checkChange(name);
            there.checkChange(then);
            try {
                Os.rename(in(name), there.in(then));
            } catch (ErrnoException e) {
                throw error(e);
            }
        }

        @Override public void resize(long size) throws IOException {
            gate.check();
            if (kind != Kind.FILE) throw new NineError(NineError.EINVAL);
            try (Opened o = new Opened(openAt(at(fd), OsConstants.O_WRONLY))) {
                o.resize(size);
            }
        }

        @Override public void touch(Time atime, Time mtime) throws IOException {
            gate.check();
            if (kind == Kind.LINK || kind == Kind.OTHER) throw new NineError(NineError.EOPNOTSUPP);
            try {
                Files.getFileAttributeView(Paths.get(at(fd)), BasicFileAttributeView.class).setTimes(fileTime(mtime), fileTime(atime), null);
            } catch (IOException e) {
                throw error(e);
            }
        }

        @Override public String target() throws IOException {
            gate.check();
            if (kind != Kind.LINK) throw new NineError(NineError.EINVAL);
            // 빈 이름으로 링크 자신을 읽는 길이 안드로이드의 자바에 없다. 폰의 저장소에는 링크를 만들 수 없어 볼 일도 없다
            throw new NineError(NineError.EACCES);
        }

        @Override public void sync() throws IOException {
            gate.check();
            FileDescriptor d = openAt(at(fd), OsConstants.O_RDONLY);
            try {
                Os.fsync(d);
            } catch (ErrnoException e) {
                // 폴더를 적는 길이 없는 파일 시스템이다
                if (e.errno != OsConstants.EINVAL && e.errno != OsConstants.ENOSYS) throw error(e);
            } finally {
                shut(d);
            }
        }

        @Override public void close() throws IOException { fd.close(); }
    }

    private static int mode(boolean read, boolean write) {
        return !write ? OsConstants.O_RDONLY : read ? OsConstants.O_RDWR : OsConstants.O_WRONLY;
    }

    private static FileTime fileTime(Time t) {
        return t == null ? null : FileTime.from(java.time.Instant.ofEpochSecond(t.sec(), t.nsec()));
    }

    /** 쓴 것을 저장소로 바로 보내는 길: 아직 안 썼다, {@link #O_DIRECT}, 쓸 때마다 비우기 */
    private enum Way { UNSET, DIRECT, FLUSH }

    private static FileDescriptor openAt(String path, int flags) throws NineError {
        try {
            return Os.open(path, flags | OsConstants.O_CLOEXEC, 0660);
        } catch (ErrnoException e) {
            throw error(e);
        }
    }

    /**
     * 연 파일. <b>쓴 것은 답하기 전에 저장소로 보낸다.</b> 안드로이드의 저장소(FUSE)는 쓴 것을 모아 두었다가 닫을 때에야 자리가 없다고 말하는데, 리눅스의 9P 는
     * 닫을 때의 오류를 프로그램에 전하지 않는다. 그러면 {@code cp} 가 된 것으로 끝나고 {@code mv} 는 원본을 지운다.
     * <p>
     * 처음 쓸 때 {@link #O_DIRECT} 를 켠다. 열 때 주지 않는 까닭: 받지 않는 파일 시스템에서는 빈 파일을 만들어 놓고 실패하고, 안드로이드가 밑의 파일까지 그렇게 열어
     * 크기가 맞지 않는 쓰기를 거절할 수 있다. 켤 수 없거나 거절하면 {@link #BLOCK} 씩 쓰고 그때마다 fd 를 하나 더 만들어 닫는다: 모아 둔 것이 저장소로 가고 그 오류가 돌아온다.
     * 한 칸씩인 까닭: 모아 둔 것을 보낼 때 앞부분만 들어가면 FUSE 의 커널은 그것을 된 것으로 친다. 한 칸은 다 들어가거나 하나도 안 들어간다.
     */
    private final class Opened implements Open, Closeable {
        private final FileDescriptor fd;
        private volatile Way way = Way.UNSET;

        Opened(FileDescriptor fd) { this.fd = fd; }

        @Override public int read(byte[] b, int off, int len, long at) throws IOException {
            gate.check();
            int got = 0;
            try {
                while (got < len) {
                    int n;
                    try {
                        n = Os.pread(fd, b, off + got, len - got, at + got);
                    } catch (ErrnoException e) {
                        if (!refusedDirect(e)) throw e;
                        continue;
                    }
                    if (n == 0) break;
                    got += n;
                }
            } catch (ErrnoException e) {
                if (got == 0) throw error(e);
            }
            return got;
        }

        @Override public int write(byte[] b, int off, int len, long at) throws IOException {
            gate.check();
            if (way == Way.UNSET) way = direct(true) ? Way.DIRECT : Way.FLUSH;
            int put = 0;
            boolean blocks = false;
            while (put < len) {
                try {
                    int n = Os.pwrite(fd, b, off + put, blocks || way == Way.FLUSH ? Math.min(len - put, BLOCK - (int) ((at + put) % BLOCK)) : len - put, at + put);
                    if (way == Way.FLUSH) flush();
                    put += n;
                } catch (ErrnoException e) {
                    if (refusedDirect(e)) continue;
                    if (e.errno == OsConstants.EIO && way == Way.DIRECT && !blocks) {
                        // 앞부분만 들어갔을 때도 커널은 5 라고만 한다. 한 칸씩 다시 쓰면 들어갈 만큼 들어가고 진짜 까닭(대개 자리 없음)이 나온다
                        blocks = true;
                        continue;
                    }
                    if (put == 0) throw error(e);
                    break;   // 들어간 만큼만 답한다. 우분투가 나머지를 다시 보내면 그때 까닭을 듣는다
                }
            }
            return put;
        }

        private boolean direct(boolean on) {
            try {
                int now = Os.fcntlInt(fd, OsConstants.F_GETFL, 0);
                Os.fcntlInt(fd, OsConstants.F_SETFL, on ? now | O_DIRECT : now & ~O_DIRECT);
                return true;
            } catch (ErrnoException e) {
                return false;
            }
        }

        /** @return 곧바로 쓰고 읽기를 파일 시스템이 거절한 것이라 다른 길로 바꿨는지 */
        private boolean refusedDirect(ErrnoException e) {
            if (e.errno != OsConstants.EINVAL || way != Way.DIRECT || !direct(false)) return false;
            way = Way.FLUSH;
            return true;
        }

        private void flush() throws ErrnoException { Os.close(Os.dup(fd)); }

        @Override public Attr attr() throws IOException {
            gate.check();
            try {
                return PhoneDisk.attr(Os.fstat(fd));
            } catch (ErrnoException e) {
                throw error(e);
            }
        }

        @Override public void resize(long size) throws IOException {
            gate.check();
            try {
                Os.ftruncate(fd, size);
            } catch (ErrnoException e) {
                throw error(e);
            }
        }

        @Override public void sync(boolean dataOnly) throws IOException {
            gate.check();
            try {
                if (dataOnly) Os.fdatasync(fd);
                else Os.fsync(fd);
            } catch (ErrnoException e) {
                throw error(e);
            }
        }

        @Override public void close() throws IOException { shut(fd); }
    }
}
