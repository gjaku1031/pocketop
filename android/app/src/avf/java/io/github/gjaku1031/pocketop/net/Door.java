package io.github.gjaku1031.pocketop.net;

import android.util.Log;

import io.github.gjaku1031.pocketop.pacesetter.OwnPorts;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.function.Consumer;

/** 폰에서 듣는 포트 하나. 닫으면 새 연결만 받지 않고, 이미 넘긴 연결은 그대로다 */
final class Door implements Closeable {
    /** 파일 디스크립터가 모자라 받지 못했을 때 쉬는 시간 (ms) */
    private static final int REST_MS = 200;

    private static final int CLOSE_MS = 1_000;

    private final int phone;
    /** 우분투의 포트 */
    final int guest;
    /** 바깥에서도 받는다 */
    final boolean outside;
    private final ServerSocket server;
    private final Thread listener;

    /**
     * 듣기 시작한다.
     *
     * @param phone   폰의 포트
     * @param guest   우분투의 포트
     * @param outside 바깥에서도 받을지. 거짓이면 {@code 127.0.0.1} 에서만 듣는다
     * @param to      받은 연결을 넘길 곳. 바로 돌아와야 한다
     * @throws IOException 이미 쓰는 포트이거나, 폰의 무선 디버깅이 쓰던 번호
     */
    Door(int phone, int guest, boolean outside, Consumer<Socket> to) throws IOException {
        this.phone = phone;
        this.guest = guest;
        this.outside = outside;
        server = new ServerSocket();
        try {
            server.setReuseAddress(true);   // 막 닫은 문의 연결이 남아 있어도 다시 연다
            server.bind(outside ? new InetSocketAddress(phone) : new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), phone));
            if (!OwnPorts.INSTANCE.open(phone)) throw new IOException("무선 디버깅이 쓰던 번호: " + phone);
        } catch (IOException e) {
            server.close();
            throw e;
        }
        listener = new Thread(() -> accept(to), "pocketop-port-" + phone);
        listener.setDaemon(true);
        listener.start();
    }

    private void accept(Consumer<Socket> to) {
        while (!server.isClosed()) {
            try {
                to.accept(server.accept());
            } catch (IOException e) {
                if (server.isClosed()) return;
                Log.w(PhonePorts.TAG, "연결을 받지 못함", e);
                try {
                    Thread.sleep(REST_MS);
                } catch (InterruptedException stop) {
                    return;
                }
            }
        }
    }

    /** 번호가 정말 빌 때까지 기다린다: 받던 스레드가 깨어나야 커널이 놓고, 그 전에는 같은 번호로 새 문을 열 수 없다 */
    @Override public void close() {
        try {
            server.close();
            listener.join(CLOSE_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            Log.w(PhonePorts.TAG, "포트를 닫지 못함", e);
        } finally {
            OwnPorts.INSTANCE.close(phone);
        }
    }
}
