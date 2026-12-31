package io.github.gjaku1031.pocketop.guest;

import static io.github.gjaku1031.pocketop.guest.GuestNameLookupsTest.waitUntil;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 소켓 하나의 한살이 ({@link GuestNameServer}): 답, 붙은 쪽 확인, 끊는 상대, 소켓이 사라지거나 바뀌면 다시 열기,
 * rootfs 를 바꿔 넣는 사이에 빈 rootfs 를 만들지 않기, 실패하면 물러서며 다시 하기, 멈추기.
 * 안드로이드의 소켓은 흉내({@link FakePlatform})이고 잠금·파일은 진짜다. 훅 → 소켓의 길은 tools/hook-build/test/names-test.sh.
 */
class GuestNameServerTest {
    private static final int UID = 10_123;

    @TempDir File tmp;
    private File root;
    private FakePlatform platform;
    private final AtomicInteger asked = new AtomicInteger();
    private GuestNameServer server;
    private Thread thread;

    @BeforeEach
    void setUp() throws IOException {
        root = new File(tmp, "rootfs");
        makeRootfs(root);
        platform = new FakePlatform();
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        if (server != null) server.close();
        if (thread != null) thread.join(5000);
    }

    private static void makeRootfs(File r) throws IOException {
        assertTrue(new File(r, "run").mkdirs() && new File(r, "etc").mkdirs());
        Files.write(new File(r, "etc/hosts").toPath(),
                String.join("\n", "127.0.0.1 localhost", "::1 localhost ip6-localhost", "192.0.2.7 printer.example.com # 시험", "")
                        .getBytes(StandardCharsets.UTF_8));
    }

    private void start() {
        GuestNameLookups lookups = new GuestNameLookups(name -> {
            asked.incrementAndGet();
            List<byte[]> out = new ArrayList<>();
            if (name.equals("host.example.com")) out.add(new byte[]{(byte) 192, 0, 2, 10});
            return out;
        }, 4);
        server = new GuestNameServer(root, platform, lookups, 50, 200);
        thread = new Thread(server::run, "guest-names-test");
        thread.setDaemon(true);
        thread.start();
    }

    private File socket() { return new File(root, "run/nscd/socket"); }

    @Test
    void answersFromHostsThenAndroid() throws Exception {
        start();
        waitUntil(() -> server.binds() == 1);
        Reply r = ask("localhost", UID);
        assertEquals(1, r.found);
        assertArrayEquals(new byte[]{127, 0, 0, 1}, r.addresses.get(0));
        assertEquals(2, r.addresses.size(), "IPv4 와 IPv6");
        assertEquals(1, ask("printer.example.com", UID).found);
        assertEquals(0, asked.get(), "hosts 에 있는 이름은 안드로이드에 묻지 않는다");
        r = ask("host.example.com", UID);
        assertEquals(1, r.found);
        assertArrayEquals(new byte[]{(byte) 192, 0, 2, 10}, r.addresses.get(0));
        r = ask("nothing.example.com", UID);
        assertEquals(0, r.found);
        assertEquals(1, r.herrno, "HOST_NOT_FOUND: 훅은 EAI_NONAME");
        assertTrue(server.serves(root));
        assertFalse(server.serves(new File(tmp, "other")));
    }

    @Test
    void otherAppsAndHangingUpPeersGetNothing() throws Exception {
        start();
        waitUntil(() -> server.binds() == 1);
        assertNull(ask("host.example.com", UID + 1), "다른 uid 에는 답하지 않는다");
        FakeConnection cut = new FakeConnection(new byte[]{2, 0, 0}, UID);   // 머리도 다 보내기 전에 끊는다
        platform.connect(cut);
        assertTrue(cut.closed.await(5, TimeUnit.SECONDS));
        assertEquals(0, cut.out.size());
        assertEquals(0, asked.get());
    }

    @Test
    void reopensWhenTheSocketFileIsRemovedOrReplaced() throws Exception {
        start();
        waitUntil(() -> server.binds() == 1);
        assertTrue(socket().delete());   // 게스트에서 rm /run/nscd/socket
        waitUntil(() -> server.binds() == 2);
        assertEquals(1, ask("host.example.com", UID).found);
        assertTrue(socket().delete());
        Files.write(socket().toPath(), "not a socket".getBytes(StandardCharsets.UTF_8));   // 소켓이 아닌 파일 (nscd 꾸러미 등)
        waitUntil(() -> server.binds() == 3);
        assertTrue(platform.isSocket(socket()));
        assertEquals(1, ask("host.example.com", UID).found);
        assertEquals(3, platform.listens.get());
    }

    @Test
    void followsAReplacedRootfsWithoutCreatingOneInTheGap() throws Exception {
        start();
        waitUntil(() -> server.binds() == 1);
        File old = new File(tmp, "rootfs.old");
        assertTrue(root.renameTo(old));   // GuestInstall: 옛 rootfs 를 치우고
        Thread.sleep(400);
        assertFalse(root.exists(), "새 rootfs 가 들어갈 자리에 빈 rootfs 를 만들지 않는다");
        File fresh = new File(tmp, "rootfs.new");
        makeRootfs(fresh);
        assertTrue(fresh.renameTo(root));   // 새 rootfs 를 제자리에
        server.wake();   // 게스트를 띄우면 ensure 가 깨운다
        waitUntil(() -> server.binds() == 2 && platform.isSocket(socket()));
        assertTrue(new File(root, "run/nscd/.pocketop-names").exists());
        assertEquals(1, ask("host.example.com", UID).found);
    }

