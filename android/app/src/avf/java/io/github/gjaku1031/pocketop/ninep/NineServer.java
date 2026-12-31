package io.github.gjaku1031.pocketop.ninep;

import io.github.gjaku1031.pocketop.ninep.Tree.Attr;
import io.github.gjaku1031.pocketop.ninep.Tree.Kind;
import io.github.gjaku1031.pocketop.ninep.Tree.Node;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.BufferUnderflowException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * 연결 하나의 9P 서버 (9P2000.L). 상대는 우분투의 커널이지만 우분투의 root 가 무엇이든 보낼 수 있으므로 믿지 않는다.
 * <p>
 * <b>스레드</b>: 여럿이 차례로 요청 하나를 읽고, 읽은 스레드가 그대로 처리해 답한다. 읽는 스레드를 따로 두면 요청마다 스레드를 한 번 더 깨워야 해서
 * 작은 파일이 많은 폴더가 그만큼 느려진다. 동시에 도는 요청의 수와 거기 드는 메모리는 스레드의 수로 정해진다.
 * <p>
 * <b>한도</b>: 메시지 {@link #MAX_MESSAGE}, 붙잡은 자리 {@link #MAX_FIDS}, 읽는 중인 폴더의 이름 {@link #MAX_NAMES}. 넘으면 그 요청만 실패한다.
 * 꼴이 틀린 요청도 그 요청만 실패하고, 어디까지가 한 요청인지 알 수 없게 되면 연결을 끊는다.
 */
public final class NineServer {
    /** 메시지 하나의 한도 (바이트). 상대가 더 크게 부르면 이것으로 답한다 */
    public static final int MAX_MESSAGE = (512 << 10) + 24;
    /** 상대가 한 번에 붙잡을 수 있는 자리 */
    static final int MAX_FIDS = 4096;
    /** 읽는 중인 폴더들의 이름을 모두 더한 수 */
    static final int MAX_NAMES = 200_000;
    private static final int THREADS = 6;
    private static final int MIN_MESSAGE = 4096;
    /** 읽기·쓰기 메시지에서 내용이 아닌 바이트 (리눅스의 P9_IOHDRSZ) */
    private static final int IO_HEAD = 24;
    private static final int MAX_WALK = 16;
    /** 우분투의 첫 사용자. 폰의 저장소에는 주인이 없어 모두 이 사용자의 것으로 보인다 */
    private static final int OWNER = 1000;

    // 요청의 종류. 답은 하나 큰 수다
    private static final int LERROR = 6, STATFS = 8, LOPEN = 12, LCREATE = 14, SYMLINK = 16, MKNOD = 18, READLINK = 22, GETATTR = 24, SETATTR = 26,
            READDIR = 40, FSYNC = 50, LOCK = 52, GETLOCK = 54, LINK = 70, MKDIR = 72, RENAMEAT = 74, UNLINKAT = 76,
            VERSION = 100, ATTACH = 104, FLUSH = 108, WALK = 110, READ = 116, WRITE = 118, CLUNK = 120, REMOVE = 122;
    private static final int NO_TAG = 0xffff;
    /** 리눅스의 열기 표시. 이 넷은 아키텍처와 상관없이 같다 */
    private static final int O_ACCMODE = 3, O_WRONLY = 1, O_RDWR = 2, O_EXCL = 0200, O_TRUNC = 01000;
    /** 규약의 O_DSYNC 와 O_SYNC. 리눅스의 O_SYNC 는 O_DSYNC 의 자리를 품고 있어, 어느 쪽으로 열어도 둘 다 온다 */
    private static final int SYNCS = 010000 | 04000000;
    private static final int AT_REMOVEDIR = 0x200;
    private static final int S_IFLNK = 0120000, S_IFREG = 0100000, S_IFDIR = 0040000, S_IFIFO = 0010000;
    private static final int SET_SIZE = 8, SET_ATIME = 0x10, SET_MTIME = 0x20, SET_ATIME_TO = 0x80, SET_MTIME_TO = 0x100;
    private static final long STATS_BASIC = 0x7ff;
    private static final int F_UNLCK = 2;

    private final Tree tree;
    private final InputStream in;
    private final OutputStream out;
    private final BiConsumer<String, Exception> log;

    /** 읽는 차례. 잠근 스레드가 다음 요청을 읽는다 */
    private final Object reading = new Object();
    /** 아래 칸들과 {@link Fid} 의 칸들을 지킨다. 쥔 채 저장소를 만지거나 바이트를 보내지 않는다 */
    private final Object state = new Object();
    private final Map<Integer, Fid> fids = new HashMap<>();
    /** 답하지 않은 요청들: 이름표 → 온 차례 */
    private final Map<Integer, Long> tags = new HashMap<>();
    private long arrived;
    private int names;
    private boolean over;
    private volatile int msize;

    /** 상대가 번호로 부르는 자리 하나 */
    private final class Fid {
        final Node node;
        Tree.Open open;
        boolean writable;
        /** 쓸 때마다 저장 장치에 적기로 하고 열었다. 우분투의 커널은 이 말을 전하기만 하고 스스로 fsync 를 보내지 않는다 */
        boolean syncs;
        /** 폴더로 열었다 */
        boolean listing;
        /** 읽는 중인 폴더의 이름들 */
        List<String> list;
        /** 지금 쓰는 요청의 수. 닫는 것은 0 이 된 뒤다: 그 사이 닫으면 같은 fd 번호가 다른 파일이 된다 */
        int users;
        boolean gone;

        Fid(Node node) { this.node = node; }

        /** {@link #state} 를 쥐고 부른다 */
        private void forget() {
            if (list != null) names -= list.size();
            list = null;
        }
    }

    /**
     * 서버를 만든다.
     *
     * @param tree 낼 폴더
     * @param in   상대가 보내는 것. 닫으면 연결이 통째로 닫혀 막힌 쓰기도 풀려야 한다
     * @param out  상대에게 보내는 것
     * @param log  알릴 것을 적는 곳. 우분투가 보낸 이름은 적지 않는다
     */
    public NineServer(Tree tree, InputStream in, OutputStream out, BiConsumer<String, Exception> log) {
        this.tree = tree;
        this.in = new BufferedInputStream(in, 8 << 10);   // 작은 요청은 머리와 몸을 한 번에 읽는다
        this.out = out;
        this.log = log;
    }

    /** 연결이 끝날 때까지 돈다. 돌아올 때는 연 것도 연결도 닫혀 있다 */
    public void run() {
        Thread[] more = new Thread[THREADS - 1];
        for (int i = 0; i < more.length; i++) {
            more[i] = new Thread(this::work, "nine-" + i);
            more[i].start();
        }
        work();
        boolean interrupted = false;
        for (Thread t : more) {
            while (t.isAlive()) {
                try {
                    t.join();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        }
        reset();
        if (interrupted) Thread.currentThread().interrupt();
    }

    // ================= 스레드 하나 =================

    private void work() {
        Message q = new Message(), a = new Message();
        try {
            while (true) {
                synchronized (reading) {
                    synchronized (state) {
                        if (over) return;
                    }
                    int size = receive(q);
                    if (q.bytes[4] == VERSION) {
                        version(q, a, size);
                        continue;
                    }
                }
                serve(q, a);
            }
        } catch (IOException e) {
            synchronized (state) {
                if (!over && !(e instanceof EOFException)) log.accept("connection ended", e);
                over = true;
                state.notifyAll();
            }
            // 답을 읽지 않는 상대에게 쓰다가 막힌 스레드도 풀려야 한다
            quietly(in);
        }
    }

    private void fill(byte[] b, int off, int len) throws IOException {
        while (len > 0) {
            int n = in.read(b, off, len);
            if (n < 0) throw new EOFException();
            off += n;
            len -= n;
        }
    }

    /** 요청 하나를 읽고 이름표를 적어 둔다 */
    private int receive(Message q) throws IOException {
        fill(q.bytes, 0, Message.HEAD);
        q.received(Message.HEAD);
        q.to(0);
        long size = q.u32();
        int type = q.u8(), tag = q.u16();
        if (msize == 0 && type != VERSION) throw new IOException("first message is " + type);
        if (size < Message.HEAD || size > (msize == 0 ? MIN_MESSAGE : msize)) throw new IOException("message of " + size + " bytes");
        q.room((int) size);
        fill(q.bytes, Message.HEAD, (int) size - Message.HEAD);
        if (type != VERSION) {
            synchronized (state) {
                if (tags.putIfAbsent(tag, ++arrived) != null) throw new IOException("tag " + tag + " is already in use");
            }
        }
        q.received((int) size);
        return (int) size;
    }

    /** 처음부터 다시 시작하자는 말. 도는 요청이 다 끝나야 하므로 읽는 차례를 쥔 채 한다 */
    private void version(Message q, Message a, int size) throws IOException {
        synchronized (state) {
            while (!tags.isEmpty() && !over) waitForState();
            if (over) throw new EOFException();
        }
        reset();
        long wanted;
        String name;
        try {
            wanted = q.u32();
            int n = q.u16();
            name = new String(q.bytes, q.data(n), n, StandardCharsets.UTF_8);
        } catch (BufferUnderflowException e) {
            throw new IOException("bad version of " + size + " bytes");
        }
        boolean known = name.equals("9P2000.L") && wanted >= MIN_MESSAGE;
        msize = known ? (int) Math.min(wanted, MAX_MESSAGE) : 0;
        a.begin(VERSION + 1, NO_TAG).i32((int) Math.min(wanted, MAX_MESSAGE)).text((known ? name : "unknown").getBytes(StandardCharsets.UTF_8));
        int n = a.finish();
        synchronized (out) {
            out.write(a.bytes, 0, n);
        }
    }

    private void waitForState() throws IOException {
        try {
            state.wait();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
    }

    /** 붙잡은 것을 모두 놓는다. 도는 요청이 없을 때만 부른다 */
    private void reset() {
        List<Fid> all;
        synchronized (state) {
            all = new ArrayList<>(fids.values());
            fids.clear();
            for (Fid f : all) f.forget();
        }
        for (Fid f : all) shut(f);
    }

    private void shut(Fid f) {
        quietly(f.open);
        quietly(f.node);
    }

    private void quietly(Closeable c) {
        try {
            if (c != null) c.close();
        } catch (IOException e) {
            log.accept("close failed", e);
        }
    }

    private void serve(Message q, Message a) throws IOException {
        int type = q.bytes[4] & 0xff, tag = (q.bytes[5] & 0xff) | (q.bytes[6] & 0xff) << 8;
        int errno = 0;
        try {
            a.begin(type + 1, tag);
            answer(type, tag, q, a);
        } catch (NineError e) {
            errno = e.errno;
        } catch (BufferUnderflowException e) {
            errno = NineError.EINVAL;
        } catch (IOException | RuntimeException e) {
            log.accept("request " + type + " failed", e);
            errno = NineError.EIO;
        }
        if (errno != 0) a.begin(LERROR + 1, tag).i32(errno);
        int n = a.finish();
        synchronized (out) {
            // 답을 받은 상대는 같은 이름표를 바로 다시 쓰므로 먼저 지운다. 보내는 차례를 쥔 채 지워야 이것을 기다리던 flush 의 답이 앞지르지 않는다
            synchronized (state) {
                tags.remove(tag);
                state.notifyAll();
            }
            out.write(a.bytes, 0, n);
        }
    }

    // ================= 자리 =================

    private Fid use(int id) throws NineError {
        synchronized (state) {
            Fid f = fids.get(id);
            if (f == null) throw new NineError(NineError.EBADF);
            f.users++;
            return f;
        }
    }

    private void done(Fid f) {
        synchronized (state) {
            if (--f.users > 0 || !f.gone) return;
        }
        shut(f);
    }

    /** 새 번호에 자리를 건다. 못 걸면 자리를 닫는다 */
    private void hold(int id, Node node) throws NineError {
        synchronized (state) {
            if (fids.size() < MAX_FIDS && fids.putIfAbsent(id, new Fid(node)) == null) return;
        }
        quietly(node);
        throw new NineError(fidTaken(id) ? NineError.EINVAL : NineError.EMFILE);
    }

    private boolean fidTaken(int id) {
        synchronized (state) {
            return fids.containsKey(id);
        }
    }

    private void drop(int id) throws IOException {
        Fid f;
        synchronized (state) {
            f = fids.remove(id);
            if (f == null) throw new NineError(NineError.EBADF);
            f.gone = true;
            f.forget();
            if (f.users > 0) return;   // 마지막으로 쓴 요청이 닫는다
        }
        try {
            // 여기서 난 오류는 우분투의 프로그램에 닿지 않는다: 9P 의 커널은 이 답을 close 에 전하지 않는다. 그래서 쓴 것의 오류는 write 가 다 말해야 한다
            if (f.open != null) f.open.close();
        } catch (IOException e) {
            log.accept("close failed", e);
            throw e;
        } finally {
            quietly(f.node);
        }
    }

    /** 연 것을 자리에 단다. 그 사이 다른 요청이 열었거나 닫았으면 버린다 */
    private void opened(Fid f, Tree.Open open, boolean writable, boolean syncs) throws NineError {
        synchronized (state) {
            if (!f.gone && f.open == null && !f.listing) {
                f.open = open;
                f.writable = writable;
                f.syncs = syncs;
                f.listing = open == null;
                return;
            }
        }
        quietly(open);
        throw new NineError(NineError.EBADF);
    }

    /** 자리로 하는 일 하나 */
    private interface Use {
        void with(Fid f) throws IOException;
    }

    private void with(int id, Use u) throws IOException {
        Fid f = use(id);
        try {
            u.with(f);
        } finally {
            done(f);
        }
    }

    private Tree.Open file(Fid f) throws NineError {
        synchronized (state) {
            if (f.open == null) throw new NineError(NineError.EBADF);
            return f.open;
        }
    }

    // ================= 요청들 =================

    private void answer(int type, int tag, Message q, Message a) throws IOException {
        switch (type) {
            case ATTACH -> attach(q, a);
            case FLUSH -> flush(tag, q.u16());
            case WALK -> walk(q, a);
            case CLUNK -> drop(q.i32());
            case STATFS -> statfs(q, a);
            case GETATTR -> getattr(q, a);
            case SETATTR -> setattr(q);
            case LOPEN -> lopen(q, a);
            case LCREATE -> lcreate(q, a);
            case READ -> read(q, a);
            case WRITE -> write(q, a);
            case READDIR -> readdir(q, a);
            case READLINK -> with(q.i32(), f -> a.text(f.node.target().getBytes(StandardCharsets.UTF_8)));
            case MKDIR -> with(q.i32(), f -> {
                String name = q.name();
                f.node.mkdir(name);
                Attr made = f.node.look(name);
                if (made == null) throw new NineError(NineError.ENOENT);
                qid(a, made.kind(), made.id());
            });
            case RENAMEAT -> with(q.i32(), from -> {
                String name = q.name();
                with(q.i32(), to -> from.node.rename(name, to.node, q.name()));
            });
            case UNLINKAT -> with(q.i32(), f -> f.node.remove(q.name(), (q.i32() & AT_REMOVEDIR) != 0));
            case FSYNC -> with(q.i32(), f -> {
                boolean dataOnly = q.i32() != 0;
                if (f.node.kind() == Kind.DIR) f.node.sync();
                else file(f).sync(dataOnly);
            });
            // 우분투 안의 프로그램끼리는 커널이 이미 가렸다. 폰의 앱은 이런 잠금을 보지 않으므로 잡아 둘 것이 없다
            case LOCK -> with(q.i32(), f -> a.u8(0));
            case GETLOCK -> with(q.i32(), f -> getlock(q, a));
            // 폰의 저장소에는 링크도 파이프도 장치도 없다
            case SYMLINK, LINK, MKNOD -> throw new NineError(NineError.EOPNOTSUPP);
            case REMOVE -> {
                drop(q.i32());   // 규약에서는 안 되어도 자리를 놓는다
                throw new NineError(NineError.EOPNOTSUPP);
            }
            default -> throw new NineError(NineError.EOPNOTSUPP);
        }
    }

    /**
     * 자리의 이름표. 판 번호는 늘 1이다: 0 이면 리눅스가 미리 읽기를 하지 않고, 그 밖의 값은 우리가 쓰는 캐시에서 보지 않는다.
     */
    private static void qid(Message a, Kind kind, long id) {
        a.u8(kind == Kind.DIR ? 0x80 : kind == Kind.LINK ? 0x02 : 0).i32(1).i64(id);
    }

    private void attach(Message q, Message a) throws IOException {
        int id = q.i32();
        Node root = tree.root();
        Attr at;
        try {
            at = root.attr();
        } catch (IOException | RuntimeException e) {
            quietly(root);
            throw e;
        }
        hold(id, root);
        qid(a, at.kind(), at.id());
    }

    /** 그만두라는 말. 도는 일을 끊을 수는 없으므로 끝날 때까지 기다렸다 답한다: 답한 뒤에는 그 이름표의 답이 가면 안 된다 */
    private void flush(int tag, int old) throws IOException {
        synchronized (state) {
            // 먼저 온 것만 기다린다: 서로를 그만두라는 둘이 서로를 기다리며 멎지 않게
            Long target = tags.get(old), mine = tags.get(tag);
            while (target != null && mine != null && target < mine && target.equals(tags.get(old)) && !over) waitForState();
        }
    }

    private void walk(Message q, Message a) throws IOException {
        int id = q.i32(), newId = q.i32(), n = q.u16();
        if (n > MAX_WALK) throw new NineError(NineError.EINVAL);
        with(id, f -> {
            if (newId != id && fidTaken(newId)) throw new NineError(NineError.EINVAL);
            int count = Message.HEAD;
            a.u16(0);
            Node at = f.node.copy();
            int found = 0;
            try {
                for (; found < n; found++) {
                    Node next;
                    try {
                        if (at.kind() != Kind.DIR) throw new NineError(NineError.ENOTDIR);
                        next = at.child(q.name());
                    } catch (NineError e) {
                        if (found == 0) throw e;
                        break;   // 간 데까지만 답한다. 새 번호는 걸지 않는다
                    }
                    quietly(at);
                    at = next;
                    qid(a, at.kind(), at.attr().id());
                }
            } catch (IOException | RuntimeException e) {
                quietly(at);
                throw e;
            }
            a.u16At(count, found);
            if (found < n) quietly(at);
            else if (newId != id) hold(newId, at);
            else replace(id, f, at);
        });
    }

    /** 같은 번호로 옮겨 간다. 연 뒤에는 안 된다 */
    private void replace(int id, Fid f, Node at) throws NineError {
        synchronized (state) {
            if (!f.gone && f.open == null && !f.listing) {
                f.gone = true;
                fids.put(id, new Fid(at));
                return;
            }
        }
        quietly(at);
        throw new NineError(NineError.EBADF);
    }

    private void statfs(Message q, Message a) throws IOException {
        with(q.i32(), f -> {
            Tree.Space s = tree.space();
            a.i32(0x01021997).i32((int) s.block()).i64(s.blocks()).i64(s.free()).i64(s.usable()).i64(0).i64(0).i64(0).i32(255);
        });
    }

    private void getattr(Message q, Message a) throws IOException {
        with(q.i32(), f -> {
            Tree.Open open;
            synchronized (state) {
                open = f.open;
            }
            Attr at = open != null ? open.attr() : f.node.attr();
            a.i64(STATS_BASIC);
            qid(a, at.kind(), at.id());
            // 폰의 저장소에는 권한이 없다. 우분투의 다른 계정(서비스)에게까지 폰의 파일을 열어 주지는 않는다
            a.i32(switch (at.kind()) {
                case DIR -> S_IFDIR | 0700;
                case FILE -> S_IFREG | 0600;
                case LINK -> S_IFLNK | 0777;
                case OTHER -> S_IFIFO;
            });
            a.i32(OWNER).i32(OWNER).i64(at.links()).i64(0).i64(at.size());
            // 프로그램이 이 크기로 모아 쓰고 읽는다. 쓰기마다 폰까지 다녀오므로 한 번에 갈 수 있는 만큼으로 말한다
            a.i64((msize - IO_HEAD) & ~4095).i64(at.blocks());
            for (Tree.Time t : new Tree.Time[] {at.atime(), at.mtime(), at.ctime()}) a.i64(t.sec()).i64(t.nsec());
            a.i64(0).i64(0).i64(0).i64(0);
        });
    }

    private void setattr(Message q) throws IOException {
        with(q.i32(), f -> {
            // 권한과 주인은 폰의 저장소에 없다. 지금 판처럼 되었다고 답한다: 안 된다고 하면 cp -p 와 tar 가 실패로 끝난다
            int what = q.i32();
            q.data(12);
            long size = q.i64(), atime = q.i64(), atimeNs = q.i64(), mtime = q.i64(), mtimeNs = q.i64();
            if ((what & SET_SIZE) != 0) {
                if (size < 0) throw new NineError(NineError.EINVAL);
                Tree.Open open;
                synchronized (state) {
                    open = f.writable ? f.open : null;
                }
                if (open != null) open.resize(size);   // 지운 뒤에도 열어 둔 파일은 이 길로만 닿는다
                else f.node.resize(size);
            }
            Tree.Time now = new Tree.Time(System.currentTimeMillis() / 1000, System.currentTimeMillis() % 1000 * 1_000_000);
            Tree.Time a = (what & SET_ATIME) == 0 ? null : (what & SET_ATIME_TO) != 0 ? new Tree.Time(atime, atimeNs) : now;
            Tree.Time m = (what & SET_MTIME) == 0 ? null : (what & SET_MTIME_TO) != 0 ? new Tree.Time(mtime, mtimeNs) : now;
            if (a != null || m != null) f.node.touch(a, m);
        });
    }

    private static boolean reads(int flags) { return (flags & O_ACCMODE) != O_WRONLY; }

    private static boolean writes(int flags) throws NineError {
        int mode = flags & O_ACCMODE;
        if (mode == O_ACCMODE) throw new NineError(NineError.EINVAL);
        return mode == O_WRONLY || mode == O_RDWR;
    }

    // O_APPEND 는 넘기지 않는다: 커널이 끝의 자리를 셈해 보내고, 큰 쓰기를 여럿으로 나눠 겹쳐 보낼 수 있다. 끝에 붙이면 차례가 바뀐다
    private void lopen(Message q, Message a) throws IOException {
        with(q.i32(), f -> {
            int flags = q.i32();
            boolean write = writes(flags);
            switch (f.node.kind()) {
                case DIR -> {
                    if (write) throw new NineError(NineError.EISDIR);
                    f.node.enter();
                    opened(f, null, false, false);
                }
                case FILE -> opened(f, f.node.open(reads(flags), write, (flags & O_TRUNC) != 0), write, (flags & SYNCS) != 0);
                default -> throw new NineError(NineError.EACCES);
            }
            Attr at = f.node.attr();
            qid(a, at.kind(), at.id());
            a.i32(0);
        });
    }

    private void lcreate(Message q, Message a) throws IOException {
        int id = q.i32();
        with(id, f -> {
            String name = q.name();
            int flags = q.i32();
            Tree.Made made = f.node.create(name, reads(flags), writes(flags), (flags & O_TRUNC) != 0, (flags & O_EXCL) != 0);
            Fid now = new Fid(made.node());
            now.open = made.open();
            now.writable = writes(flags);
            now.syncs = (flags & SYNCS) != 0;
            Attr at;
            try {
                at = made.open().attr();
            } catch (IOException | RuntimeException e) {
                shut(now);
                throw e;
            }
            boolean kept;
            synchronized (state) {
                kept = !f.gone && f.open == null && !f.listing;
                if (kept) {
                    f.gone = true;   // 폴더였던 번호가 이제 새 파일이다
                    fids.put(id, now);
                }
            }
            if (!kept) {
                shut(now);
                throw new NineError(NineError.EBADF);
            }
            qid(a, at.kind(), at.id());
            a.i32(0);
        });
    }

    private void read(Message q, Message a) throws IOException {
        with(q.i32(), f -> {
            long at = q.i64();
            int n = (int) Math.min(q.u32(), msize - IO_HEAD);
            if (at < 0) throw new NineError(NineError.EINVAL);
            Tree.Open open = file(f);
            int head = Message.HEAD + 4;
            a.room(head + n);
            int got = open.read(a.bytes, head, n, at);
            a.i32(got).to(head + got);
        });
    }

    private void write(Message q, Message a) throws IOException {
        with(q.i32(), f -> {
            long at = q.i64(), n = q.u32();
            int data = q.data(n);
            if (at < 0) throw new NineError(NineError.EINVAL);
            Tree.Open open = file(f);
            int put = open.write(q.bytes, data, (int) n, at);
            if (f.syncs && put > 0) open.sync(false);
            a.i32(put);
        });
    }

    private void readdir(Message q, Message a) throws IOException {
        with(q.i32(), f -> {
            long from = q.i64();
            int most = (int) Math.min(q.u32(), msize - IO_HEAD);
            if (from < 0) throw new NineError(NineError.EINVAL);
            List<String> list = list(f, from == 0);
            int start = Message.HEAD + 4, end = start + most, at = start;
            a.room(end);
            a.i32(0);
            // 자리 0 과 1 은 . 과 .. 이다
            for (long i = from; i < list.size() + 2L; i++) {
                String name = i == 0 ? "." : i == 1 ? ".." : list.get((int) i - 2);
                byte[] raw = name.getBytes(StandardCharsets.UTF_8);
                if (at + 24 + raw.length > end) {
                    if (at == start) throw new NineError(NineError.EINVAL);   // 하나도 담을 수 없는데 0 을 답하면 폴더의 끝으로 안다
                    break;
                }
                Attr look;
                try {
                    look = i < 2 ? f.node.attr() : f.node.look(name);
                } catch (IOException e) {
                    if (at == start) throw e;
                    break;   // 담은 것까지만 답한다. 커널이 여기서부터 다시 물으면 그때 오류를 답한다. 건너뛰면 지워진 것으로 안다
                }
                if (look == null) continue;   // 그 사이 지워졌다
                qid(a, look.kind(), look.id());
                a.i64(i + 1).u8(switch (look.kind()) {
                    case DIR -> 4;
                    case FILE -> 8;
                    case LINK -> 10;
                    case OTHER -> 1;
                }).text(raw);
                at += 24 + raw.length;
            }
            a.i32At(Message.HEAD, at - start);
        });
    }

    /** 폴더의 이름들. 처음부터 읽을 때 한 번 모아 두고, 다음 자리는 그 안의 차례다: 읽는 사이 폴더가 바뀌어도 건너뛰거나 되풀이하지 않는다 */
    private List<String> list(Fid f, boolean again) throws IOException {
        int left;
        synchronized (state) {
            if (!f.listing) throw new NineError(NineError.EBADF);
            if (f.list != null && !again) return f.list;
            f.forget();
            left = MAX_NAMES - names;
        }
        List<String> now = f.node.names(left);
        synchronized (state) {
            f.forget();
            if (f.gone) throw new NineError(NineError.EBADF);
            if (names + now.size() > MAX_NAMES) throw new NineError(NineError.ENOMEM);
            names += now.size();
            f.list = now;
        }
        return now;
    }

    private void getlock(Message q, Message a) {
        q.u8();
        long start = q.i64(), length = q.i64();
        int pid = q.i32(), n = q.u16(), at = q.data(n);
        a.u8(F_UNLCK).i64(start).i64(length).i32(pid).text(java.util.Arrays.copyOfRange(q.bytes, at, at + n));
    }
}
