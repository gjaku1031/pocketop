package io.github.gjaku1031.pocketop.guest;

import android.util.Log;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 이름 찾기 소켓 하나의 한살이 ({@link GuestNames}): 잠금을 쥐고, 묶고, 받고, 잃으면 스스로 다시 연다. 안드로이드 API 는
 * {@link Platform} 뒤에 있다 (JVM 시험, 로그는 단위 시험에서 아무것도 하지 않는다).
 * <ul>
 *   <li>잠금: 앱의 프로세스 둘(메인, {@code :wayland})이 모두 게스트를 띄우므로 rootfs 의 잠금 파일을 쥔 쪽만 듣는다. 다른 쪽은
 *       잠금을 기다리다 쥔 프로세스가 끝나면 이어받는다.</li>
 *   <li>스스로 살피기: {@link #check} 마다 소켓 파일과 잠금 파일이 그대로인지 본다. 소켓 파일이 사라졌거나 바뀌었으면(게스트에서
 *       {@code rm}, nscd 꾸러미) 다시 묶고, 잠금 파일이 바뀌었으면(rootfs 를 통째로 바꿈) 새 잠금부터 다시 한다.</li>
 *   <li>실패하면 물러서며(1초에서 30초까지) 다시 한다. 다음 게스트 실행을 기다리지 않는다.</li>
 * </ul>
 * 묻는 이름과 주소는 로그에 남기지 않는다.
 */
final class GuestNameServer {
    /** 소켓을 묶고 받는 일과 파일의 정체. 안드로이드는 LocalSocket·Os.lstat, 시험은 흉내 */
    interface Platform {
        /**
         * 파일 소켓을 묶고 듣는다.
         * @param socket 묶을 자리 (없어야 한다)
         * @return 듣는 소켓
         * @throws IOException 묶지 못함
         */
        Listening listen(File socket) throws IOException;

        /**
         * 파일의 정체: 장치, inode, 그리고 소켓이면 1.
         * @param f 볼 파일
         * @return 세 값, 없으면 null
         */
        long[] identity(File f);

        /** @return 이 앱의 uid. 붙은 쪽이 다르면 답하지 않는다 */
        int myUid();
    }

    /** 듣는 소켓 */
    interface Listening extends Closeable {
        /**
         * 연결 하나를 받는다.
         * @param timeoutMs 이만큼만 기다린다
         * @return 연결, 그동안 없었으면 null
         * @throws IOException 듣는 소켓이 망가짐
         */
        Connection accept(int timeoutMs) throws IOException;
    }

    /** 받은 연결 */
    interface Connection extends Closeable {
        /** @return 읽는 쪽 */
        InputStream in() throws IOException;
        /** @return 쓰는 쪽 */
        OutputStream out() throws IOException;
        /** @return 붙은 쪽의 uid */
        int peerUid() throws IOException;
        /**
         * 읽기마다 기다리는 한도
         * @param ms 밀리초
         */
        void readTimeout(int ms) throws IOException;
    }

    private static final String TAG = "GuestNames";
    static final String DIR = "run/nscd";
    /** 리눅스 파일 소켓 이름의 한도 (끝의 NUL 을 빼고) */
    static final int MAX_PATH = 107;
    /**
     * 훅은 5초 기다린다 (guest_dns.h 의 SO_RCVTIMEO, patches/pocketop-names.patch). 그 전에 답을 보내야 쓸모가 있다: 받은 때부터 이만큼.
     * 안드로이드의 첫 물음은 느린 망에서 몇 초 걸린다 (glibc 의 DNS 기한도 5초)
     */
    static final long ANSWER_WITHIN_MS = 4500;
    /** 1바이트씩 흘리는 상대가 일꾼을 오래 쥐지 않게 */
    static final int READ_TIMEOUT_MS = 500;

    private final File root, dir, socket, lockFile;
    private final Platform platform;
    private final GuestNameLookups lookups;
    private final int checkMs;
    private final long maxBackoffMs;
    private final ThreadPoolExecutor answerers;
    private volatile boolean closed;
    private volatile boolean alive = true;
    private volatile int binds;
    private volatile int failuresLogged;
    /** close() 가 깨우려고 닫는 것들 */
    private volatile RandomAccessFile owner;
    private volatile Listening listening;
    private final Object nap = new Object();

