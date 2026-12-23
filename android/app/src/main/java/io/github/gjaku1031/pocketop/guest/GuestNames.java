package io.github.gjaku1031.pocketop.guest;

import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.system.StructStat;

import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

/**
 * 게스트 프로그램의 이름 찾기(getaddrinfo·gethostbyname)를 안드로이드에 맡기는 소켓: rootfs 의 {@code run/nscd/socket}.
 * <p>
 * 게스트 훅은 rootfs 의 /etc/hosts 를 먼저 보고 (DroidDeck #4466, /etc/nsswitch.conf 의 차례대로), 없는 이름은 DNS 서버에 직접 묻지 않고
 * 이 소켓에 glibc nscd 프로토콜로 묻는다 (DroidDeck #4013). 소켓이 없으면 {@code localhost} 만 스스로 답하고
 * (tools/hook-build/pocketop/names.c) 나머지는 "잠깐 실패"(EAI_AGAIN)다. 안드로이드가 망·VPN·비공개 DNS 를 고르므로 Tailscale 이름도 풀린다.
 * resolv.conf 는 그대로 둔다: 그것을 직접 읽는 프로그램(dig, 자체 해석기를 쓰는 프로그램)은 전처럼 그 서버에 묻는다.
 * <p>
 * 잠금·스스로 다시 열기는 {@link GuestNameServer}, 안드로이드에 묻기를 밀리지 않게 나누는 것은 {@link GuestNameLookups},
 * 답은 {@link GuestNameProtocol}. 여기는 안드로이드의 소켓과 파일을 잇는다. 묻는 이름과 주소는 로그에 남기지 않는다.
 * 짜임은 DroidDeck 의 {@code runtime/GuestNameService.kt} (main {@code 4e33cc20e}, GPL-3.0)를 따랐다.
 */
public final class GuestNames {
    private GuestNames() { }

    /** 받기를 기다리다 소켓 파일이 그대로인지 보는 간격. 누가 지우면 이만큼 안에 다시 연다 */
    private static final int CHECK_MS = 1000;
    private static final long MAX_BACKOFF_MS = 30_000;
    private static final GuestNameLookups LOOKUPS = new GuestNameLookups(GuestNames::resolve, GuestNameLookups.MAX_LOOKUPS);

    private static GuestNameServer current;

    /**
     * 듣고 있거나 이어받으려고 기다리게 한다. 게스트를 띄울 때마다 부른다 ({@link LinuxRuntime#prepare}): 싸고 막히지 않는다.
     * 소켓이 사라지거나 rootfs 가 통째로 바뀌면 듣는 쪽이 스스로 알아채 다시 열므로, 여기는 rootfs 가 다른 곳이 됐거나
     * 듣는 스레드가 끝났을 때만 새로 띄운다. 실패해 쉬는 중이면 곧바로 다시 하게 깨운다.
     * @param root 게스트 rootfs
     */
    public static synchronized void ensure(File root) {
        if (current != null && current.serves(root)) {
            current.wake();
            return;
        }
        if (current != null) current.close();
        current = new GuestNameServer(root, new AndroidPlatform(), LOOKUPS, CHECK_MS, MAX_BACKOFF_MS);
        Thread t = new Thread(current::run, "guest-names");
        t.setDaemon(true);
        t.start();
    }

    private static List<byte[]> resolve(String name) {
        try {
            List<byte[]> out = new ArrayList<>();
            for (InetAddress a : InetAddress.getAllByName(name)) out.add(a.getAddress());
            return out;
        } catch (UnknownHostException e) {
            return GuestNameLookups.failed(e);
        }
    }

    private static final class AndroidPlatform implements GuestNameServer.Platform {
        @Override public GuestNameServer.Listening listen(File socket) throws IOException {
            LocalSocket bound = new LocalSocket(LocalSocket.SOCKET_STREAM);
            try {
                bound.bind(new LocalSocketAddress(socket.getPath(), LocalSocketAddress.Namespace.FILESYSTEM));
                return new AndroidListening(bound, new LocalServerSocket(bound.getFileDescriptor()));
            } catch (IOException | RuntimeException e) {
                try { bound.close(); } catch (IOException ignored) { }
                throw e;
            }
        }

        @Override public long[] identity(File f) {
            try {
                StructStat st = Os.lstat(f.getPath());
                return new long[]{st.st_dev, st.st_ino, OsConstants.S_ISSOCK(st.st_mode) ? 1 : 0};
            } catch (ErrnoException e) {
                return null;
            }
        }

        @Override public int myUid() { return android.os.Process.myUid(); }
    }

    private static final class AndroidListening implements GuestNameServer.Listening {
        private final LocalSocket bound;
        private final LocalServerSocket server;
        private volatile boolean closed;

        AndroidListening(LocalSocket bound, LocalServerSocket server) {
            this.bound = bound;
            this.server = server;
        }

        @Override public GuestNameServer.Connection accept(int timeoutMs) throws IOException {
            FileDescriptor fd = bound.getFileDescriptor();
            if (closed || fd == null || !fd.valid()) throw new IOException("닫힌 소켓");
            StructPollfd p = new StructPollfd();
            p.fd = fd;
            p.events = (short) OsConstants.POLLIN;
            try {
                if (Os.poll(new StructPollfd[]{p}, timeoutMs) == 0) return null;
            } catch (ErrnoException e) {
                if (e.errno == OsConstants.EINTR) return null;
                throw new IOException(e);
            }
            if (closed) throw new IOException("닫힌 소켓");
            if ((p.revents & (OsConstants.POLLERR | OsConstants.POLLHUP | OsConstants.POLLNVAL)) != 0
                    && (p.revents & OsConstants.POLLIN) == 0) throw new IOException("듣는 소켓이 망가짐");
            return new AndroidConnection(server.accept());
        }

        @Override public void close() {
            closed = true;
            // 오래된 안드로이드에서는 듣는 소켓을 닫아도 accept 가 깨지 않는다: 묶은 소켓을 먼저 shutdown
            FileDescriptor fd = bound.getFileDescriptor();
            if (fd != null && fd.valid()) {
                try { Os.shutdown(fd, OsConstants.SHUT_RDWR); } catch (ErrnoException ignored) { }
            }
            try { server.close(); } catch (IOException ignored) { }
            try { bound.close(); } catch (IOException ignored) { }
        }
    }

    private static final class AndroidConnection implements GuestNameServer.Connection {
        private final LocalSocket s;

        AndroidConnection(LocalSocket s) { this.s = s; }

        @Override public InputStream in() throws IOException { return s.getInputStream(); }
        @Override public OutputStream out() throws IOException { return s.getOutputStream(); }
        @Override public int peerUid() throws IOException { return s.getPeerCredentials().getUid(); }
        @Override public void readTimeout(int ms) throws IOException { s.setSoTimeout(ms); }
        @Override public void close() throws IOException { s.close(); }
    }
}
