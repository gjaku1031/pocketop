package io.github.gjaku1031.pocketop.camera;

import static io.github.gjaku1031.pocketop.camera.FramePipe.State.BLOCKED;
import static io.github.gjaku1031.pocketop.camera.FramePipe.State.GONE;
import static io.github.gjaku1031.pocketop.camera.FramePipe.State.OPEN;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;

/** 막힌 게스트, 끊긴 게스트, 반만 받는 게스트에게 장 보내기. 네이티브의 보내기는 cpp/test/camera_send_test.c 가 본다 */
class FramePipeTest {
    private final ByteArrayOutputStream guest = new ByteArrayOutputStream();
    /** 게스트가 더 받을 수 있는 바이트 수. 음수면 끊긴 것이고 그 값이 답이다 */
    private int room;
    private long now;

    private FramePipe pipe(long stallMs) {
        return new FramePipe((b, from, len) -> {
            if (room < 0) return room;
            int n = Math.min(room, len);
            for (int i = 0; i < n; i++) guest.write(b.get(from + i));
            room -= n;
            return n;
        }, () -> now, stallMs);
    }

    private static ByteBuffer frame(int... bytes) {
        ByteBuffer b = ByteBuffer.allocateDirect(bytes.length);
        for (int i : bytes) b.put((byte) i);
        return b;
    }

    @Test void 반만_받은_장은_나머지가_다_간_뒤에_다음_장이_간다() {
        FramePipe p = pipe(10_000);
        room = 3;
        assertEquals(BLOCKED, p.put(frame(1, 2, 3, 4)));
        assertEquals(BLOCKED, p.flush(), "그동안의 장은 부른 쪽이 버린다");
        room = 100;
        assertEquals(OPEN, p.flush());
        assertEquals(OPEN, p.put(frame(5, 6)));
        assertArrayEquals(new byte[] {1, 2, 3, 4, 5, 6}, guest.toByteArray());
    }

    @Test void 잠깐_멎은_것은_봐주고_오래_멎으면_끊는다() {
        FramePipe p = pipe(10_000);
        room = 1;
        assertEquals(BLOCKED, p.put(frame(1, 2, 3)));
        now = 9_999;
        assertEquals(BLOCKED, p.flush());
        room = 1;
        assertEquals(BLOCKED, p.flush(), "한 바이트라도 받으면 다시 센다");
        now = 19_998;
        assertEquals(BLOCKED, p.flush());
        now = 19_999;
        assertEquals(GONE, p.flush());
        assertEquals(FramePipe.STALLED, p.error());
        room = 100;
        assertEquals(GONE, p.flush(), "끝난 통로는 되살아나지 않는다: 새 연결로 온다");
    }

    @Test void 끊긴_게스트() {
        FramePipe p = pipe(10_000);
        room = -32;
        assertEquals(GONE, p.put(frame(1)));
        assertEquals(32, p.error());
        assertEquals(GONE, p.flush());
    }

    @Test void 스스로_기다리는_소켓에서_모자라게_갔으면_바로_끊는다() {
        FramePipe p = pipe(0);
        room = 3;
        assertEquals(OPEN, p.put(frame(1, 2)));
        assertEquals(GONE, p.put(frame(3, 4)));
    }

    @Test void 만들면서_보낸_만큼은_다시_보내지_않는다() {
        FramePipe p = pipe(10_000);
        room = 100;
        assertEquals(BLOCKED, p.put(frame(1, 2, 3), 2));
        assertEquals(OPEN, p.flush());
        assertArrayEquals(new byte[] {3}, guest.toByteArray());
    }

    @Test void 끄면_반만_간_장을_마저_보낸다() throws IOException {
        FramePipe p = pipe(10_000);
        room = 1;
        p.put(frame(1, 2, 3));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        p.finish(out);
        p.finish(out);
        assertArrayEquals(new byte[] {2, 3}, out.toByteArray());
        assertEquals(OPEN, p.flush());
    }

    @Test void 끊긴_뒤에는_나머지를_보내지_않는다() throws IOException {
        FramePipe p = pipe(0);
        room = 1;
        p.put(frame(1, 2, 3));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        p.finish(out);
        assertEquals(0, out.size());
    }
}
