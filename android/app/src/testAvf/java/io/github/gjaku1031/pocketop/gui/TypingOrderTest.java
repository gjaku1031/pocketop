package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.input.HangulInput;
import io.github.gjaku1031.pocketop.relay.InputRecord;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.File;
import java.io.IOException;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 게스트가 늦어도 친 글이 그대로 나온다. 앱 쪽은 진짜다: 한글을 조합하는 것({@link HangulInput})부터 두 이음에 쓰는 것까지. 게스트 쪽은 입력란 하나로,
 * 키(7002)와 글자(7003)를 저마다의 스레드가 닿는 대로 넣는다. 키는 Qt 처럼 줄에 세웠다가 조금 뒤에 넣는다: 앱이 차례를 지키지 않으면 뒤바뀐다
 */
@Timeout(60)
class TypingOrderTest {
    private static final int SHIFT = 42, SPACE = 57, ENTER = 28, BACKSPACE = 14, LEFT = 105, CTRL = 29, A = 30, LEFT_BUTTON = 0x110;
    /** 두벌식: 자모 → 글쇠. 겹자음은 대문자 */
    private static final Map<Character, Character> KEYS = keys();
    private static final String END = "~";
    /** 프로그램이 키를 줄에 세워 두는 동안 (ms) */
    private static final int QUEUED_MS = 15;
    /** 이만큼 눌려 있으면 프로그램이 그 키를 되풀이한다 (ms) */
    private static final int REPEAT_MS = 400;

    private final SessionGuest guest = new SessionGuest();
    private final GuestInput input = new GuestInput(guest.dialer);
    @TempDir File marks;
    private DesktopText text;
    private Socket keys, ime;
    private HangulInput.Composition hangul;

    // 게스트의 입력란. this 를 쥐고
    private final StringBuilder field = new StringBuilder();
    private int cursor;
    /** KWin 이 쥔 조합 중인 글자 */
    private String pending = "";
    private boolean ctrl;
    /** 빈칸을 누르고 있다 */
    private boolean space;
    private final ScheduledExecutorService program = Executors.newSingleThreadScheduledExecutor();
    private final CountDownLatch done = new CountDownLatch(1);
    private volatile Throwable broken;

    private static Map<Character, Character> keys() {
        String jamo = "ㅂㅈㄷㄱㅅㅛㅕㅑㅐㅔㅁㄴㅇㄹㅎㅗㅓㅏㅣㅋㅌㅊㅍㅠㅜㅡㅃㅉㄸㄲㅆㅒㅖ", key = "qwertyuiopasdfghjklzxcvbnmQWERTOP";
        Map<Character, Character> m = new java.util.HashMap<>();
        for (int i = 0; i < jamo.length(); i++) m.put(jamo.charAt(i), key.charAt(i));
        return m;
    }

    /**
     * @param keyMs    게스트가 누름을 커널에 넣기까지
     * @param commitMs 입력기가 완성된 글자를 넣기까지
     * @param answerMs 넣은 뒤 답하기까지
     */
    private void start(int keyMs, int commitMs, int answerMs, int stuckMs) throws Exception {
        text = new DesktopText(guest.dialer, input, marks, stuckMs);
        input.fit(new ScreenFit(100, 100, 100, 100));
        input.machine(true);
        keys = guest.input();
        text.up(true);
        ime = guest.opened("/run/user/1000/pocketop-ime.sock");
        assertEquals("W", SessionGuest.line(ime));
        keys.setSoTimeout(0);
        ime.setSoTimeout(0);
        CountDownLatch linked = new CountDownLatch(1);
        run(() -> takeKeys(keyMs, linked));
        run(() -> takeText(commitMs, answerMs));
        while (!linked.await(20, TimeUnit.MILLISECONDS)) input.key(1, 0);   // 붙은 것은 보내는 스레드만 안다
        hangul = new HangulInput(on -> { }).open(new HangulInput.Output() {
            @Override public void commit(String s) { if (!s.isEmpty()) text.commit(s); }
            @Override public void preedit(String s) { text.preedit(s); }
        });
        press(HangulInput.Key.LANG, 0);
        SessionGuest.say(ime, "a1\n");
    }