    /**
     * @param root rootfs
     * @param platform 소켓과 파일
     * @param lookups 안드로이드에 묻는 일
     * @param checkMs 받기를 기다리다 소켓·잠금 파일이 그대로인지 보는 간격
     * @param maxBackoffMs 실패한 뒤 다시 할 때까지 가장 오래 쉬는 시간
     */
    GuestNameServer(File root, Platform platform, GuestNameLookups lookups, int checkMs, long maxBackoffMs) {
        this.root = root;
        this.platform = platform;
        this.lookups = lookups;
        this.checkMs = checkMs;
        this.maxBackoffMs = maxBackoffMs;
        dir = new File(root, DIR);
        socket = new File(dir, "socket");
        lockFile = new File(dir, ".pocketop-names");
        // 연결을 읽고 답을 기다리는 쪽. 기다림은 기한까지라 오래 쥐지 않는다. 넘치면 닫는다 (훅에는 "잠깐 실패")
        answerers = new ThreadPoolExecutor(16, 16, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(64), r -> {
            Thread t = new Thread(r, "guest-names-answer");
            t.setDaemon(true);
            return t;
        }, new ThreadPoolExecutor.AbortPolicy());
        answerers.allowCoreThreadTimeOut(true);
    }

    /** @return 이 rootfs 의 것이고 아직 돌고 있나 (스레드가 끝났으면 false) */
    boolean serves(File r) { return alive && !closed && r.equals(root); }

    /** @return 소켓을 묶은 횟수 (시험용) */
    int binds() { return binds; }

    /** @return 실패를 로그에 적은 횟수 (시험용): 실패가 이어지는 동안은 한 번만 적는다 */
    int failuresLogged() { return failuresLogged; }

    /** 실패한 뒤 쉬는 중이면 곧바로 다시 하게 한다 (게스트를 띄울 때: rootfs 를 바꿔 넣은 뒤 30초를 기다리지 않게) */
    void wake() {
        synchronized (nap) { nap.notifyAll(); }
    }

    /** 스레드의 본체. {@link #close} 까지 돈다 */
    void run() {
        long first = Math.min(1000, maxBackoffMs), backoff = first;
        boolean failing = false;
        try {
            while (!closed) {
                try {
                    if (serveWithLock()) {
                        backoff = first;
                        failing = false;
                    } else {
                        // 묶기 전에 잠금 파일이 바뀌었다 (rootfs 를 바꿔 넣는 중): 조금 쉬고 새 잠금부터
                        sleep(backoff);
                        backoff = Math.min(backoff * 2, maxBackoffMs);
                    }
                } catch (IOException | RuntimeException e) {
                    // RuntimeException 도: 이 스레드에서 새면 앱이 죽는다
                    if (closed) break;
                    if (!failing) warn("이름 찾기 소켓을 열지 못함: 다시 한다 (그동안 게스트의 이름 찾기는 hosts 와 localhost 만 된다)", e);
                    failing = true;
                    sleep(backoff);
                    backoff = Math.min(backoff * 2, maxBackoffMs);
                }
            }
        } finally {
            alive = false;
            closeQuietly(listening);
            closeQuietly(owner);
            answerers.shutdown();
        }
    }

    /**
     * 잠금을 쥐고, 잠금 파일이 그대로인 동안 소켓을 묶어 듣는다. 잠금 파일이 바뀌면 돌아간다 (새 잠금부터).
     * @return 한 번이라도 묶었나
     */
    private boolean serveWithLock() throws IOException {
        if (socket.getPath().getBytes(StandardCharsets.UTF_8).length > MAX_PATH) throw new IOException("소켓 경로가 너무 김");
        boolean served = false;
        mkdir();
        try (RandomAccessFile o = new RandomAccessFile(lockFile, "rw")) {
            owner = o;
            if (closed) return false;
            long[] lockId = platform.identity(lockFile);
            // 다른 프로세스가 듣고 있으면 여기서 그 프로세스가 끝날 때까지 기다린다. close() 가 o 를 닫으면 풀린다
            FileLock lock = o.getChannel().lock();
            try {
                while (!closed && same(platform.identity(lockFile), lockId)) {
                    // 지난 프로세스가 남긴 소켓 파일이나 바뀐 것: 듣는 쪽이 없다 (잠금을 쥐었으므로)
                    if (socket.exists() && !socket.delete()) throw new IOException("옛 소켓 파일을 지우지 못함");
                    mkdir();
                    try (Listening l = platform.listen(socket)) {
                        listening = l;
                        long[] socketId = platform.identity(socket);
                        binds++;
                        served = true;
                        info(binds == 1 ? "이름 찾기 소켓 열림: 게스트의 /" + DIR + "/socket"
                                : "이름 찾기 소켓이 사라지거나 바뀌어 다시 열었다");
                        serve(l, socketId, lockId);
                    } finally {
                        listening = null;
                    }
                }
            } finally {
                if (lock.isValid()) lock.release();
            }
        } finally {
            owner = null;
        }
        return served;
    }

