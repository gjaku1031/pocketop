package io.github.gjaku1031.pocketop.camera;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.function.LongSupplier;

/**
 * 장을 게스트로 보내는 통로 하나. 장의 가운데에서 막히면 나머지를 쥐고, 그것을 다 보낼 때까지 새 장은 만들지 않는다: 반만 간 장 뒤에 새 장을 이으면
 * 게스트가 받는 것이 모두 어긋난다. 한 바이트도 받지 않는 것이 한도만큼 이어지면 게스트가 멎은 것으로 본다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험). 카메라 스레드에서만 부른다 ({@link #finish} 는 그 스레드가 끝난 뒤에).
 */
final class FramePipe {
    /**
     * 가상 머신의 게스트가 이만큼 하나도 받지 않으면 멎은 것으로 친다 (ms). 마이크와 같은 값이다: 메모리가 모자라 잠깐 멎은 것으로는
     * 회의가 끊기지 않고, 정말 멎었으면 카메라가 꺼진다. 우분투의 데몬이 깨어나면 스스로 다시 부른다
     */
    static final long STALL_MS = 10_000;

    /** 비었음(새 장을 보내도 된다) · 앞 장이 남았음(새 장은 버린다) · 끊겼거나 오래 멎음 */
    enum State { OPEN, BLOCKED, GONE }

    /** 네이티브의 보내기 ({@link FrameSender#sendRaw}) */
    interface End {
        /**
         * @param b    보낼 것
         * @param from 첫 바이트의 자리
         * @param len  바이트 수
         * @return 받아들인 바이트 수. 자리가 없으면 len 보다 작고, 끊겼으면 음수 (-errno)
         */
        int send(ByteBuffer b, int from, int len);
    }

    private final End end;
    private final LongSupplier clock;
    private final long stallMs;
    private ByteBuffer rest;
    private int from;
    /** 하나도 받지 않기 시작한 때. 받고 있으면 -1 */
    private long refusing = -1;
    private int error;

    /**
     * @param end     보내는 쪽
     * @param clock   지금 (ms)
     * @param stallMs 하나도 받지 않는 것을 봐주는 시간 (ms). 0 이면 한 장이 다 가지 못한 때 바로 끊긴 것으로 친다: 보내기가 스스로 기다리는
     *                소켓({@code SO_SNDTIMEO})의 것이다
     */
    FramePipe(End end, LongSupplier clock, long stallMs) {
        this.end = end;
        this.clock = clock;
        this.stallMs = stallMs;
    }

    /**
     * 앞 장의 나머지를 마저 보낸다. 새 장을 만들기 전에 부른다.
     *
     * @return {@link State#OPEN} 이면 새 장을 {@link #put} 해도 된다
     */
    State flush() {
        if (error != 0) return State.GONE;
        return rest == null ? State.OPEN : took(end.send(rest, from, rest.capacity() - from));
    }

    /**
     * 새 장을 보낸다. {@link #flush} 가 비었다고 한 뒤에만 부른다.
     *
     * @param b    장 전체 (머리까지). 다 갈 때까지 내용을 바꾸지 않는다
     * @param sent 만들면서 이미 보낸 바이트 수나 -errno ({@link FrameSender#send} 의 답)
     * @return 보낸 뒤의 꼴
     */
    State put(ByteBuffer b, int sent) {
        rest = b;
        from = 0;
        return took(sent);
    }

    /** {@link #put(ByteBuffer, int)}: 이미 만들어 둔 장을 처음부터 보낸다 */
    State put(ByteBuffer b) { return put(b, end.send(b, 0, b.capacity())); }

    private State took(int n) {
        if (n < 0) {
            error = -n;
            return State.GONE;
        }
        from += n;
        if (from >= rest.capacity()) {
            rest = null;
            refusing = -1;
            return State.OPEN;
        }
        long now = clock.getAsLong();
        if (n > 0 || refusing < 0) refusing = now;
        if (now - refusing < stallMs) return State.BLOCKED;
        error = STALLED;
        return State.GONE;
    }

    /** {@link #error} 의 값: 끊긴 것이 아니라 멎음 (리눅스의 ETIMEDOUT) */
    static final int STALLED = 110;

    /**
     * 왜 끝났나.
     *
     * @return errno, 이어져 있으면 0
     */
    int error() { return error; }

    /**
     * 찍기를 마친 뒤 앞 장의 나머지를 보낸다: 다음 머리가 제자리에서 시작하게.
     *
     * @param out 같은 연결의 쓰는 쪽. 자리가 날 때까지 막혀도 된다
     * @throws IOException 끊겼다
     */
    void finish(OutputStream out) throws IOException {
        if (rest == null || error != 0) return;
        byte[] b = new byte[rest.capacity() - from];
        ByteBuffer r = rest.duplicate();
        r.position(from);
        r.get(b);
        rest = null;
        out.write(b);
    }
}
