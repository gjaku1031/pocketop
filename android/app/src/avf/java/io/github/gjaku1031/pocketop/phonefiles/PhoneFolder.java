package io.github.gjaku1031.pocketop.phonefiles;

import io.github.gjaku1031.pocketop.ninep.NineError;
import io.github.gjaku1031.pocketop.ninep.Tree;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 우분투의 {@code /mnt/phone} 에 보일 것. '우분투에서 폰 파일 쓰기' 가 켜져 있으면 폰의 폴더, 꺼져 있거나 열 수 없으면 <b>까닭을 적은 파일 하나</b>다:
 * 빈 폴더를 보이면 폰의 파일이 없어진 줄 안다. 그때는 읽기만 되어, 저장한 것이 다른 데 숨는 일도 없다.
 * <p>
 * 폴더는 붙여 둔 채 요청마다 스위치를 본다. 그래서 켜고 끄는 것이 떠 있는 프로그램에도 바로 간다. 끄면 이미 연 파일도 더 읽거나 쓰지 못한다.
 */
final class PhoneFolder implements Tree {
    /** 까닭을 적은 파일. 이름은 터미널에 찍히므로 영어다 */
    static final String NOTE = "PHONE-FILES-ARE-OFF.txt";
    /** 스위치를 다시 보는 틈 (ns). 요청은 1초에 수천 개라 그때마다 볼 수는 없다 */
    private static final long LOOK_NS = 300_000_000;

    private final String dir;
    private final BooleanSupplier on;
    private final Supplier<String> off, broken;
    private final Consumer<IOException> log;
    /** 마지막으로 적은 까닭. 요청마다 다시 적지 않는다 */
    private int logged;
    /** 한 번 열면 계속 쓴다 */
    private PhoneDisk disk;
    private boolean open;
    private long looked;
    private final Note note = new Note();

    /**
     * 폴더를 만든다. 아직 아무것도 열지 않는다.
     *
     * @param dir    폰의 폴더
     * @param on     지금 켜져 있는지
     * @param off    꺼져 있을 때 적을 글
     * @param broken 켜져 있는데 열지 못할 때 적을 글
     * @param log    열지 못한 까닭을 알릴 곳
     */
    PhoneFolder(String dir, BooleanSupplier on, Supplier<String> off, Supplier<String> broken, Consumer<IOException> log) {
        this.dir = dir;
        this.on = on;
        this.off = off;
        this.broken = broken;
        this.log = log;
        looked = System.nanoTime() - LOOK_NS;
    }

    private synchronized boolean open() {
        long now = System.nanoTime();
        if (now - looked >= LOOK_NS) {
            open = on.getAsBoolean();
            looked = now;
        }
        return open;
    }

    private void check() throws IOException {
        if (!open()) throw new NineError(NineError.EACCES);
    }

    /** @return 폰의 폴더, 지금 볼 수 없으면 null */
    private synchronized PhoneDisk disk() {
        if (!open()) return null;
        try {
            if (disk == null) disk = new PhoneDisk(dir, this::check);
            return disk;
        } catch (IOException e) {
            int errno = e instanceof NineError n ? n.errno : -1;
            if (errno != logged) log.accept(e);
            logged = errno;
            return null;
        }
    }

    @Override public Node root() { return new Root(); }

    @Override public Space space() throws IOException {
        PhoneDisk d = disk();
        return d == null ? new Space(4096, 0, 0, 0) : d.space();
    }

    /** 일 하나 */
    private interface Job<T> {
        T on(Node node) throws IOException;
    }

    /** 맨 위 폴더. 커널은 붙일 때 쥔 이것을 끝까지 쓰므로, 할 때마다 지금의 폴더로 잇는다 */
    private final class Root implements Node {
        private <T> T now(Job<T> job) throws IOException {
            PhoneDisk d = disk();
            if (d == null) return job.on(note);
            try (Node top = d.root()) {
                return job.on(top);
            }
        }

        @Override public Kind kind() { return Kind.DIR; }

        @Override public Attr attr() throws IOException { return now(Node::attr); }

        @Override public Node copy() { return new Root(); }

        @Override public Node child(String name) throws IOException { return now(n -> n.child(name)); }

