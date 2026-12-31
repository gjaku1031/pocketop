package io.github.gjaku1031.pocketop.net;

import android.util.Log;

import io.github.gjaku1031.pocketop.relay.RelayLink;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;

/** 폰의 소켓과 우분투의 연결을 잇는다 */
final class Pipe {
    private static final int BUFFER = 64 << 10;

    private Pipe() { }

    /**
     * 두 연결을 끝까지 잇고 둘 다 닫는다. 한쪽이 "다 보냈다" 고 해도 다른 쪽은 이어진다.
     *
     * @param s     폰의 소켓
     * @param guest 우분투의 연결. {@code output().close()} 로 보내기만 끝낼 수 있는 것
     * @param first 우분투에서 이미 읽은 것. 폰 쪽으로 먼저 보낸다
     * @throws IOException 도중에 끊김
     */
    static void join(Socket s, RelayLink guest, byte[] first) throws IOException {
        try (s; guest) {
            Thread up = new Thread(() -> {
                try {
                    copy(s.getInputStream(), guest.output());
                    guest.output().close();
                } catch (IOException e) {
                    shut(guest);
                    cut(s);
                }
            }, "pocketop-net-up");
            up.setDaemon(true);
            up.start();
            s.getOutputStream().write(first);
            try {
                copy(guest.input(), s.getOutputStream());
            } catch (IOException e) {
                cut(s);
                throw e;
            }
            s.shutdownOutput();
            up.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 도중에 끊긴 것이 상대에게 다 받은 것으로 보이지 않게 닫는다 (RST) */
    private static void cut(Socket s) {
        try {
            s.setSoLinger(true, 0);
        } catch (IOException ignored) {
            // 이미 닫혔다
        }
        shut(s);
    }

    private static void copy(InputStream from, OutputStream to) throws IOException {
        byte[] b = new byte[BUFFER];
        for (int n; (n = from.read(b)) >= 0; ) to.write(b, 0, n);
    }

    /**
     * 닫는다. 닫다가 난 실패로 바뀌는 것은 없다.
     *
     * @param c 닫을 것
     */
    static void shut(Closeable c) {
        try {
            c.close();
        } catch (IOException e) {
            Log.i(PhonePorts.TAG, "닫다가: " + e);
        }
    }
}
