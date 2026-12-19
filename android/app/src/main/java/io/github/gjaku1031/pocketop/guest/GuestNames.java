package io.github.gjaku1031.pocketop.guest;

import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import android.util.Log;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 게스트 프로그램의 이름 찾기(getaddrinfo·gethostbyname)를 안드로이드에 맡기는 소켓: rootfs 의 {@code run/nscd/socket}.
 * <p>
 * 게스트 훅(DroidDeck 고정 commit, #4013 부터)은 이름을 DNS 서버에 직접 묻지 않고 이 소켓에 glibc nscd 프로토콜로 묻는다.
 * 소켓이 없으면 모든 이름이 "잠깐 실패"(EAI_AGAIN)다. 안드로이드가 망·VPN·비공개 DNS 를 고르므로 Tailscale 이름도 풀린다.
 * resolv.conf 는 그대로 둔다: 그것을 직접 읽는 프로그램(dig, 자체 해석기를 쓰는 프로그램)은 전처럼 그 서버에 묻는다.
 * <p>
 * 앱의 프로세스 둘(메인, {@code :wayland})이 모두 게스트를 띄우므로 잠금 파일로 하나만 듣는다. 다른 쪽은 잠금을 기다리다
 * 쥔 프로세스가 끝나면 이어받는다. 묻는 이름과 주소는 로그에 남기지 않는다.
 * 짜임은 DroidDeck 의 {@code runtime/GuestNameService.kt} (main {@code 4e33cc20e}, GPL-3.0)를 따랐다. 답은 {@link GuestNameProtocol}.
 */
public final class GuestNames {
    private GuestNames() { }

    private static final String TAG = "GuestNames";
    static final String DIR = "run/nscd";
    private static final int TIMEOUT_MS = 1500;
    /** 리눅스 파일 소켓 이름의 한도 (끝의 NUL 을 빼고) */
    private static final int MAX_PATH = 107;
    private static final ThreadPoolExecutor WORKERS = new ThreadPoolExecutor(4, 4, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16), r -> {
                Thread t = new Thread(r, "guest-names-lookup");
                t.setDaemon(true);
                return t;
            }, new ThreadPoolExecutor.AbortPolicy());
    static { WORKERS.allowCoreThreadTimeOut(true); }

    private static Server current;

    /**
     * 듣고 있거나 이어받으려고 기다리게 한다. 게스트를 띄울 때마다 부른다 ({@link LinuxRuntime#prepare}): 싸고,
     * rootfs 가 통째로 바뀌었거나 누가 소켓 파일을 지웠으면 새로 연다.
     */
    public static synchronized void ensure(File root) {
        if (current != null && current.still(root)) return;
        if (current != null) current.close();
        current = new Server(root);
        Thread t = new Thread(current::run, "guest-names");
        t.setDaemon(true);
        t.start();
    }

    /** 파일의 장치와 inode, 없으면 null */
    private static long[] identity(File f) {
        try {
            StructStat st = Os.lstat(f.getPath());
            return new long[]{st.st_dev, st.st_ino, st.st_mode};
        } catch (ErrnoException e) {
            return null;
        }
    }

    private static boolean same(long[] a, long[] b) { return a != null && b != null && a[0] == b[0] && a[1] == b[1]; }

    private static final class Server {
        final File root, dir, socket, lockFile;
        private volatile boolean closed;
        /** 연 잠금 파일. 쥐기 전에도(기다리는 동안) 채운다: rootfs 가 바뀌어 다른 파일이 됐는지 본다 */
        private volatile long[] lockId;
        /** 묶은 소켓 파일. 듣기 시작한 뒤에만 */
        private volatile long[] socketId;
        private RandomAccessFile owner;
        private FileLock lock;
        private LocalSocket bound;
        private LocalServerSocket listen;

        Server(File root) {
            this.root = root;
            dir = new File(root, DIR);
            socket = new File(dir, "socket");
            lockFile = new File(dir, ".pocketop-names");
        }

        /** 아직 쓸 만한가: 같은 rootfs 에서 듣고 있고 소켓 파일이 그대로이거나, 같은 잠금 파일을 기다리는 중 */
        boolean still(File r) {
            if (closed || !r.equals(root)) return false;
            if (socketId != null) {
                long[] now = identity(socket);
                return same(now, socketId) && OsConstants.S_ISSOCK((int) now[2]);
            }
            return lockId == null || same(identity(lockFile), lockId);
        }

        void run() {
            try {
                if (socket.getPath().getBytes(StandardCharsets.UTF_8).length > MAX_PATH) throw new IOException("소켓 경로가 너무 김");
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("폴더를 만들지 못함: " + dir);
                RandomAccessFile o;
                synchronized (this) {
                    if (closed) return;
                    o = owner = new RandomAccessFile(lockFile, "rw");
                }
                lockId = identity(lockFile);
                // 다른 프로세스가 듣고 있으면 여기서 그 프로세스가 끝날 때까지 기다린다. close() 가 채널을 닫으면 풀린다
                FileLock l = o.getChannel().lock();
                synchronized (this) {
                    lock = l;
                    if (closed) return;
                    // 기다리는 사이 rootfs 가 통째로 바뀌었다: 지운 트리의 잠금이다. 새 rootfs 는 다음 ensure 가 맡는다
                    // (그대로 가면 다른 프로세스가 새로 묶은 소켓을 지운다)
                    if (!same(identity(lockFile), lockId)) return;
                    // 지난 프로세스가 남긴 소켓 파일: 듣는 쪽이 없다 (잠금을 쥐었으므로)
                    if (socket.exists() && !socket.delete()) throw new IOException("옛 소켓 파일을 지우지 못함");
                    bound = new LocalSocket(LocalSocket.SOCKET_STREAM);
                    bound.bind(new LocalSocketAddress(socket.getPath(), LocalSocketAddress.Namespace.FILESYSTEM));
                    listen = new LocalServerSocket(bound.getFileDescriptor());
                    socketId = identity(socket);
                }
                Log.i(TAG, "이름 찾기 소켓 열림: 게스트의 /" + DIR + "/socket");
                LocalServerSocket l2;
                LocalSocket b;
                synchronized (this) {
                    if (closed) return;
                    l2 = listen;
                    b = bound;
                }
                serve(l2, b);
            } catch (IOException | RuntimeException e) {
                // RuntimeException 도: 이 스레드에서 새면 앱이 죽는다
                if (!closed) Log.w(TAG, "이름 찾기 소켓을 열지 못함: 게스트의 이름 찾기가 실패한다", e);
            } finally {
                close();
            }
        }

        /** close() 가 필드를 비워도 여기서는 쥔 것을 쓴다 (이 스레드의 예외는 앱을 죽인다) */
        private void serve(LocalServerSocket l, LocalSocket b) {
            int wait = 50;
            while (!closed) {
                LocalSocket c;
                try {
                    c = l.accept();
                } catch (IOException e) {
                    java.io.FileDescriptor fd = b.getFileDescriptor();
                    if (closed || fd == null || !fd.valid()) return;
                    if (wait == 50) Log.w(TAG, "받기 실패: 다시 한다", e);
                    try { Thread.sleep(wait); } catch (InterruptedException ie) { return; }
                    wait = Math.min(wait * 2, 1000);
                    continue;
                }
                wait = 50;
                try {
                    WORKERS.execute(() -> answer(c));
                } catch (RejectedExecutionException e) {
                    quietly(c);
                }
            }
        }

        private void answer(LocalSocket c) {
            try (LocalSocket s = c) {
                if (s.getPeerCredentials().getUid() != android.os.Process.myUid()) return;
                s.setSoTimeout(TIMEOUT_MS);
                byte[] reply = GuestNameProtocol.respond(new DataInputStream(s.getInputStream()), this::find);
                if (reply != null) s.getOutputStream().write(reply);
            } catch (IOException | RuntimeException e) {
                // 묻는 쪽이 먼저 닫을 수 있다. 이름과 주소는 로그에 남기지 않는다
            }
        }

        private List<byte[]> find(String name, int addressSize) {
            File hosts = new File(root, "etc/hosts");
            try {
                List<byte[]> local = GuestNameProtocol.localAddresses(Files.readAllLines(hosts.toPath(), StandardCharsets.UTF_8), name, addressSize);
                if (local != null) return local;
            } catch (IOException e) {
                // hosts 가 없거나 읽을 수 없다: 안드로이드에 묻는다
            }
            try {
                List<byte[]> out = new ArrayList<>();
                for (InetAddress a : InetAddress.getAllByName(name)) out.add(a.getAddress());
                return out;
            } catch (UnknownHostException e) {
                return GuestNameProtocol.definitiveMiss(e) ? new ArrayList<>() : null;
            }
        }

        synchronized void close() {
            if (closed && owner == null) return;
            closed = true;
            // 오래된 안드로이드에서는 듣는 소켓을 닫아도 accept 가 깨지 않는다: 묶은 소켓을 먼저 shutdown
            if (bound != null && bound.getFileDescriptor() != null) {
                try { Os.shutdown(bound.getFileDescriptor(), OsConstants.SHUT_RDWR); } catch (ErrnoException ignored) { }
            }
            if (listen != null) { try { listen.close(); } catch (IOException ignored) { } }
            if (bound != null) quietly(bound);
            if (lock != null) { try { lock.release(); } catch (IOException ignored) { } }
            if (owner != null) { try { owner.close(); } catch (IOException ignored) { } }
            listen = null;
            bound = null;
            lock = null;
            owner = null;
        }

        private static void quietly(LocalSocket s) {
            try { s.close(); } catch (IOException ignored) { }
        }
    }
}