    @Test
    void retriesWhenListeningFailsAndStopsOnClose() throws Exception {
        platform.failures.set(3);
        start();
        waitUntil(() -> server.binds() == 1);
        assertEquals(4, platform.listens.get(), "실패한 셋 뒤 넷째에 연다");
        assertEquals(1, server.failuresLogged(), "실패가 이어지는 동안은 한 번만 적는다");
        assertEquals(1, ask("host.example.com", UID).found);
        server.close();
        thread.join(5000);
        assertFalse(thread.isAlive(), "close 뒤 스레드가 끝난다");
        assertFalse(server.serves(root));
    }

    // --- 흉내 ---

    private Reply ask(String name, int uid) throws Exception {
        byte[] key = (name + "\0").getBytes(StandardCharsets.UTF_8);
        ByteBuffer req = ByteBuffer.allocate(12 + key.length).order(ByteOrder.LITTLE_ENDIAN);
        req.putInt(2).putInt(14).putInt(key.length).put(key);
        FakeConnection c = new FakeConnection(req.array(), uid);
        platform.connect(c);
        assertTrue(c.closed.await(5, TimeUnit.SECONDS), "답하고 닫는다");
        byte[] out = c.out.toByteArray();
        if (out.length == 0) return null;
        ByteBuffer b = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN);
        Reply r = new Reply();
        assertEquals(2, b.getInt());
        r.found = b.getInt();
        int count = b.getInt();
        b.getInt();
        b.getInt();
        r.herrno = b.getInt();
        byte[] families = new byte[count];
        int at = out.length - count;
        System.arraycopy(out, at, families, 0, count);
        for (int i = 0; i < count; i++) {
            byte[] a = new byte[families[i] == 2 ? 4 : 16];
            b.get(a);
            r.addresses.add(a);
        }
        return r;
    }

    private static final class Reply {
        int found, herrno;
        final List<byte[]> addresses = new ArrayList<>();
    }

    private static final class FakeConnection implements GuestNameServer.Connection {
        final InputStream in;
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final int uid;
        final CountDownLatch closed = new CountDownLatch(1);

        FakeConnection(byte[] request, int uid) {
            in = new ByteArrayInputStream(request);
            this.uid = uid;
        }

        @Override public InputStream in() { return in; }
        @Override public OutputStream out() { return out; }
        @Override public int peerUid() { return uid; }
        @Override public void readTimeout(int ms) { }
        @Override public void close() { closed.countDown(); }
    }

    /** 소켓 파일은 빈 파일로 만들고, 그 inode 를 소켓으로 기억한다 */
    private static final class FakePlatform implements GuestNameServer.Platform {
        final Set<Long> socketInodes = ConcurrentHashMap.newKeySet();
        final AtomicInteger listens = new AtomicInteger();
        final AtomicInteger failures = new AtomicInteger();
        volatile FakeListening current;

        void connect(FakeConnection c) {
            waitUntil(() -> current != null && !current.closed);
            current.queue.add(c);
        }

        boolean isSocket(File f) {
            long[] id = identity(f);
            return id != null && id[2] == 1;
        }

        @Override public GuestNameServer.Listening listen(File socket) throws IOException {
            listens.incrementAndGet();
            if (failures.getAndDecrement() > 0) throw new IOException("흉내 낸 실패");
            if (socket.exists()) throw new IOException("EADDRINUSE");
            Files.write(socket.toPath(), new byte[0]);
            socketInodes.add((Long) Files.getAttribute(socket.toPath(), "unix:ino", LinkOption.NOFOLLOW_LINKS));
            FakeListening l = new FakeListening();
            current = l;
            return l;
        }

        @Override public long[] identity(File f) {
            try {
                long dev = (Long) Files.getAttribute(f.toPath(), "unix:dev", LinkOption.NOFOLLOW_LINKS);
                long ino = (Long) Files.getAttribute(f.toPath(), "unix:ino", LinkOption.NOFOLLOW_LINKS);
                return new long[]{dev, ino, socketInodes.contains(ino) && Files.isRegularFile(f.toPath()) && f.length() == 0 ? 1 : 0};
            } catch (IOException e) {
                return null;
            }
        }

        @Override public int myUid() { return UID; }
    }

    private static final class FakeListening implements GuestNameServer.Listening {
        final LinkedBlockingQueue<FakeConnection> queue = new LinkedBlockingQueue<>();
        volatile boolean closed;

        @Override public GuestNameServer.Connection accept(int timeoutMs) throws IOException {
            if (closed) throw new IOException("닫힘");
            try {
                FakeConnection c = queue.poll(timeoutMs, TimeUnit.MILLISECONDS);
                if (closed) throw new IOException("닫힘");
                return c;
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
        }

        @Override public void close() { closed = true; }
    }
}