    private interface Body { void run() throws Exception; }

    private void run(Body body) {
        Thread t = new Thread(() -> {
            try {
                body.run();
            } catch (IOException e) {
                // 시험이 끝나 닫았다
            } catch (Throwable e) {
                broken = e;
            }
        });
        t.setDaemon(true);
        t.start();
    }

    @AfterEach void close() throws IOException {
        text.close();
        input.close();
        guest.close();
        program.shutdownNow();
    }

    // ================= 게스트 =================
    private void takeKeys(int keyMs, CountDownLatch linked) throws Exception {
        while (true) {
            byte[] raw = keys.getInputStream().readNBytes(InputRecord.SIZE);
            if (raw.length < InputRecord.SIZE) return;
            ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
            int op = b.get(0), code = b.getShort(2), x = b.getInt(4);
            if (op == InputRecord.PING) {
                keys.getOutputStream().write(raw);
            } else if (op == InputRecord.KEY || op == InputRecord.BUTTON) {
                linked.countDown();
                if (x == 1) Thread.sleep(keyMs);
                program.schedule(() -> took(op, code, x == 1), QUEUED_MS, TimeUnit.MILLISECONDS);
            }
        }
    }

    private synchronized void took(int op, int code, boolean down) {
        if (code == CTRL) ctrl = down;
        if (code == SPACE) {
            space = down;
            if (down) program.schedule(() -> { if (space) took(op, code, true); }, REPEAT_MS, TimeUnit.MILLISECONDS);
        }
        if (!down || code == SHIFT || code == CTRL) return;
        put(pending);   // KWin 은 입력기를 거치지 않는 키 앞에서 쥔 글자를 확정한다
        pending = "";
        if (op == InputRecord.BUTTON) put("|");
        else if (code == SPACE) put(" ");
        else if (code == ENTER) put("\n");
        else if (code == LEFT) cursor = Math.max(0, cursor - 1);
        else if (code == BACKSPACE && cursor > 0) field.deleteCharAt(--cursor);
        else if (code == A) put(ctrl ? "^" : "a");
    }

    private synchronized void put(String s) {
        field.insert(cursor, s);
        cursor += s.length();
    }

    private void takeText(int commitMs, int answerMs) throws Exception {
        while (true) {
            String line = SessionGuest.line(ime);
            String s = line.substring(1);
            if (line.charAt(0) == 'P') {
                synchronized (this) { pending = s; }
                continue;
            }
            Thread.sleep(s.isEmpty() ? 0 : commitMs);
            synchronized (this) {
                put(s);
                if (!s.isEmpty()) pending = "";
            }
            Thread.sleep(answerMs);
            SessionGuest.say(ime, "k\n");
            if (s.equals(END)) done.countDown();
        }
    }

    // ================= 손 =================
    /** PocketopActivity 가 하는 대로: 한글이 먹지 않은 키만 그대로 간다 */
    private void press(HangulInput.Key key, int code) {
        if (!hangul.key(key)) down(code);
        if (!hangul.key(key.up())) input.key(code, 0);
    }

    /** VmDesktop 이 하는 대로 */
    private void down(int code) {
        input.key(code, 1);
        if (!GuestInput.modifier(code)) text.pressed();
    }

