package io.github.gjaku1031.pocketop.gui;

import android.util.Log;

import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayDialer;
import io.github.gjaku1031.pocketop.relay.RelayLink;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * {@link InputOrder} 가 글자를 쓰는 이음: 게스트의 {@code pocketop-ime} 에 relay 로 붙는다 (docs/avf/PROTOCOL.md "한글"). 붙기와 쓰기는 이 이음의
 * 스레드가 한다: {@link InputOrder} 는 잠금을 쥔 채 부르므로, 멎은 게스트에 막히면 키보드와 마우스까지 막힌다.
 * <p>
 * 키는 다른 길({@link GuestInput})로 간다. 그래서 줄마다, 그때까지 넣은 키를 게스트의 커널이 받은 뒤에 쓴다. 그러지 않으면 KWin 이 글자(누름을
 * 지났는지 묻는 빈 {@code C} 도)를 그 키보다 먼저 볼 수 있다
 */
final class ImeLine implements InputOrder.Ime {
    static final String SOCKET = "pocketop-ime.sock";

    /** @param keys {@link GuestInput#ask} 의 번호 */
    private record Line(byte[] text, int keys) { }

    private final BlockingQueue<Line> lines = new LinkedBlockingQueue<>();   // 답이 없을 때 쌓이는 수는 InputOrder.UNREAD 까지다
    private final CompletableFuture<RelayLink> link = new CompletableFuture<>();
    private final Thread writer;
    private final OutputStream output;

    /**
     * 바로 돌아온다. 붙지 못하면 {@link #input} 이 던진다.
     *
     * @param dialer 게스트에 거는 길
     * @param keys   키가 가는 길
     */
    ImeLine(RelayDialer dialer, GuestInput keys) {
        output = new OutputStream() {
            @Override public void write(int b) { write(new byte[] {(byte) b}, 0, 1); }
            @Override public void write(byte[] b, int off, int len) { lines.add(new Line(Arrays.copyOfRange(b, off, off + len), keys.ask())); }
        };
        writer = new Thread(() -> run(new Relay(dialer), keys), "pocketop-ime-w");
        writer.setDaemon(true);
        writer.start();
    }

    private void run(Relay relay, GuestInput keys) {
        try (RelayLink l = relay.socket(SessionLink.RUNTIME + SOCKET, null)) {
            if (!link.complete(l)) return;   // 붙는 사이에 닫았다
            while (true) {
                Line next = lines.take();
                keys.passed(next.keys);
                l.output().write(next.text);
            }
        } catch (IOException e) {
            if (link.completeExceptionally(e)) Log.w(DesktopCodes.TAG, "글자를 넣을 입력기에 붙지 못함", e);
        } catch (InterruptedException e) {
            // 닫았다
        }
    }

    /** 붙을 때까지 막힌다 */
    @Override public InputStream input() throws IOException {
        try {
            return link.get().input();
        } catch (ExecutionException | CancellationException e) {
            throw new IOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
    }

    @Override public OutputStream output() { return output; }

    @Override public void close() throws IOException {
        writer.interrupt();
        if (!link.cancel(false) && !link.isCompletedExceptionally()) link.join().close();   // 쓰다 막혀 있어도 풀린다
    }
}
