package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayDeque;
import java.util.function.LongSupplier;

/**
 * 화면을 빼앗는 명령({@link Command#takesScreen})의 되풀이 한도 (보안 리뷰 cmd-more R2): 입구 하나에서 {@link #WINDOW_MS} 안에 {@link #MAX} 번까지.
 * 게스트 프로그램이 {@code while :; do pocketop terminal open; done} 처럼 폰 화면을 계속 빼앗으면, 사람이 폰 화면에서 설정 › 개발자 옵션을 끄러 가지 못한다.
 * 한도를 넘으면 {@link #PAUSE_MS} 동안 그 입구의 이런 명령을 받지 않는다. 폰 화면에서 사람이 누른 것은 세지 않는다 ({@link Gate} 가 SCREEN 을 먼저 보낸다).
 * 안드로이드 API 를 쓰지 않는다 (ScreenTakeLimitTest). 아무 스레드에서나.
 */
public final class ScreenTakeLimit {
    /** 창 안에서 받는 횟수 */
    public static final int MAX = 5;
    /** 세는 창 (ms) */
    public static final long WINDOW_MS = 60_000;
    /** 넘은 뒤 받지 않는 동안 (ms) */
    public static final long PAUSE_MS = 60_000;

    private final LongSupplier clock;
    private final ArrayDeque<Long> recent = new ArrayDeque<>();
    private long pausedUntil = Long.MIN_VALUE;

    /**
     * 빈 한도를 만든다.
     *
     * @param clock 단조 시계 (ms)
     */
    public ScreenTakeLimit(LongSupplier clock) { this.clock = clock; }

    /**
     * 한 번 받아도 되는지 보고, 되면 센다.
     * @return 막으면 그 까닭 (앱의 언어, 남은 초), 받으면 null
     */
    public synchronized String take() {
        long now = clock.getAsLong();
        if (now < pausedUntil) return Texts.get(R.string.gate_screen_too_often, (int) ((pausedUntil - now + 999) / 1000));
        while (!recent.isEmpty() && now - recent.peekFirst() >= WINDOW_MS) recent.pollFirst();
        if (recent.size() >= MAX) {
            recent.clear();
            pausedUntil = now + PAUSE_MS;
            return Texts.get(R.string.gate_screen_too_often, (int) (PAUSE_MS / 1000));
        }
        recent.addLast(now);
        return null;
    }
}