        /** 이름을 모은 뒤 스위치가 바뀌었으면 던진다. 없다고 답하면 폴더가 비거나 줄어든 줄 안다 */
        @Override public Attr look(String name) throws IOException {
            Attr a = now(n -> n.look(name));
            if (a == null && (name.equals(NOTE) || disk() == null)) throw new NineError(NineError.EIO);
            return a;
        }

        @Override public List<String> names(int most) throws IOException { return now(n -> n.names(most)); }

        @Override public Open open(boolean read, boolean write, boolean truncate) throws IOException { throw new NineError(NineError.EISDIR); }

        @Override public Made create(String name, boolean read, boolean write, boolean truncate, boolean exclusive) throws IOException {
            return now(n -> n.create(name, read, write, truncate, exclusive));
        }

        @Override public void mkdir(String name) throws IOException { now(n -> { n.mkdir(name); return null; }); }

        @Override public void remove(String name, boolean dir) throws IOException { now(n -> { n.remove(name, dir); return null; }); }

        @Override public void rename(String name, Node to, String then) throws IOException { now(n -> { move(n, name, to, then); return null; }); }

        @Override public void resize(long size) throws IOException { throw new NineError(NineError.EISDIR); }

        @Override public void touch(Time atime, Time mtime) throws IOException { now(n -> { n.touch(atime, mtime); return null; }); }

        @Override public String target() throws IOException { throw new NineError(NineError.EINVAL); }

        @Override public void sync() throws IOException { now(n -> { n.sync(); return null; }); }

        @Override public void close() { }
    }

    /** 옮길 곳이 맨 위 폴더면 진짜 폴더로 바꿔 넘긴다 */
    static void move(Node from, String name, Node to, String then) throws IOException {
        if (to instanceof Root r) r.now(n -> { from.rename(name, n, then); return null; });
        else from.rename(name, to, then);
    }

    /** 까닭을 적은 파일 하나가 든 폴더. {@link #file} 이면 그 파일이다 */
    private final class Note implements Node {
        private final boolean file;

        Note() { this(false); }

        private Note(boolean file) { this.file = file; }

        private byte[] text() { return (PhoneFolder.this.open() ? broken : off).get().getBytes(StandardCharsets.UTF_8); }

        private static NineError readOnly() { return new NineError(NineError.EROFS); }

        @Override public Kind kind() { return file ? Kind.FILE : Kind.DIR; }

        @Override public Attr attr() {
            Time zero = new Time(0, 0);
            return new Attr(kind(), file ? 2 : 1, 1, file ? text().length : 0, 0, zero, zero, zero);
        }

        @Override public Node copy() { return this; }

        @Override public Node child(String name) throws IOException {
            if (!name.equals(NOTE)) throw new NineError(NineError.ENOENT);
            return new Note(true);
        }

        @Override public Attr look(String name) { return name.equals(NOTE) ? new Note(true).attr() : null; }

        @Override public List<String> names(int most) { return List.of(NOTE); }

        @Override public Open open(boolean read, boolean write, boolean truncate) throws IOException {
            if (write || truncate) throw readOnly();
            byte[] all = text();
            Attr at = attr();
            return new Open() {
                @Override public int read(byte[] b, int off, int len, long from) {
                    int n = (int) Math.max(0, Math.min(len, all.length - from));
                    if (n > 0) System.arraycopy(all, (int) from, b, off, n);
                    return n;
                }

                @Override public int write(byte[] b, int off, int len, long from) throws IOException { throw readOnly(); }

                @Override public Attr attr() { return at; }

                @Override public void resize(long size) throws IOException { throw readOnly(); }

                @Override public void sync(boolean dataOnly) { }

                @Override public void close() { }
            };
        }

        @Override public Made create(String name, boolean read, boolean write, boolean truncate, boolean exclusive) throws IOException { throw readOnly(); }

        @Override public void mkdir(String name) throws IOException { throw readOnly(); }

        @Override public void remove(String name, boolean dir) throws IOException { throw readOnly(); }

        @Override public void rename(String name, Node to, String then) throws IOException { throw readOnly(); }

        @Override public void resize(long size) throws IOException { throw readOnly(); }

        @Override public void touch(Time atime, Time mtime) throws IOException { throw readOnly(); }

        @Override public String target() throws IOException { throw new NineError(NineError.EINVAL); }

        @Override public void sync() { }

        @Override public void close() { }
    }
}
