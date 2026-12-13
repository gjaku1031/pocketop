package io.github.gjaku1031.pocketop.search;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * 검색창의 클립보드 기록 (#160, ADR-0061). 사람이 켠 동안의 새 복사만 <b>메모리에</b> 둔다: 파일에도 로그에도 문제 보고에도 나가지 않고,
 * 앱이 꺼지면 사라진다. 개수({@link #MAX})와 시간({@link #KEEP_MS})을 넘으면 지운다. 시간이 되면 보지 않아도 지운다 ({@link Alarm}).
 * 폰이 잠들어 늦은 것은 볼 때 거른다.
 * 비밀로 표시된 복사는 담지 않고, 담겨 있던 같은 글도 지운다.
 * <p>
 * 프로세스에 하나. 메인 스레드. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
public final class ClipHistory {
    public static final int MAX = 30;
    public static final long KEEP_MS = 60 * 60_000L;
    /** 이보다 긴 글은 담지 않는다: 골라서 다시 쓸 짧은 글을 위한 것이고, 서른 개를 다 쥐어도 메모리가 넘치지 않게 */
    public static final int MAX_CHARS = 100_000;
    private static final int SECRETS = 32;

    /** 기다렸다 부르는 것 (진짜는 메인 스레드의 Handler). 새로 부르면 앞의 것은 잊는다 */
    public interface Alarm {
        void in(long ms, Runnable r);
        void cancel();
    }

    /** 담은 글 하나. 값이 로그나 예외에 섞여 나가지 않게 글로 바꾸면 길이뿐이다 */
    public record Clip(long id, String text, long at) {
        @Override @NotShown("로그") public String toString() { return "Clip[" + id + ", " + text.length() + "자]"; }
    }

    private final LongSupplier clock;
    private final Alarm alarm;
    private final Deque<Clip> clips = new ArrayDeque<>();
    /**
     * 비밀로 표시되어 왔던 글의 해시. 같은 글이 표시를 잃고 돌아올 수 있다: 스트림 PC 는 보낸 글을 표시 없이 돌려준다
     */
    private final Deque<byte[]> secrets = new ArrayDeque<>();
    private boolean on;
    private long next;

    /** @param clock 지난 시간 (ms). 시각을 바꿔도 줄지 않는 것 */
    public ClipHistory(LongSupplier clock, Alarm alarm) { this.clock = clock; this.alarm = alarm; }

    /** 끄면 바로 비운다 */
    public void turn(boolean on) {
        if (this.on == on) return;
        this.on = on;
        if (on) return;
        clear();
        secrets.clear();
    }

    public boolean on() { return on; }

    /** 새로 복사했다 ({@code ClipRelay.Out.copied}) */
    public void copied(String text, boolean secret) {
        if (!on || text == null || text.isBlank()) return;
        byte[] hash = hash(text);
        if (secret) {
            secrets.removeIf(h -> Arrays.equals(h, hash));
            secrets.addFirst(hash);
            if (secrets.size() > SECRETS) secrets.removeLast();
        }
        clips.removeIf(c -> c.text().equals(text));
        if (text.length() > MAX_CHARS || secret || secrets.stream().anyMatch(h -> Arrays.equals(h, hash))) { arm(); return; }
        clips.addFirst(new Clip(++next, text, clock.getAsLong()));
        if (clips.size() > MAX) clips.removeLast();
        arm();
    }

    /** 새것부터 */
    public List<Clip> list() {
        expire();
        return new ArrayList<>(clips);
    }

    public int size() { return list().size(); }

    public void clear() {
        clips.clear();
        alarm.cancel();
    }

    private void expire() {
        long now = clock.getAsLong();
        for (Iterator<Clip> it = clips.descendingIterator(); it.hasNext(); ) {
            if (now - it.next().at() < KEEP_MS) break;
            it.remove();
        }
        arm();
    }

    private void arm() {
        if (clips.isEmpty()) alarm.cancel();
        else alarm.in(Math.max(1, KEEP_MS - (clock.getAsLong() - clips.getLast().at())), this::expire);
    }

    private static byte[] hash(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override @NotShown("로그") public String toString() { return "ClipHistory[" + (on ? clips.size() + "개" : "꺼짐") + "]"; }
}
