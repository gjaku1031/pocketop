package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.function.LongSupplier;

/**
 * 폰 허용 창의 쏟아짐 막기 (리뷰 R2): 화면 밖(명령줄·adb·MCP)에서 온 허용 요청은 한 번에 하나만 기다리고,
 * 잇달아 {@link #DENIALS} 번 거절되면 {@link #PAUSE_MS} 동안 묻지 않는다. 막으면 끝 코드 {@link Exit#TOO_OFTEN}.
 * 스크립트가 같은 위험한 명령을 거듭 불러 사람이 지쳐 '허용' 을 누르게 하는 길을 좁힌다. 폰 화면에서 사람이 누른 것은 세지 않는다.
 * 안드로이드 API 를 쓰지 않는다 (ApprovalLimitTest). 아무 스레드에서나.
 */
public final class ApprovalLimit {
    /** 잇단 거절이 이만큼이면 잠깐 묻지 않는다 */
    public static final int DENIALS = 3;
    /** 묻지 않는 동안 (ms) */
    public static final long PAUSE_MS = 60_000;

    private final LongSupplier clock;
    private boolean waiting;
    private int denials;
    private long pausedUntil = Long.MIN_VALUE;

    /** @param clock 단조 시계 (ms) */
    public ApprovalLimit(LongSupplier clock) { this.clock = clock; }

    /**
     * 허용을 물어도 되는지 보고, 되면 기다리는 자리를 잡는다. 잡았으면 묻고 나서 꼭 {@link #done} 을 부른다.
     * @return 막으면 그 까닭 (앱의 언어), 잡았으면 null
     */
    public synchronized String take() {
        long now = clock.getAsLong();
        if (now < pausedUntil) return Texts.get(R.string.ask_paused, (int) ((pausedUntil - now + 999) / 1000));
        if (waiting) return Texts.get(R.string.ask_busy);
        waiting = true;
        return null;
    }

    /**
     * 기다리는 자리를 놓는다.
     * @param allowed 사람이 허용했으면 true, 거절·시간 넘김이면 false, 묻다 끊겼으면(예외) null (세지 않는다)
     */
    public synchronized void done(Boolean allowed) {
        waiting = false;
        if (allowed == null) return;
        if (allowed) { denials = 0; return; }
        if (++denials >= DENIALS) {
            denials = 0;
            pausedUntil = clock.getAsLong() + PAUSE_MS;
        }
    }
}
