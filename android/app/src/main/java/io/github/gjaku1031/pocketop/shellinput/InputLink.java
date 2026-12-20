package io.github.gjaku1031.pocketop.shellinput;

import io.github.gjaku1031.pocketop.connectrace.DoorAuth;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Arrays;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntSupplier;

/**
 * 입력 문에 붙은 연결 하나 (ADR-0037): 소켓과 스레드만 맡는다. 무엇을 말하고 받은 것으로 무엇을 할지는 {@link InputClient} 다.
 * 한 번 붙고, 끊기면 끝이다: 다시 붙을 때는 새로 만든다 ({@link ShellInput}).
 * <p>
 * <b>소켓은 메인 스레드에서 읽거나 쓰지 않는다</b> (안드로이드는 루프백이어도 막는다). 읽기 스레드는 받은 덩이에 받은 때를 찍어
 * 줄에 넣고 메인 스레드를 한 번 깨운다. 메인은 와 있는 덩이를 모두 받은 뒤 {@link Events#drained} 를 듣는다: 메인이 밀려 덩이가
 * 쌓였으면 그 이동이 하나로 모인다. 쓰기는 스레드 하나의 줄이다.
 * <p>
 * 친 키가 지나는 길이다: 받은 바이트와 토큰은 로그에 남기지 않는다.
 */
@NotShown("로그에 남기는 끊긴 까닭")
final class InputLink {
    /** 문에 붙기와 서로 확인의 시한. 루프백이라 바로 되거나 안 된다 */
    private static final int CONNECT_MS = 500, AUTH_MS = 2_000;

    /** 연결의 일. 모두 메인 스레드(만들 때 준 executor)에서 온다. 닫은({@link #close}) 뒤에는 오지 않는다 */
    interface Events {
        /** 문에 붙어 서로 확인을 마쳤다 */
        void attached(InputLink link);
        /** 받은 덩이 하나. rxNs = 읽기 스레드가 받은 때 ({@code System.nanoTime}) */
        void bytes(InputLink link, byte[] b, int n, long rxNs);
        /** 와 있던 덩이를 다 넘겼다 */
        void drained(InputLink link);
        /** 붙지 못했거나 끊겼다. 한 번만 온다. cause = 그렇게 만든 예외 (없으면 null): 받는 쪽이 로그에 남긴다 */
        void closed(InputLink link, String why, Exception cause);
    }

    private static final class Chunk {
        final byte[] bytes;
        final long rxNs;

        Chunk(byte[] bytes, long rxNs) { this.bytes = bytes; this.rxNs = rxNs; }
    }

    private final IntSupplier port;
    private final DoorAuth.App side;
    private final Executor main;
    private final Events events;
    private final Runnable beforeRead;
    private final Socket socket = new Socket();
    private final Queue<Chunk> chunks = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean scheduled = new AtomicBoolean(), ended = new AtomicBoolean();
    private final ExecutorService sender = Executors.newSingleThreadExecutor(r -> daemon(r, "pocketop-input-send"));
    private volatile OutputStream out;
    /** 주인이 닫았다: 그 뒤의 일은 알리지 않는다 */
    private volatile boolean closed;

    /**
     * @param port       입력 문의 포트 (상주가 적어 둔 파일에서). 모르면 음수
     * @param side       앱의 문 서명 키와 문 토큰 (ADR-0074)
     * @param main       메인 스레드에서 돌리기
     * @param beforeRead 읽기 스레드가 붙은 뒤 읽기 전에 한 번 (스레드 우선순위 올리기). 시험에서는 빈 것
     */
    InputLink(IntSupplier port, DoorAuth.App side, Executor main, Events events, Runnable beforeRead) {
        this.port = port;
        this.side = side;
        this.main = main;
        this.events = events;
        this.beforeRead = beforeRead;
    }

    /** 붙기 시작한다. 결과는 {@link Events#attached} 나 {@link Events#closed} 로 온다 */
    void start() { daemon(this::read, "pocketop-input-read").start(); }

    private static Thread daemon(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }

    /** 상주에 보낸다 (아무 스레드에서). 아직 붙지 않았거나 끊겼으면 버린다 */
    void send(byte[] bytes) {
        try {
            sender.execute(() -> {
                OutputStream o = out;
                if (o == null) return;
                try {
                    o.write(bytes);
                    o.flush();
                } catch (IOException e) {
                    end("상주에 쓰지 못함", e);
                }
            });
        } catch (RejectedExecutionException e) {
            // 끊긴 뒤의 말: 버린다
        }
    }

    /** 주인이 끊는다. 그 뒤로는 아무 일도 알리지 않는다 */
    void close() {
        closed = true;
        end("닫음", null);
    }

    private void read() {
        try {
            int p = port.getAsInt();
            if (p < 0) {
                end("문의 포트를 모름 (입력 상주가 떠 있지 않다)", null);
                return;
            }
            socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), p), CONNECT_MS);
            // 사건은 작고 잦다: 모아 보내느라 늦지 않게
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(AUTH_MS);
            InputStream in = socket.getInputStream();
            OutputStream o = socket.getOutputStream();
            DoorAuth.Refusal no = InputDoor.join(in, o, side, p);
            if (no != null) {
                end(no == DoorAuth.Refusal.NOT_DOOR ? "그 포트에 있는 것이 입력 문이 아님 (앞 판의 상주일 수 있다)"
                        : no == DoorAuth.Refusal.NO_KEY ? "앱의 서명 키를 쓰지 못함"
                        : "상주를 확인하지 못함 (다른 것이 그 포트를 잡았거나 공개 키·문 토큰이 다름)", null);
                return;
            }
            socket.setSoTimeout(0);
            out = o;
            // 바로 끊겨도 붙었다고 먼저 알린다: 그 사이에 받은 덩이와 끊김이 같은 줄에서 차례대로 간다
            main.execute(() -> { if (!closed) events.attached(this); });
            beforeRead.run();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                chunks.add(new Chunk(Arrays.copyOf(buf, n), System.nanoTime()));
                if (scheduled.compareAndSet(false, true)) main.execute(this::drain);
            }
            end("상주가 끊음", null);
        } catch (IOException | RuntimeException e) {
            end(out == null ? "문에 붙지 못함" : "상주에서 읽지 못함", e);
        }
    }

    /** 메인 스레드: 와 있는 덩이를 모두 넘긴다 */
    private void drain() {
        scheduled.set(false);
        boolean any = false;
        for (Chunk c = chunks.poll(); c != null && !closed; c = chunks.poll()) {
            any = true;
            events.bytes(this, c.bytes, c.bytes.length, c.rxNs);
        }
        if (any && !closed) events.drained(this);
    }

    private void end(String why, Exception cause) {
        if (!ended.compareAndSet(false, true)) return;
        out = null;
        sender.shutdown();
        try {
            socket.close();
        } catch (IOException e) {
            // 닫는 중의 실패는 할 일이 없다: 어차피 버리는 소켓이다
        }
        // 끊기기 전에 받은 덩이를 먼저 넘긴 뒤에 알린다 (같은 줄이라 차례가 지켜진다)
        if (!closed) main.execute(() -> { if (!closed) events.closed(this, why, cause); });
    }
}