    /**
     * run/nscd 만 만든다. rootfs 나 run/ 은 만들지 않는다: rootfs 를 바꿔 넣는 사이(GuestInstall 의 rename 둘 사이)에 빈 rootfs 를
     * 만들면 새 rootfs 가 제자리에 들어가지 못한다
     */
    private void mkdir() throws IOException {
        if (!dir.isDirectory() && !dir.mkdir() && !dir.isDirectory()) throw new IOException("폴더를 만들지 못함: " + dir);
    }

    /** 소켓·잠금 파일이 그대로인 동안 받는다 */
    private void serve(Listening l, long[] socketId, long[] lockId) throws IOException {
        while (!closed) {
            Connection c = l.accept(checkMs);
            if (c == null) {
                if (!still(socketId, lockId)) return;
                continue;
            }
            long accepted = System.nanoTime();
            try {
                answerers.execute(() -> answer(c, accepted));
            } catch (RejectedExecutionException e) {
                closeQuietly(c);
            }
            // 바쁠 때도 살핀다 (받기가 늘 바로 돌아오면 위의 빈 받기가 오지 않는다)
            if (!still(socketId, lockId)) return;
        }
    }

    private boolean still(long[] socketId, long[] lockId) {
        long[] now = platform.identity(socket);
        return same(now, socketId) && now[2] == 1 && same(platform.identity(lockFile), lockId);
    }

    private void answer(Connection c, long accepted) {
        try (Connection s = c) {
            if (s.peerUid() != platform.myUid()) return;
            s.readTimeout(READ_TIMEOUT_MS);
            long deadline = accepted + TimeUnit.MILLISECONDS.toNanos(ANSWER_WITHIN_MS);
            // 줄에서 기다리는 사이 훅이 떠났다: 묻지 않는다
            if (System.nanoTime() >= deadline) return;
            byte[] reply = GuestNameProtocol.respond(new DataInputStream(s.in()), (name, size) -> find(name, size, deadline));
            if (reply != null) s.out().write(reply);
        } catch (IOException | RuntimeException e) {
            // 묻는 쪽이 먼저 닫을 수 있다. 이름과 주소는 로그에 남기지 않는다
        }
    }

    private List<byte[]> find(String name, int addressSize, long deadline) {
        File hosts = new File(root, "etc/hosts");
        try {
            List<byte[]> local = GuestNameProtocol.localAddresses(Files.readAllLines(hosts.toPath(), StandardCharsets.UTF_8), name, addressSize);
            if (local != null) return local;
        } catch (IOException | RuntimeException e) {
            // hosts 가 없거나 읽을 수 없다: 안드로이드에 묻는다
        }
        return lookups.find(name, deadline);
    }

    /** 멈춘다. 기다리는 잠금과 받기를 깨운다. 막히지 않는다 */
    void close() {
        closed = true;
        wake();
        closeQuietly(listening);
        closeQuietly(owner);
    }

    private static void info(String line) { Log.i(TAG, line); }

    private void warn(String line, Throwable e) {
        Log.w(TAG, line, e);
        failuresLogged++;
    }

    private static boolean same(long[] a, long[] b) { return a != null && b != null && a[0] == b[0] && a[1] == b[1]; }

    private static void closeQuietly(Closeable c) {
        if (c == null) return;
        try { c.close(); } catch (IOException | RuntimeException ignored) { }
    }

    private void sleep(long ms) {
        synchronized (nap) {
            if (closed) return;
            try { nap.wait(ms); } catch (InterruptedException e) { closed = true; }
        }
    }
}
