package io.github.gjaku1031.pocketop.clip;

import io.github.gjaku1031.pocketop.connectrace.ClipDoor;
import io.github.gjaku1031.pocketop.door.DoorAuth;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * 셸 uid 의 상주에게서 폰 클립보드의 바뀜을 듣는 연결 하나 ({@link ClipDoor#watch}): 소켓과 스레드만 맡는다. 언제 붙고 다시 붙을지는
 * {@link ClipAway} 가 정한다. 한 번 붙고, 끊기면 끝이다.
 */
@NotShown("로그")
final class ShellClipWatch {
    private static final int CONNECT_MS = 500, READ_MS = 3_000;

    private final Supplier<DoorAuth.App> side;
    private final Executor main;
    private final ClipAway.Events events;
    private final Socket socket = new Socket();

    /**
     * @param side   앱의 문 서명 키와 경주 상주의 공개 키 ({@code ConnectRace.clipSide}, ADR-0074)
     * @param main   메인 스레드에서 돌리기
     * @param events 받은 것이 갈 곳 (메인 스레드에서 부른다)
     */
    ShellClipWatch(Supplier<DoorAuth.App> side, Executor main, ClipAway.Events events) {
        this.side = side;
        this.main = main;
        this.events = events;
    }

    /** 붙기 시작한다. 돌려준 것을 부르면 끊는다 (아무 스레드) */
    Runnable start() {
        Thread t = new Thread(() -> {
            ClipDoor.WatchEnd end = listen();
            close();
            main.execute(() -> events.ended(end));
        }, "pocketop-clip-ear");
        t.setDaemon(true);
        t.start();
        return this::close;
    }

    private ClipDoor.WatchEnd listen() {
        int port = DoorAuth.readPort(ClipDoor.PORT_FILE);
        if (port <= 0) return new ClipDoor.WatchEnd(false, "상주의 클립보드 문을 모름");
        try {
            socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), CONNECT_MS);
            socket.setSoTimeout(READ_MS);
            return ClipDoor.watch(socket.getInputStream(), socket.getOutputStream(), side.get(), port, new ClipDoor.Heard() {
                @Override public void ready() throws IOException {
                    socket.setSoTimeout(0);   // 다음 글은 언제 올지 모른다
                    main.execute(events::ready);
                }
                @Override public void text(String text) { main.execute(() -> events.text(text)); }
                @Override public void skipped(ClipDoor.Skip why) { main.execute(() -> events.skipped(why)); }
            });
        } catch (IOException | RuntimeException e) {
            return new ClipDoor.WatchEnd(false, "상주에 닿지 못함 (" + e.getClass().getSimpleName() + ")");
        }
    }

    private void close() {
        try { socket.close(); }
        catch (IOException e) { /* 어차피 버리는 소켓이다 */ }
    }
}
