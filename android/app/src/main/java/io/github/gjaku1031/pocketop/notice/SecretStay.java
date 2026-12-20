package io.github.gjaku1031.pocketop.notice;

/**
 * 비밀값 창이 키보드를 폰에 잡아 두는 동안. 사람이 닫으면 바로 돌려준다. 요청이 저절로 끝나면(시간이 넘음, 묻던 쪽이 그만둠) 손을 멈출 때까지
 * 창을 둔 채 키와 누름을 버린 뒤에 돌려준다: 바로 닫으면 치던 비밀값의 나머지와 Enter 가 모니터 앱이나 터미널로 간다.
 * <p>
 * 어느 길로 끝나도 키보드는 돌아온다: 버리는 일은 {@link #MOST_MS} 를 넘지 않고, 화면이 내려가면({@link #closed}) 거기서 끝난다.
 * 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
public final class SecretStay {
    /** 이만큼(ms) 키가 없으면 손을 멈춘 것이다 */
    static final long QUIET_MS = ModalRule.GUARD_MS;
    /** 눌린 채 남은 키나 다른 프로그램이 넣는 키로 끝없이 잡지 않게. 긴 암호를 마저 치고도 남는 시간이다 */
    static final long MOST_MS = 20_000;

    /** 화면 쪽 일 (폰 모달). 메인 스레드에서 부른다. */
    public interface Port {
        /**
         * 키보드와 마우스를 폰에 잡아 둔다 (true) · 돌려준다
         *
         * @param phone 폰에 잡으면 참, 돌려주면 거짓
         */
        void keep(boolean phone);
        /**
         * 이만큼 뒤에 {@link SecretStay#look} 을 부른다. 앞에 맡긴 것은 없다
         *
         * @param ms 지금부터 (ms)
         */
        void wake(long ms);
        /** 맡긴 것을 거둔다 */
        void sleep();
        /** 다 버렸다: 창을 닫는다 ({@link SecretStay#closed} 를 부른다) */
        void done();
    }

    private final Port port;
    private boolean open, ending;
    private long endedAt, lastAt;

    /**
     * 비밀값 창 하나의 잡기를 만든다.
     *
     * @param port 화면 쪽 일
     */
    public SecretStay(Port port) { this.port = port; }

    /**
     * 저절로 끝나 남은 키를 버리는 중이다
     *
     * @return 버리는 중이면 참
     */
    public boolean ending() { return ending; }

    /** 창을 띄우기 바로 전 */
    public void opening() {
        open = true;
        port.keep(true);
    }

    /**
     * 사람이 답하지 않았는데 요청이 끝났다
     *
     * @param now 지금 (ms)
     */
    public void vanished(long now) {
        if (!open || ending) return;
        ending = true;
        endedAt = lastAt = now;
        port.wake(QUIET_MS);
    }

    /**
     * 버리는 동안 키나 누름이 왔다
     *
     * @param at 키·누름의 때 (ms)
     */
    public void pressed(long at) { if (ending) lastAt = Math.max(lastAt, at); }

    /**
     * 맡긴 때가 되었다: 손을 {@value #QUIET_MS}ms 멈췄거나 {@value #MOST_MS}ms 가 지났으면 창을 닫게 하고, 아니면 남은 만큼 다시 맡긴다.
     *
     * @param now 지금 (ms)
     */
    public void look(long now) {
        if (!ending) return;
        long left = Math.min(lastAt + QUIET_MS, endedAt + MOST_MS) - now;
        if (left > 0) port.wake(left); else port.done();
    }

    /** 창을 닫았다. 까닭이 무엇이든 돌려준다 */
    public void closed() {
        if (!open) return;
        open = ending = false;
        port.sleep();
        port.keep(false);
    }
}
