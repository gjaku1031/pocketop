package io.github.gjaku1031.pocketop.guest;

import android.os.ParcelFileDescriptor;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.Channels;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.file.Files;
import java.nio.file.Path;

/** 지금 판처럼 앱이 게스트의 소켓을 바로 여는 것: 같은 명령의 답을 견줄 상대 */
final class DirectGuest extends NoGuest {
    private final Path dir;

    DirectGuest(Path dir) { this.dir = dir; }

    @Override public void secret(String name, byte[] data) throws IOException { Files.write(dir.resolve(name), data); }

    @Override public void listen(String tag, String name, GuestStream.Handler handler) {
        try {
            ServerSocketChannel server = ServerSocketChannel.open(StandardProtocolFamily.UNIX).bind(UnixDomainSocketAddress.of(dir.resolve(name + ".sock")));
            daemon(() -> {
                while (true) {
                    SocketChannel c = server.accept();
                    daemon(() -> { try (c) { handler.handle(new Direct(c)); } });
                }
            });
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private interface Work { void run() throws IOException; }

    private static void daemon(Work w) {
        Thread t = new Thread(() -> {
            try { w.run(); } catch (IOException e) { android.util.Log.w("Direct", "끊김", e); }
        });
        t.setDaemon(true);
        t.start();
    }

    private record Direct(SocketChannel c) implements GuestStream {
        @Override public InputStream in() { return Channels.newInputStream(c); }
        @Override public OutputStream out() { return Channels.newOutputStream(c); }
        @Override public void readTimeout(int ms) { }
        @Override public void endOutput() throws IOException { c.shutdownOutput(); }
        @Override public void endInput() throws IOException { c.shutdownInput(); }
        @Override public ParcelFileDescriptor duplicate() throws IOException { throw new IOException("없음"); }
        @Override public void close() throws IOException { c.close(); }
    }
}
