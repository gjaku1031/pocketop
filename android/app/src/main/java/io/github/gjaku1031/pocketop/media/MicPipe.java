package io.github.gjaku1031.pocketop.media;

import java.io.IOException;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * 마이크의 소리를 게스트로 보내는 통로 하나. 게스트가 멎으면(연결은 살아 있다) 통로가 차서 묶음이 버려지기만 한다. 그것이 {@link #STALL_MS}
 * 이어지면 듣는 이가 없는 것으로 보고, 같은 통로에 자리가 날 때까지 기다린다: 마이크를 열어 보지 않고도 다시 듣는 때를 안다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
final class MicPipe {
    /** 게스트가 이만큼 하나도 받지 않으면 멎은 것으로 친다 (ms) */
    static final long STALL_MS = 10_000;
    /** 기다리는 동안 그만 쓰는지 보는 사이 (ms) */
    static final int LOOK_MS = 1_000;

    /** 묶음 하나를 보낸 결과: 갔음 · 자리가 없어 버림 · 버린 지 오래됨 · 통로가 끝남 */
    enum Put { SENT, DROPPED, STALLED, GONE }

    /** 통로의 이쪽 끝. 막히지 않는다 */
    interface End {
        /**
         * @param b 보낼 것
         * @param n 바이트 수
         * @return 받아들인 바이트 수. 자리가 없으면 -1
         * @throws IOException 통로가 끝남
         */
        int write(byte[] b, int n) throws IOException;

        /**
         * 자리가 나거나 받는 쪽이 끝나기를 기다린다.
         *
         * @param ms 가장 오래. 0 이면 끝났는지만 본다 (답에는 뜻이 없다)
         * @return 자리가 있음
         * @throws IOException 받는 쪽이 끝남
         */
        boolean room(int ms) throws IOException;
    }

    private final End end;
    private final LongSupplier clock;
    /** 마지막으로 받아들인 뒤 처음 버린 때. 버리고 있지 않으면 -1 */
    private long refusing = -1;

    /**
     * @param end   통로
     * @param clock 지금 (ms)
     */
    MicPipe(End end, LongSupplier clock) {
        this.end = end;
        this.clock = clock;
    }

    /**
     * 묶음 하나를 보낸다.
     *
     * @param b 표본
     * @param n 바이트 수
     * @return 어떻게 됐나
     * @throws IOException 통로가 끝남 (까닭을 적을 것이 있을 때. 아니면 {@link Put#GONE})
     */
    Put put(byte[] b, int n) throws IOException {
        end.room(0);   // 끝난 통로에도 쓰기는 될 수 있다
        int w = end.write(b, n);
        if (w >= 0) {
            refusing = -1;
            return w % MicIn.FRAME == 0 ? Put.SENT : Put.GONE;   // 반 프레임만 갔다: 이어 쓰면 뒤가 모두 어긋난다
        }
        long now = clock.getAsLong();
        if (refusing < 0) refusing = now;
        return now - refusing < STALL_MS ? Put.DROPPED : Put.STALLED;
    }

    /**
     * 게스트가 다시 받을 때까지 기다린다.
     *
     * @param wanted 아직 쓰나
     * @return 다시 받는다. 그 전에 그만 쓰면 false
     * @throws IOException 통로가 끝남
     */
    boolean awaitReader(BooleanSupplier wanted) throws IOException {
        while (wanted.getAsBoolean()) {
            if (!end.room(LOOK_MS)) continue;
            refusing = -1;
            return true;
        }
        return false;
    }
}
