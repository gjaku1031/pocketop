package io.github.gjaku1031.pocketop.guest;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 데스크탑의 컴포지터가 살아 있는지 Wayland 소켓에 물어본다. 연결만 해 보면 안 된다: 소켓을 여는 것은 kwin_wayland_wrapper 라
 * KWin 이 뜨기 전이나 멈춘 뒤에도 연결은 된다
 */
final class WaylandPing {
    /** {@code wl_display.sync}: 물체 1, opcode 0 과 길이 12, 새 콜백 2 (리틀 엔디언). 컴포지터가 처리하면 콜백의 답이 온다 */
    private static final byte[] SYNC = {1, 0, 0, 0, 0, 0, 12, 0, 2, 0, 0, 0};

    private WaylandPing() { }

    /**
     * 묻고 답을 기다린다.
     *
     * @param in  컴포지터에서 오는 것. 읽기의 한도는 부른 쪽이 걸어 둔다
     * @param out 컴포지터로 가는 것
     * @return 답했으면 true, 답 없이 끊었으면 false
     * @throws IOException 끊겼거나 한도 안에 답이 없다
     */
    static boolean answers(InputStream in, OutputStream out) throws IOException {
        out.write(SYNC);
        return in.read() >= 0;
    }
}
