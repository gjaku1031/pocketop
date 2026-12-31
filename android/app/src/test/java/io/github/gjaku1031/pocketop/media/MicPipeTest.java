package io.github.gjaku1031.pocketop.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.media.MicPipe.Put;

import org.junit.jupiter.api.Test;

import java.io.IOException;

/** 게스트가 멎었다 깨는 통로. 시계는 10ms 묶음마다 간다 */
class MicPipeTest implements MicPipe.End {
    private static final int CHUNK = MicIn.CHUNK, FULL = 300 * CHUNK;
    private final byte[] chunk = new byte[CHUNK];
    private long now;
    private int held, waits;
    private boolean ended;
    private final MicPipe pipe = new MicPipe(this, () -> now);

    @Override public int write(byte[] b, int n) {
        int w = Math.min(n, FULL - held);
        held += w;
        return w == 0 ? -1 : w;
    }

    @Override public boolean room(int ms) throws IOException {
        if (ended) throw new IOException("the reader is gone");
        if (ms > 0) waits++;
        if (ms > 0 && held == FULL) now += ms;
        return held < FULL;
    }

    /** 게스트가 읽지 않는 동안 보낸다 → 갔거나 버린 것 말고 처음 나온 답까지 걸린 시간 */
    private long untilStalled(long atMost) throws IOException {
        long began = now;
        for (; now - began < atMost; now += 10) {
            Put p = pipe.put(chunk, CHUNK);
            if (p == Put.STALLED) return now - began;
            assertTrue(p == Put.SENT || p == Put.DROPPED, p.toString());
        }
        return -1;
    }

    @Test void 게스트가_멎으면_통로가_찬_뒤_한도에_알고_다시_읽을_때까지_기다린다() throws IOException {
        assertEquals(3_000 + MicPipe.STALL_MS, untilStalled(60_000));
        int[] looks = {0};
        assertTrue(pipe.awaitReader(() -> {
            if (++looks[0] == 5) held = 0;   // 깨어나 밀린 것을 읽었다
            return true;
        }));
        assertEquals(5, waits);
        assertEquals(Put.SENT, pipe.put(chunk, CHUNK));
        assertEquals(3_000 - 10 + MicPipe.STALL_MS, untilStalled(60_000), "다시 멎으면 처음부터 센다");
    }

    @Test void 바빠서_늦게_읽는_게스트에서는_닫지_않는다() throws IOException {
        for (int i = 0; i < 20; i++) {
            assertEquals(-1, untilStalled(MicPipe.STALL_MS - 100));
            held -= CHUNK;   // 하나라도 읽으면 살아 있다
        }
    }

    @Test void 보내지_않은_동안은_세지_않는다() throws IOException {
        held = FULL;
        assertEquals(Put.DROPPED, pipe.put(chunk, CHUNK));
        held = 0;
        assertEquals(Put.SENT, pipe.put(chunk, CHUNK));
        now += 60_000;   // 마이크를 다시 여느라
        held = FULL;
        assertEquals(Put.DROPPED, pipe.put(chunk, CHUNK));
    }

    @Test void 기다리다_그만_쓰거나_끊기면_돌아온다() throws IOException {
        held = FULL;
        int[] looks = {0};
        assertFalse(pipe.awaitReader(() -> ++looks[0] < 4));
        ended = true;
        assertThrows(IOException.class, () -> pipe.awaitReader(() -> true));
        assertThrows(IOException.class, () -> pipe.put(chunk, CHUNK));
    }

    @Test void 반_프레임만_가면_통로를_버린다() throws IOException {
        held = FULL - 1;
        assertEquals(Put.GONE, pipe.put(chunk, CHUNK));
    }
}
