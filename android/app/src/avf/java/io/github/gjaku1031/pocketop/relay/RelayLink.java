package io.github.gjaku1031.pocketop.relay;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 게스트와의 연결 하나. 읽는 스레드와 쓰는 스레드가 달라도 되고, 어느 스레드에서든 {@link #close} 하면 막혀 있던 읽기와 쓰기가 풀린다.
 * 한쪽만 닫는 길은 없다: 앱은 제 vsock 에 {@code shutdown} 을 부를 수 없다(SELinux). 스트림을 닫으면 연결이 통째로 닫힌다.
 */
public interface RelayLink extends Closeable {
    /**
     * 게스트가 보내는 것. 버퍼가 없어 부른 만큼만 읽는다: 답 한 줄을 읽은 뒤 fd 를 네이티브에 넘겨도 잃는 바이트가 없다.
     *
     * @return 늘 같은 스트림
     */
    InputStream input();

    /**
     * 게스트에 보내는 것. 버퍼가 없다.
     *
     * @return 늘 같은 스트림
     */
    OutputStream output();

    /**
     * 읽기를 기다리는 한도. 넘으면 읽기가 {@link java.net.SocketTimeoutException} 을 던지고, 연결은 그대로 쓴다.
     *
     * @param ms 밀리초. 0 이면 끝없이
     * @throws IOException 이미 닫혔다
     */
    void readTimeout(int ms) throws IOException;
}
