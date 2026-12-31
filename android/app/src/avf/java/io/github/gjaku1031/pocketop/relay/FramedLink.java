package io.github.gjaku1031.pocketop.relay;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** 바이트를 틀에 싸서 한쪽만 끝낼 수 있게 한 연결 ({@code "framed": true}). */
final class FramedLink implements RelayLink {
    private final RelayLink link;
    private final In in;
    private final Out out = new Out();

    FramedLink(RelayLink link) {
        this.link = link;
        in = new In();
    }

    @Override public InputStream input() { return in; }

    @Override public OutputStream output() { return out; }

    @Override public void readTimeout(int ms) throws IOException { link.readTimeout(ms); }

    @Override public void close() throws IOException { link.close(); }

    private final class In extends InputStream {
        private final Frames.Reader frames = new Frames.Reader(link.input());
        private int at;
        private int end;
        private boolean ended;

        @Override public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 255;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            while (at == end) {
                if (ended) return -1;
                int kind = frames.next();
                if (kind < 0) throw Frames.cut();
                if (kind == Frames.END) ended = true;
                if (kind != Frames.STDOUT) continue;
                at = 0;
                end = frames.length;
            }
            int n = Math.min(len, end - at);
            System.arraycopy(frames.body, at, b, off, n);
            at += n;
            return n;
        }
    }

    private final class Out extends OutputStream {
        private boolean ended;

        @Override public void write(int b) throws IOException { write(new byte[] {(byte) b}, 0, 1); }

        @Override public synchronized void write(byte[] b, int off, int len) throws IOException {
            if (ended) throw new IOException("stream closed");
            Frames.writeBody(link.output(), b, off, len);
        }

        @Override public synchronized void close() throws IOException {
            if (ended) return;
            ended = true;
            link.output().write(Frames.frame(Frames.END));
        }
    }
}
