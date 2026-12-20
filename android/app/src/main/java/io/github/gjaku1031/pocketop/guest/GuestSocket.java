package io.github.gjaku1031.pocketop.guest;

import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.util.Log;

import java.io.File;
import java.io.IOException;

/**
 * 게스트의 프로그램이 앱에 붙는 파일 소켓 하나: 앱의 {@code files/.wayland-rt/<이름>} = 게스트의 {@code /run/pocketop/<이름>}.
 * 폴더가 앱 전용(0700)이라 앱의 uid 만 닿고, 붙은 쪽의 uid 를 한 번 더 본다. 연결마다 스레드 하나이고, 할 일이 끝나면 닫는다.
 */
public final class GuestSocket {
    /** 붙은 연결 하나를 맡는 쪽 */
    public interface Handler {
        /**
         * 연결 하나를 처리한다. 연결마다의 스레드에서 불리고, 돌아오면 소켓을 닫는다.
         *
         * @param s 붙은 소켓 (uid 는 이미 확인했다)
         * @throws IOException 주고받다 끊겼다 (로그만 남긴다)
         */
        void handle(LocalSocket s) throws IOException;
    }

    private final String tag;
    private final File path;
    private final Handler handler;
    private Thread thread;
    /** 묶은 소켓. 닫히면 듣는 소켓의 파일 설명자도 닫히므로 쥐고 있는다 */
    private LocalSocket bound;

    /**
     * 소켓을 정한다. 묶는 것은 {@link #start} 에서.
     *
     * @param tag     로그 태그
     * @param path    앱 쪽 소켓 파일 ({@code files/.wayland-rt/<이름>})
     * @param handler 연결마다 부를 것
     */
    public GuestSocket(String tag, File path, Handler handler) {
        this.tag = tag;
        this.path = path;
        this.handler = handler;
    }

    /** 여러 번 불러도 한 번 */
    public synchronized void start() {
        if (thread != null) return;
        thread = new Thread(this::serve, path.getName() + "-accept");
        thread.setDaemon(true);
        thread.start();
    }

    private void serve() {
        LocalServerSocket listen;
        try {
            File dir = path.getParentFile();
            if (dir != null) dir.mkdirs();
            // 지난 프로세스가 남긴 소켓 파일: 듣는 쪽이 없으니 지우고 새로 묶는다 (프로세스에 서버는 하나)
            if (path.exists() && !path.delete()) throw new IOException("옛 소켓 파일을 지우지 못함");
            LocalSocket s = bound = new LocalSocket(LocalSocket.SOCKET_STREAM);
            s.bind(new LocalSocketAddress(path.getPath(), LocalSocketAddress.Namespace.FILESYSTEM));
            // 파일 설명자로 만든 LocalServerSocket 이 listen 을 건다
            listen = new LocalServerSocket(s.getFileDescriptor());
        } catch (IOException e) {
            Log.w(tag, "소켓을 열지 못함: " + path, e);
            return;
        }
        Log.i(tag, path + " 열림 (게스트의 /run/pocketop/" + path.getName() + ")");
        while (true) {
            LocalSocket c;
            try {
                c = listen.accept();
            } catch (IOException e) {
                Log.w(tag, "받기 실패: 1초 쉼", e);
                try { Thread.sleep(1000); } catch (InterruptedException ie) { return; }
                continue;
            }
            Thread t = new Thread(() -> connection(c), path.getName() + "-conn");
            t.setDaemon(true);
            t.start();
        }
    }

    private void connection(LocalSocket c) {
        try (LocalSocket s = c) {
            int uid = s.getPeerCredentials().getUid();
            if (uid != android.os.Process.myUid()) {
                Log.w(tag, "다른 uid(" + uid + ")의 연결을 끊음");
                return;
            }
            handler.handle(s);
        } catch (IOException e) {
            Log.i(tag, "연결 끝", e);
        }
    }
}
