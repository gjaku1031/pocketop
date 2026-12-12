package io.github.gjaku1031.pocketop.input;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/**
 * 사람이 키보드를 치는 순서를 만든다 (#98): 키가 지나는 단계마다 들어온 수와 나간 수를 견주는 시험의 입력.
 * 빠르게 칠 때 생기는 것을 일부러 넣는다: 앞 키를 떼기 전에 다음 키를 누름(겹쳐 누름), 수식키 조합에서 수식키를 먼저 뗌,
 * 누른 채 두기, 치다 쉬기. 사건은 안드로이드가 앱에 주는 꼴이다 (수식키 상태가 붙고, 누른 채면 반복이 온다).
 * 같은 씨앗이면 늘 같은 순서가 나온다. 키 길이 달라져도(#85 의 새 길) 이 순서와 {@link GuestKeys} 로 같은 수를 잰다.
 */
public final class TypingScript {
    private TypingScript() { }

    /** 무엇을 치나 */
    public enum Mode {
        /** 영문만 */
        LATIN,
        /** 한글만 (시험이 한글 모드로 바꿔 놓고 넣는다) */
        HANGUL,
        /** 한/영을 바꿔 가며 (Ctrl+Space) */
        MIXED
    }

    /** Linux evdev 키 번호 (= 안드로이드 KeyEvent 의 스캔코드) */
    public static final int BACKSPACE = 14, ENTER = 28, CTRL = 29, SHIFT = 42, ALT = 56, SPACE = 57, META = 125;
    private static final String LETTERS = "qwertyuiopasdfghjklzxcvbnm";
    private static final int[] LETTER_SCANS = {16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 30, 31, 32, 33, 34, 35, 36, 37, 38, 44, 45, 46, 47, 48, 49, 50};
    /** 글자·스페이스·백스페이스·수식키가 아닌 키: 숫자 1~0, Enter, 쉼표, 마침표 */
    private static final int[] OTHERS = {2, 3, 4, 5, 6, 7, 8, 9, 10, 11, ENTER, 51, 52};

    /** 안드로이드가 누른 채 둔 키를 반복하기까지와 그 간격 (ms, InputDispatcher 기본값) */
    private static final int REPEAT_AFTER = 400, REPEAT_EVERY = 50;

    /** 글자 키의 스캔코드 */
    public static int scan(char latinLower) { return LETTER_SCANS[LETTERS.indexOf(latinLower)]; }

    /** 키 사건 하나 */
    public static final class Ev {
        public final long timeMs;
        public final int scan;
        public final boolean down;
        /** 누른 채 반복된 횟수 (안드로이드가 만든 누름) */
        public final int repeat;
        /** 이 사건 때 눌려 있던 수식키 */
        public final boolean ctrl, alt, shift, meta;

        Ev(long timeMs, int scan, boolean down, int repeat, BitSet held) {
            this.timeMs = timeMs; this.scan = scan; this.down = down; this.repeat = repeat;
            ctrl = held.get(CTRL); alt = held.get(ALT); shift = held.get(SHIFT); meta = held.get(META);
        }

        /** 손가락이 한 것 (반복은 안드로이드가 만든 것) */
        public boolean physical() { return repeat == 0; }

        public boolean modifierKey() { return scan == CTRL || scan == ALT || scan == SHIFT || scan == META; }

        /** 조합기에 줄 값 ({@link HangulKeys} 가 KeyEvent 에서 옮기는 것과 같게) */
        public HangulInput.Key hangulKey() {
            HangulInput.Key k;
            int letter = -1;
            for (int i = 0; i < LETTER_SCANS.length; i++) if (LETTER_SCANS[i] == scan) letter = i;
            if (letter >= 0) k = HangulInput.Key.letter(LETTERS.charAt(letter));
            else if (scan == SPACE) k = HangulInput.Key.SPACE;
            else if (scan == BACKSPACE) k = HangulInput.Key.DEL;
            else if (modifierKey()) k = HangulInput.Key.MODIFIER;
            else k = HangulInput.Key.OTHER;
            if (!down) k = k.up();
            if (repeat > 0) k = k.repeat(repeat);
            if (shift) k = k.shift();
            if (ctrl) k = k.ctrl();
            if (alt) k = k.alt();
            if (meta) k = k.meta();
            return k;
        }
    }

    /** 손으로 짠 순서의 사건 하나: held 는 이 사건 때 눌려 있는 수식키의 스캔코드 */
    public static Ev ev(long timeMs, int scan, boolean down, BitSet held) { return new Ev(timeMs, scan, down, 0, held); }

    /** 손으로 짠 순서의 반복 하나: 누른 채 둔 키에 안드로이드가 만들어 주는 n 번째 누름 */
    public static Ev repeat(long timeMs, int scan, int n, BitSet held) { return new Ev(timeMs, scan, true, n, held); }

