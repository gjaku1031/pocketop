package io.github.gjaku1031.pocketop.ninep;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/** 메모리에 든 폴더. 연 것의 수를 세어, 다 닫혔는지 본다 */
final class MemoryTree implements Tree {
    private static final int MOST = 4 << 20;
    /** 지금 열린 자리와 파일 */
    final AtomicInteger held = new AtomicInteger();
    final Item top = new Item(Kind.DIR);
    /** 있으면 읽기가 이것을 기다린다 */
    volatile CountDownLatch slow;
    /** 기다리는 읽기의 수 */
    final AtomicInteger waiting = new AtomicInteger();
    /** 있으면 이 이름의 모습은 볼 수 없다 */
    volatile String sick;
    /** 저장 장치에 적으라고 한 수 */
    final AtomicInteger synced = new AtomicInteger();
    private long ids;

    final class Item {
        final Kind kind;
        final long id = ++ids;
        final TreeMap<String, Item> in = new TreeMap<>();
        byte[] data = new byte[0];
        Time mtime = new Time(1, 2);

        Item(Kind kind) { this.kind = kind; }

        Item put(String name, Kind kind) {
            Item i = new Item(kind);
            in.put(name, i);
            return i;
        }

        Attr attr() { return new Attr(kind, id, 1, data.length, (data.length + 511) / 512, mtime, mtime, mtime); }
    }

    @Override public Node root() { return new Spot(top); }

    @Override public Space space() { return new Space(4096, 100, 50, 40); }

    private final class Spot implements Node {
        private final Item item;
        private boolean closed;

        Spot(Item item) {
            this.item = item;
            held.incrementAndGet();
        }

        private Item in(String name) throws IOException {
            if (closed) throw new IllegalStateException("닫힌 자리를 썼다");
            Item i = item.in.get(name);
            if (i == null) throw new NineError(NineError.ENOENT);
            return i;
        }

        @Override public Kind kind() { return item.kind; }

        @Override public Attr attr() { return item.attr(); }

        @Override public Node copy() { return new Spot(item); }

        @Override public Node child(String name) throws IOException {
            synchronized (MemoryTree.this) {
                return new Spot(in(name));
            }
        }

        @Override public Attr look(String name) throws IOException {
            synchronized (MemoryTree.this) {
                if (name.equals(sick)) throw new NineError(NineError.EIO);
                Item i = item.in.get(name);
                return i == null ? null : i.attr();
            }
        }

        @Override public void enter() { }

        @Override public List<String> names(int most) throws IOException {
            synchronized (MemoryTree.this) {
                if (item.in.size() > most) throw new NineError(NineError.ENOMEM);
                return new ArrayList<>(item.in.keySet());
            }
        }

        @Override public Open open(boolean read, boolean write, boolean truncate) {
            if (truncate) item.data = new byte[0];
            return new Opened(item);
        }

        @Override public Made create(String name, boolean read, boolean write, boolean truncate, boolean exclusive) throws IOException {
            synchronized (MemoryTree.this) {
                if (item.kind != Kind.DIR) throw new NineError(NineError.ENOTDIR);
                Item i = item.in.get(name);
                if (i != null && (exclusive || i.kind != Kind.FILE)) throw new NineError(17);
                if (i == null) i = item.put(name, Kind.FILE);
                return new Made(new Spot(i), new Opened(i));
            }
        }

        @Override public void mkdir(String name) throws IOException {
            synchronized (MemoryTree.this) {
                if (item.kind != Kind.DIR) throw new NineError(NineError.ENOTDIR);
                if (item.in.containsKey(name)) throw new NineError(17);
                item.put(name, Kind.DIR);
            }
        }

        @Override public void remove(String name, boolean dir) throws IOException {
            synchronized (MemoryTree.this) {
                in(name);
                item.in.remove(name);
            }
        }

        @Override public void rename(String name, Node to, String then) throws IOException {
            synchronized (MemoryTree.this) {
                Item i = in(name);
                if (((Spot) to).item.kind != Kind.DIR) throw new NineError(NineError.ENOTDIR);
                item.in.remove(name);
                ((Spot) to).item.in.put(then, i);
            }
        }

        @Override public void resize(long size) throws IOException {
            if (size > MOST) throw new NineError(27);
            item.data = java.util.Arrays.copyOf(item.data, (int) size);
        }

        @Override public void touch(Time atime, Time mtime) { if (mtime != null) item.mtime = mtime; }

        @Override public String target() throws IOException { throw new NineError(NineError.EINVAL); }

        @Override public void sync() { }

        @Override public void close() {
            if (closed) throw new IllegalStateException("두 번 닫았다");
            closed = true;
            held.decrementAndGet();
        }
    }

    private final class Opened implements Open {
        private final Item item;
        private volatile boolean closed;

        Opened(Item item) {
            this.item = item;
            held.incrementAndGet();
        }

        @Override public int read(byte[] b, int off, int len, long at) throws IOException {
            CountDownLatch wait = slow;
            try {
                if (wait != null) {
                    waiting.incrementAndGet();
                    wait.await();
                }
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
            if (closed) throw new IllegalStateException("닫힌 파일을 읽었다");
            byte[] d = item.data;
            int n = (int) Math.max(0, Math.min(len, d.length - at));
            if (n > 0) System.arraycopy(d, (int) at, b, off, n);
            return n;
        }

        @Override public int write(byte[] b, int off, int len, long at) throws IOException {
            if (at + len > MOST || at + len < 0) throw new NineError(27);
            synchronized (item) {
                if (item.data.length < at + len) item.data = java.util.Arrays.copyOf(item.data, (int) at + len);
                System.arraycopy(b, off, item.data, (int) at, len);
            }
            return len;
        }

        @Override public Attr attr() { return item.attr(); }

        @Override public void resize(long size) { item.data = java.util.Arrays.copyOf(item.data, (int) Math.min(size, MOST)); }

        @Override public void sync(boolean dataOnly) { synced.incrementAndGet(); }

        @Override public void close() {
            if (closed) throw new IllegalStateException("두 번 닫았다");
            closed = true;
            held.decrementAndGet();
        }
    }
}
