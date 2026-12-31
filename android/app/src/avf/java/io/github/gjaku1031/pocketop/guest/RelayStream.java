package io.github.gjaku1031.pocketop.guest;

import android.os.ParcelFileDescriptor;

import io.github.gjaku1031.pocketop.relay.FdLink;
import io.github.gjaku1031.pocketop.relay.RelayLink;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 게스트의 부름 하나 ({@code RelayCalls} 의 연결). 틀에 싼 것은 앱의 말만 끝낼 수 있고, 싸지 않은 것(카메라)은 소켓을 네이티브에 넘길 수 있다.
 *
 * @param link 이어진 연결
 */
record RelayStream(RelayLink link) implements GuestStream {
    @Override public InputStream in() { return link.input(); }
    @Override public OutputStream out() { return link.output(); }
    @Override public void readTimeout(int ms) throws IOException { link.readTimeout(ms); }
    @Override public void endOutput() throws IOException { link.output().close(); }
    /** 앱은 제 연결의 한쪽만 닫을 수 없다: 통째로 닫아 읽던 스레드를 깨운다 */
    @Override public void endInput() throws IOException { link.close(); }
    /** 막히지 않는 꼴(O_NONBLOCK)의 소켓이다: 쓰는 쪽이 자리를 기다려야 한다 */
    @Override public ParcelFileDescriptor duplicate() throws IOException {
        if (link instanceof FdLink f) return f.socket().dup();
        throw new IOException("a framed connection has no socket to pass on");
    }
    @Override public void close() throws IOException { link.close(); }
}
