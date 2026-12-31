package io.github.gjaku1031.pocketop.relay;

import java.io.IOException;

/** 게스트의 포트에 붙는 길. 폰에서는 가상 머신을 쥔 프로세스의 vsock, 시험대에서는 TCP. */
public interface RelayDialer {
    /**
     * 새 연결을 연다.
     *
     * @param port 게스트의 포트 ({@link Relay#OPEN} 등)
     * @return 열린 연결. 부른 쪽이 닫는다
     * @throws IOException 가상 머신이 꺼져 있거나 relay 가 아직 듣지 않음
     */
    RelayLink dial(int port) throws IOException;
}