    private void type(String s) {
        for (char c : s.toCharArray()) {
            switch (c) {
                case ' ': press(HangulInput.Key.SPACE, SPACE); break;
                case '_':   // 빈칸을 떼기 전에 다음 자모를 친다 ('-' 에서 뗀다)
                    if (!hangul.key(HangulInput.Key.SPACE)) down(SPACE);
                    break;
                case '-': input.key(SPACE, 0); break;
                case '\n': press(HangulInput.Key.OTHER, ENTER); break;
                case '<': press(HangulInput.Key.DEL, BACKSPACE); break;
                case '←': press(HangulInput.Key.OTHER, LEFT); break;
                case '^':   // Ctrl+A
                    down(CTRL);
                    press(HangulInput.Key.letter('a').ctrl(), A);
                    input.key(CTRL, 0);
                    break;
                case '|':   // 마우스: 누르기 앞에 조합을 끝낸다 (guiBeforeClick)
                    hangul.flush();
                    input.move(1, 1);
                    input.button(LEFT_BUTTON, 1);
                    text.pressed();
                    input.button(LEFT_BUTTON, 0);
                    break;
                default:
                    char key = KEYS.get(c);
                    boolean shift = Character.isUpperCase(key);
                    if (shift) down(SHIFT);
                    HangulInput.Key k = HangulInput.Key.letter(Character.toLowerCase(key));
                    press(shift ? k.shift() : k, A);
                    if (shift) input.key(SHIFT, 0);
            }
        }
    }

    private String result() throws Exception {
        hangul.flush();
        text.commit(END);
        done.await(40, TimeUnit.SECONDS);
        assertEquals(null, broken);
        Thread.sleep(3 * QUEUED_MS);
        synchronized (this) { return field.toString(); }
    }

    /** 키가 늦을 때, 글자가 늦을 때, 답만 늦을 때, 모두 늦을 때 */
    @ParameterizedTest @CsvSource({"0,0,0", "500,0,0", "0,500,0", "0,0,500", "2000,0,0", "0,2000,0", "0,0,2000", "200,150,160"})
    void 게스트가_늦어도_빠르게_친_글이_그대로_나온다(int keyMs, int commitMs, int answerMs) throws Exception {
        start(keyMs, commitMs, answerMs, GuestInput.STUCK_MS);
        type("ㅎㅏㄴ ㅇㅣㅆ\n");
        assertEquals("한 있\n" + END, result());
    }

    @Test void 조합을_끝내는_키는_모두_글자_뒤에_들어간다() throws Exception {
        start(20, 30, 200, GuestInput.STUCK_MS);
        type("ㄱㅏ ㄴㅏ\nㄷㅏ←ㄹㅏ^ㅁㅏ|ㅂㅏ<<<ㅅㅏ");
        // '바' 를 지우는 셋째는 조합이 아니라 앞에 넣은 것을 지운다
        assertEquals("가 나\n라^마사" + END + "다", result());
    }

    @Test void 입력기가_멎어도_먼저_누른_빈칸이_되풀이되지_않는다() throws Exception {
        start(0, 0, 1000, GuestInput.STUCK_MS);
        type("ㄱㅏ_ㄴ-ㅏ");
        assertEquals("가 나" + END, result());
    }

    @Test void 조합하다_지운_글자는_바로_뒤의_키에_되살아나지_않는다() throws Exception {
        start(0, 100, 100, GuestInput.STUCK_MS);
        type("ㄱㅏ ㄴ<<ㄷㅏ");
        assertEquals("가다" + END, result());
    }

    @Test void 입력기가_죽어도_키는_차례대로_가고_다시_붙은_뒤의_글자도_들어간다() throws Exception {
        start(0, 0, 60_000, 300);
        type("ㄱㅏ ㄴㅏ\n");   // '가' 는 들어갔지만 답이 없다. 버린 데몬에 갈 '나' 는 사라진다
        for (int i = 0; i < 200 && !now().endsWith("\n"); i++) Thread.sleep(20);
        assertEquals("가 \n", now());
        ime = guest.opened("/run/user/1000/pocketop-ime.sock");
        assertEquals("W", SessionGuest.line(ime));
        ime.setSoTimeout(0);
        run(() -> takeText(0, 0));
        for (int i = 0; i < 100 && !now().contains("다"); i++) {   // 붙은 것은 읽는 스레드만 안다
            type("ㄷㅏ ");
            Thread.sleep(30);
        }
        // 다시 붙기 전에 친 것은 빈칸만 들어갔다
        String right = "가 \\n *(다 )+";
        for (int i = 0; i < 100 && !now().matches(right); i++) Thread.sleep(20);
        assertTrue(now().matches(right), now());
    }

    private synchronized String now() { return field.toString(); }
}
