package io.github.gjaku1031.pocketop.guest;

import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;

/**
 * 게스트의 프로그램이 앱에 붙는 유닉스 소켓 하나. 붙은 쪽의 uid 가 앱과 같은지 본다. 연결마다 스레드 하나이고, 할 일이 끝나면 닫는다.
 * <ul>
 * <li>파일 소켓: 앱의 {@code files/.wayland-rt/<이름>} = 게스트의 {@code /run/pocketop/<이름>}. 폴더가 앱 전용(0700)이라 앱의 uid 만 닿는다.</li>
 * <li>abstract 소켓: 폰의 다른 앱도 붙을 수 있어 uid 가 다르면 거절한다고 말하고 끊는다.</li>
 * </ul>
 */
final class GuestSocket {
    private final String tag;
    /** 파일 소켓의 파일. abstract 면 null */
    private final File path;
    /** 로그와 스레드에 쓸 이름 */
    private final String name;
    private final Supplier<String> refusal;
    private final GuestStream.Handler handler;
    private Thread thread;
    /** 묶은 소켓. 닫히면 듣는 소켓의 파일 설명자도 닫히므로 쥐고 있는다 */
    private LocalSocket bound;

    private GuestSocket(String tag, File path, String name, Supplier<String> refusal, GuestStream.Handler handler) {
        this.tag = tag;
        this.path = path;
        this.name = name;
        this.refusal = refusal;
        this.handler = handler;
    }

    /**
     * 파일 소켓을 정한다. 묶는 것은 {@link #start} 에서.
     *
     * @param path 앱 쪽 소켓 파일 ({@code files/.wayland-rt/<이름>})
     */
    static GuestSocket file(String tag, File path, GuestStream.Handler handler) {
        return new GuestSocket(tag, path, path.getName(), null, handler);
    }

    /**
     * abstract 소켓을 정한다. 묶는 것은 {@link #start} 에서.
     *
     * @param name    이름 (게스트에서는 "\0이름")
     * @param refusal 다른 앱이 붙었을 때 하고 끊을 말
     */
    static GuestSocket named(String tag, String name, Supplier<String> refusal, GuestStream.Handler handler) {
        return new GuestSocket(tag, null, name, refusal, handler);
    }

    /** 여러 번 불러도 한 번 */
    synchronized void start() {
        if (thread != null) return;
        thread = new Thread(this::serve, name + "-accept");
        thread.setDaemon(true);
        thread.start();
    }

    private LocalServerSocket listen() throws IOException {
        if (path == null) return new LocalServerSocket(name);
        File dir = path.getParentFile();
        if (dir != null) dir.mkdirs();
        // 지난 프로세스가 남긴 소켓 파일: 듣는 쪽이 없으니 지우고 새로 묶는다 (프로세스에 서버는 하나)
        if (path.exists() && !path.delete()) throw new IOException("옛 소켓 파일을 지우지 못함");
        LocalSocket s = bound = new LocalSocket(LocalSocket.SOCKET_STREAM);
        s.bind(new LocalSocketAddress(path.getPath(), LocalSocketAddress.Namespace.FILESYSTEM));
        // 파일 설명자로 만든 LocalServerSocket 이 listen 을 건다
        return new LocalServerSocket(s.getFileDescriptor());
    }

    private void serve() {
        String shown = path == null ? "@" + name : path.getPath();
        LocalServerSocket listen;
        try {
            listen = listen();
        } catch (IOException e) {
            Log.w(tag, "소켓을 열지 못함: " + shown, e);
            return;
        }
        Log.i(tag, shown + " 열림" + (path == null ? "" : " (게스트의 /run/pocketop/" + name + ")"));
        while (true) {
            LocalSocket c;
            try {
                c = listen.accept();
            } catch (IOException e) {
                // 받기가 계속 실패하면(소켓이 망가짐 등) 바로 다시 돌지 않게 잠깐 쉰다: 로그와 CPU 가 넘치지 않게
                Log.w(tag, "받기 실패: 1초 쉼", e);
                try { Thread.sleep(1000); } catch (InterruptedException ie) { return; }
                continue;
            }
            Thread t = new Thread(() -> connection(c), name + "-conn");
            t.setDaemon(true);
            t.start();
        }
    }

    private void connection(LocalSocket c) {
        try (LocalSocket s = c) {
            int uid = s.getPeerCredentials().getUid();
            if (uid != android.os.Process.myUid()) {
                Log.w(tag, "다른 uid(" + uid + ")의 연결을 끊음");
                if (refusal != null) s.getOutputStream().write((refusal.get() + "\n").getBytes(StandardCharsets.UTF_8));
                return;
            }
            handler.handle(new Stream(s));
        } catch (IOException e) {
            Log.i(tag, "연결 끝", e);
        }
    }

    /** 붙은 소켓 하나 */
    private record Stream(LocalSocket s) implements GuestStream {
        @Override public InputStream in() throws IOException { return s.getInputStream(); }
        @Override public OutputStream out() throws IOException { return s.getOutputStream(); }
        @Override public void readTimeout(int ms) throws IOException { s.setSoTimeout(ms); }
        @Override public void endOutput() throws IOException { s.shutdownOutput(); }
        @Override public void endInput() throws IOException { s.shutdownInput(); }
        @Override public ParcelFileDescriptor duplicate() throws IOException { return ParcelFileDescriptor.dup(s.getFileDescriptor()); }
        @Override public void close() throws IOException { s.close(); }
    }
}
