package io.github.gjaku1031.pocketop.guest;

import android.os.ParcelFileDescriptor;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** 우분투의 프로그램과 이어진 흐름 하나. 무엇을 타고 오는지(폰 안의 소켓, 가상 머신의 통로)는 여는 쪽이 안다 */
public interface GuestStream extends Closeable {
    /** 붙은 연결 하나를 맡는 쪽 */
    interface Handler {
        /**
         * 연결 하나를 처리한다. 연결마다의 스레드에서 불리고, 돌아오면 연결을 닫는다.
         *
         * @param s 붙은 연결. 우분투의 것임을 이미 확인했다
         * @throws IOException 주고받다 끊겼다 (로그만 남긴다)
         */
        void handle(GuestStream s) throws IOException;
    }

    /**
     * 우분투가 보낸 것.
     *
     * @return 읽는 흐름 (늘 같은 것)
     * @throws IOException 이미 닫혔다
     */
    InputStream in() throws IOException;

    /**
     * 우분투로 보내는 것.
     *
     * @return 쓰는 흐름 (늘 같은 것)
     * @throws IOException 이미 닫혔다
     */
    OutputStream out() throws IOException;

    /**
     * 읽기를 기다리는 한도. 넘으면 읽기가 던진다.
     *
     * @param ms 밀리초, 0 이면 끝없이
     * @throws IOException 걸지 못했다
     */
    void readTimeout(int ms) throws IOException;

    /**
     * 보낼 것이 끝났다고 알린다. 읽기는 계속 된다.
     *
     * @throws IOException 이미 끊겼다
     */
    void endOutput() throws IOException;

    /**
     * 읽기를 끊는다. 다른 스레드에서 읽던 것이 끝으로 돌아온다.
     *
     * @throws IOException 이미 끊겼다
     */
    void endInput() throws IOException;

    /**
     * 네이티브에 넘길 사본. 닫는 것은 부른 쪽이 한다.
     *
     * @return 소켓의 파일 설명자 사본
     * @throws IOException 이미 닫혔다
     */
    ParcelFileDescriptor duplicate() throws IOException;
}