    /** 누름·뗌 하나 (반복·수식키 상태를 붙이기 전) */
    private record Raw(long t, int scan, boolean down, int order) { }

    /**
     * strokes 번 친 순서. 한 번 = 키 하나, 또는 수식키 조합 하나.
     * @param seed 같은 값이면 같은 순서
     */
    public static List<Ev> make(Mode mode, int strokes, long seed) {
        Random r = new Random(seed);
        List<Raw> raw = new ArrayList<>();
        long t = 1000;
        /** 키마다 마지막 뗌 시각: 같은 키를 떼기 전에 또 누를 수는 없다 */
        long[] upAt = new long[256];
        int untilToggle = 15 + r.nextInt(25);
        for (int i = 0; i < strokes; i++) {
            int kind = r.nextInt(100);
            boolean toggle = mode == Mode.MIXED && --untilToggle <= 0;
            if (toggle) untilToggle = 15 + r.nextInt(25);
            if (toggle || kind < 5) {
                // 수식키 조합: 수식키를 누르고 → 키를 누르고 → 둘을 뗀다. 열에 셋은 수식키를 먼저 뗀다
                int mod = toggle ? CTRL : new int[]{CTRL, CTRL, CTRL, CTRL, CTRL, CTRL, CTRL, ALT, META, CTRL}[r.nextInt(10)];
                boolean withShift = !toggle && r.nextInt(10) == 0;
                int key = toggle ? SPACE : LETTER_SCANS[r.nextInt(26)];
                t = Math.max(t, Math.max(upAt[mod], Math.max(upAt[key], upAt[SHIFT])) + 5);
                long modDown = t, keyDown = t + 30 + r.nextInt(60), keyUp = keyDown + 40 + r.nextInt(90);
                long modUp = r.nextInt(10) < 3 ? keyDown + 15 + r.nextInt((int) (keyUp - keyDown - 14)) : keyUp + 10 + r.nextInt(60);
                add(raw, upAt, mod, modDown, modUp);
                if (withShift) add(raw, upAt, SHIFT, modDown + 10, modUp + 5);
                add(raw, upAt, key, keyDown, keyUp);
                // 다음 키는 수식키를 뗀 뒤에 누른다: 눌린 채면 그 키와의 조합이 된다 (Ctrl 을 쥔 채 스페이스 = 한/영 바꾸기)
                t = Math.max(keyDown + 60 + r.nextInt(140), modUp + 5);
            } else {
                int key = kind < 75 ? LETTER_SCANS[r.nextInt(26)] : kind < 87 ? SPACE : kind < 94 ? BACKSPACE : OTHERS[r.nextInt(OTHERS.length)];
                boolean withShift = kind < 75 && r.nextInt(12) == 0;
                // 백스페이스는 가끔 길게 누른다 (여러 글자 지우기)
                long hold = key == BACKSPACE && r.nextInt(8) == 0 ? 500 + r.nextInt(900) : 40 + r.nextInt(100);
                t = Math.max(t, Math.max(upAt[key], withShift ? upAt[SHIFT] : 0) + 5);
                if (withShift) { add(raw, upAt, SHIFT, t, t + 30 + hold + 20); t += 30; }
                add(raw, upAt, key, t, t + hold);
                // 다음 키까지: 누르고 있는 시간보다 짧으면 겹쳐 누름이 된다
                t += 60 + r.nextInt(140);
            }
            if (r.nextInt(100) < 3) t += 1000 + r.nextInt(2000);   // 치다 쉰다
        }
        raw.sort(Comparator.comparingLong(Raw::t).thenComparingInt(Raw::order));
        return withRepeats(raw);
    }

    private static void add(List<Raw> raw, long[] upAt, int scan, long down, long up) {
        raw.add(new Raw(down, scan, true, raw.size()));
        raw.add(new Raw(up, scan, false, raw.size()));
        upAt[scan] = up;
    }

    /** 수식키 상태를 붙이고, 마지막에 누른 키가 눌려 있는 동안의 반복을 끼운다 (다른 키의 뗌은 반복을 멈추지 않는다) */
    private static List<Ev> withRepeats(List<Raw> raw) {
        List<Ev> out = new ArrayList<>();
        BitSet held = new BitSet();
        int last = -1;
        long lastDown = 0;
        int repeats = 0;
        for (Raw e : raw) {
            if (last >= 0) {
                for (long at = lastDown + REPEAT_AFTER + (long) repeats * REPEAT_EVERY; at < e.t; at += REPEAT_EVERY)
                    out.add(new Ev(at, last, true, ++repeats, held));
            }
            if (e.down) held.set(e.scan); else held.clear(e.scan);
            out.add(new Ev(e.t, e.scan, e.down, 0, held));
            if (e.down) { last = e.scan; lastDown = e.t; repeats = 0; }
            else if (e.scan == last) last = -1;
        }
        return out;
    }
}
