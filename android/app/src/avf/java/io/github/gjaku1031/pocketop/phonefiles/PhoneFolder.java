package io.github.gjaku1031.pocketop.phonefiles;

import io.github.gjaku1031.pocketop.ninep.NineError;
import io.github.gjaku1031.pocketop.ninep.Tree;

import java.io.IOException;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * 우분투의 {@code /mnt/phone} 에 보일 것. '우분투에서 폰 파일 쓰기' 가 켜져 있으면 폰의 폴더다. 꺼져 있거나 열 수 없으면 <b>무엇을 물어도 오류다</b>:
 * 빈 폴더나 까닭을 적은 파일 하나를 보이면 {@code rsync --delete} 가 폰의 파일이 모두 지워진 줄 알고 백업을 비운다. 까닭은 폰의 설정 줄과
 * {@code pocketop phone-files status} 가 말한다.
 * <p>
 * 폴더는 붙여 둔 채 요청마다 스위치를 본다. 그래서 켜고 끄는 것이 떠 있는 프로그램에도 바로 간다. 끄면 이미 연 파일도 더 읽거나 쓰지 못한다.
 */
final class PhoneFolder implements Tree {
    /** 스위치를 다시 보는 틈 (ns). 요청은 1초에 수천 개라 그때마다 볼 수는 없다 */
    private static final long LOOK_NS = 300_000_000;

    private final String dir;
    private final BooleanSupplier on;
    private final Consumer<IOException> log;
    /** 마지막으로 적은 까닭. 요청마다 다시 적지 않는다 */
    private int logged;
    /** 한 번 열면 계속 쓴다 */
    private PhoneDisk disk;
    private boolean open;
    private long looked;

    /**
     * 폴더를 만든다. 아직 아무것도 열지 않는다.
     *
     * @param dir 폰의 폴더
     * @param on  지금 켜져 있는지
     * @param log 켜져 있는데 열지 못한 까닭을 알릴 곳
     */
    PhoneFolder(String dir, BooleanSupplier on, Consumer<IOException> log) {
        this.dir = dir;
        this.on = on;
        this.log = log;
        looked = System.nanoTime() - LOOK_NS;
    }

    /** 꺼져 있으면 '권한 없음' 을 던진다 */
    private synchronized void check() throws IOException {
        long now = System.nanoTime();
        if (now - looked >= LOOK_NS) {
            open = on.getAsBoolean();
            looked = now;
        }
        if (!open) throw new NineError(NineError.EACCES);
    }

    private synchronized PhoneDisk disk() throws IOException {
        check();
        try {
            if (disk == null) disk = new PhoneDisk(dir, this::check);
            return disk;
        } catch (IOException e) {
            int errno = e instanceof NineError n ? n.errno : NineError.EIO;
            if (errno != logged) log.accept(e);
            logged = errno;
            // '권한 없음' 은 꺼졌다는 말이고 '없음' 은 비었다는 말로 들린다. 저장소의 고장은 고장이라고 한다
            throw new NineError(NineError.EIO);
        }
    }

    @Override public Node root() { return new Root(); }

    @Override public Space space() throws IOException { return disk().space(); }

    /** 일 하나 */
    private interface Job<T> {
        T on(Node node) throws IOException;
    }

    /** 맨 위 폴더. 커널은 붙일 때 쥔 이것을 끝까지 쓰므로, 할 때마다 지금의 폴더로 잇는다 */
    private final class Root implements Node {
        private <T> T now(Job<T> job) throws IOException {
            try (Node top = disk().root()) {
                return job.on(top);
            }
        }

        @Override public Kind kind() { return Kind.DIR; }

        /** 볼 수 없어도 폴더인 것은 답한다. 이것이 오류면 붙이지도 못한다 */
        @Override public Attr attr() {
            try {
                return now(Node::attr);
            } catch (IOException e) {
                Time zero = new Time(0, 0);
                return new Attr(Kind.DIR, 1, 1, 0, 0, zero, zero, zero);
            }
        }

        @Override public Node copy() { return new Root(); }

        @Override public Node child(String name) throws IOException { return now(n -> n.child(name)); }

        @Override public Attr look(String name) throws IOException { return now(n -> n.look(name)); }

        @Override public void enter() throws IOException { now(n -> { n.enter(); return null; }); }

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
}
