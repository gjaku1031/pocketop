package io.github.gjaku1031.pocketop.input;

import java.util.ArrayList;
import java.util.List;

/**
 * 한/영 입력: 한/영 상태 하나와, 내보낼 곳(터미널·컴포지터·텍스트 상자)마다 여는 {@link Composition}.
 * 키를 받아 조합기({@link HangulComposer})로 글자를 만들고, 그 키를 먹었는지 알려 준다.
 * 안드로이드 타입 없이 값({@link Key})만 받는다.
 */
public final class HangulInput {
    /** 한/영 상태가 바뀌면 */
    public interface Listener { void onHangulChanged(boolean hangul); }

    /** 내보낼 곳 (adapter) */
    public interface Output {
        /** 확정된 글자 (빈 문자열은 오지 않는다) */
        void commit(String text);
        /** 조합 중 글자가 바뀌었다 ("" = 조합 끝) */
        default void preedit(String composing) { }
        /** 지금 글자를 받을 입력란이 있나. 없으면 A–Z 를 조합하지 않고 그대로 흘린다 (데스크탑: 입력란 포커스가 없을 때) */
        default boolean acceptsText() { return true; }
        /**
         * 조합할 글자를 받기 직전마다 묻는다: 아직 같은 입력란인가.
         * false 면 조합 중이던 글자는 버린다 (데스크탑: deck-ime 가 이전 입력란에서 이미 확정했다, ADR-0008).
         */
        default boolean sameField() { return true; }
        /** 입력란이 없어 조합하지 않고 키 그대로 흘린 글자들 ("" = 잊는다). 그 글자에 입력란이 생기면 {@link Composition#takeBack} 을 부른다 (F-171) */
        default void sentLatin(String typed) { }
        /** 새로 생긴 입력란의 글이 꼭 그 글자들이면 지우고 true. 한글로 다시 넣는다 */
        default boolean eraseLatin(String typed) { return false; }
    }

    /**
     * 키 하나의 값. 만드는 곳은 {@link HangulKeys} (안드로이드 KeyEvent → 값), 시험은 여기 팩토리로.
     * 래치 = 폰 덱 Ctrl·Alt 타일로 눌러 둔 수식키 (다음 키 하나에 붙는다).
     */
    public static final class Key {
        enum Kind { LETTER, SPACE, DEL, MODIFIER, LANG, OTHER }

        public static final Key SPACE = new Key(Kind.SPACE, (char) 0);
        /** 키보드의 한/영 키 (안드로이드 KEYCODE_LANGUAGE_SWITCH·KEYCODE_KANA) */
        public static final Key LANG = new Key(Kind.LANG, (char) 0);
        public static final Key DEL = new Key(Kind.DEL, (char) 0);
        /** Shift·Ctrl 처럼 그 자체가 수식키인 키 */
        public static final Key MODIFIER = new Key(Kind.MODIFIER, (char) 0);
        /** 그 밖의 키 (숫자, Enter, 화살표 …) */
        public static final Key OTHER = new Key(Kind.OTHER, (char) 0);

        final Kind kind;
        final char letter;
        final boolean up, shift, ctrl, alt, meta, ctrlLatched, altLatched;
        final int repeat;

        private Key(Kind kind, char letter) { this(kind, letter, false, 0, false, false, false, false, false, false); }

        private Key(Kind kind, char letter, boolean up, int repeat, boolean shift, boolean ctrl, boolean alt, boolean meta,
                    boolean ctrlLatched, boolean altLatched) {
            this.kind = kind; this.letter = letter; this.up = up; this.repeat = repeat;
            this.shift = shift; this.ctrl = ctrl; this.alt = alt; this.meta = meta;
            this.ctrlLatched = ctrlLatched; this.altLatched = altLatched;
        }

        /** A–Z (소문자로) */
        public static Key letter(char latinLower) { return new Key(Kind.LETTER, latinLower); }

        /** 뗌 */
        public Key up() { return new Key(kind, letter, true, repeat, shift, ctrl, alt, meta, ctrlLatched, altLatched); }
        /** 누른 채 반복된 횟수 */
        public Key repeat(int n) { return new Key(kind, letter, up, n, shift, ctrl, alt, meta, ctrlLatched, altLatched); }
        public Key shift() { return new Key(kind, letter, up, repeat, true, ctrl, alt, meta, ctrlLatched, altLatched); }
        public Key ctrl() { return new Key(kind, letter, up, repeat, shift, true, alt, meta, ctrlLatched, altLatched); }
        public Key alt() { return new Key(kind, letter, up, repeat, shift, ctrl, true, meta, ctrlLatched, altLatched); }
        public Key meta() { return new Key(kind, letter, up, repeat, shift, ctrl, alt, true, ctrlLatched, altLatched); }
        public Key ctrlLatched() { return new Key(kind, letter, up, repeat, shift, ctrl, alt, meta, true, altLatched); }
        public Key altLatched() { return new Key(kind, letter, up, repeat, shift, ctrl, alt, meta, ctrlLatched, true); }

        /** 한/영 바꾸기 키 ({@link HangulInput#toggleKey()} 에 따라: Ctrl+Space·Shift+Space, 그리고 키보드의 한/영 키) */
        public boolean isToggle() {
            switch (toggleKey) {
                case CTRL_SPACE: return kind == Kind.LANG || kind == Kind.SPACE && ctrl;
                case SHIFT_SPACE: return kind == Kind.LANG || kind == Kind.SPACE && shift && !ctrl && !alt && !meta;
                case LANG_KEY: return kind == Kind.LANG;
                default: return false;
            }
        }
    }

    /** 내보낼 곳 하나의 조합 */
    public final class Composition {
        private final HangulComposer composer = new HangulComposer();
        private final Output out;
        /**
         * 직전에 접두키 Ctrl+B(herdr·tmux 기본)를 눌렀다: 다음 글자 하나는 한글로 조합하지 않고 영문 키 그대로 흘린다.
         * herdr 의 Ctrl+B 다음 q(detach)가 한글 모드에서도 되게 (사용자 12-05: "한글로 되어있으면 이 단축키들이 안되는데").
         * 모든 Ctrl 조합으로 넓히면 Ctrl+V·Ctrl+A 뒤 첫 한글 자모가 영문으로 나간다 (12-05 리뷰).
         */
        private boolean latinNext;
        /** 영문으로 흘린 글자 (그 키의 반복·뗌도 흘린다: 데스크탑은 뗌을 못 받으면 키가 눌린 채로 남는다). 없으면 0 */
        private char latinKey;
        /** 입력란이 없어 영문 키로 흘린 글자들 (Shift 면 대문자): KDE 의 앱 메뉴는 첫 글자를 받고서야 검색칸에 포커스를 준다 (F-171) */
        private String sent = "";
        /** 포커스가 옮겨 가는 사이에 칠 수 있는 글자 수. 더 치면 입력란이 없는 화면이다 */
        private static final int SENT_MAX = 8;

        private Composition(Output out) { this.out = out; }

        /** 키를 받는다. 먹었으면 true (그 키를 내보낼 곳에 그대로 보내지 않는다) */
        public boolean key(Key k) {
            boolean down = !k.up;
            if (k.isToggle()) {
                if (down && k.repeat == 0) { latinNext = false; toggle(); }
                return true;
            }
            boolean chord = k.ctrl || k.alt || k.meta || k.ctrlLatched || k.altLatched;
            if (k.kind == Key.Kind.LETTER && latinKey != 0 && k.letter == latinKey && (k.up || k.repeat > 0)) {
                if (k.up) latinKey = 0;
                return false;
            }
            if (down && k.kind != Key.Kind.MODIFIER) {
                boolean wasLatin = latinNext;
                latinNext = k.kind == Key.Kind.LETTER && k.letter == 'b' && (k.ctrl || k.ctrlLatched) && !k.alt && !k.meta && !k.shift;
                if (wasLatin && !chord && k.kind == Key.Kind.LETTER) {
                    flush();
                    latinKey = k.letter;
                    return false;
                }
            }
            if (hangul && k.kind == Key.Kind.LETTER && !chord && out.acceptsText()) {
                if (down) {
                    if (!takeBack()) forgetSent();
                    if (!out.sameField()) discard();
                    String done = composer.input(HangulComposer.jamoFor(k.letter, k.shift));
                    if (!done.isEmpty()) out.commit(done);
                    out.preedit(composer.composing());
                }
                return true;
            }
            if (hangul && k.kind == Key.Kind.DEL && !k.ctrl && !k.alt && composer.isComposing()) {
                if (down) { composer.backspace(); out.preedit(composer.composing()); }
                return true;
            }
            if (down && k.kind != Key.Kind.MODIFIER) {
                String before = sent;
                flush();
                if (hangul && k.kind == Key.Kind.LETTER && !chord && k.repeat == 0 && before.length() < SENT_MAX) {
                    sent = before + (k.shift ? Character.toUpperCase(k.letter) : k.letter);
                    out.sentLatin(sent);
                }
            }
            return false;
        }

        /**
         * 영문 키로 흘린 글자들이 그 글자로 생긴 입력란에 들어가 있으면 한글로 바꾼다.
         * @return 더 할 일이 없다 (바꿨거나 바꿀 것이 없다). false 면 입력란이 아직 없거나 글이 그 글자들이 아니다
         */
        public boolean takeBack() {
            if (sent.isEmpty()) return true;
            if (!out.acceptsText() || !out.eraseLatin(sent)) return false;
            String typed = sent;
            sent = "";
            out.sameField();   // 이 입력란에서 조합을 시작한다
            for (char c : typed.toCharArray()) {
                String done = composer.input(HangulComposer.jamoFor(Character.toLowerCase(c), Character.isUpperCase(c)));
                if (!done.isEmpty()) out.commit(done);
            }
            out.preedit(composer.composing());
            return true;
        }

        /** 흘린 글자들은 영문인 채로 둔다 */
        public void forgetSent() {
            if (sent.isEmpty()) return;
            sent = "";
            out.sentLatin("");
        }

        public boolean isComposing() { return composer.isComposing(); }

        /** 조합 중 글자 (없으면 "") */
        public String composing() { return composer.composing(); }

        /** 조합 중 글자를 내보내지 않고 버린다 */
        public void discard() { forgetSent(); composer.commit(); }

        /** 조합 중 글자를 확정해 내보낸다 */
        public void flush() {
            forgetSent();
            if (!composer.isComposing()) return;
            out.commit(composer.commit());
            out.preedit("");
        }
    }

    /**
     * 한/영을 바꾸는 키 (#229, 설정 '한/영 전환'). 프로세스에 하나: 모든 입력 경로(터미널·데스크탑·입력 상자)가 같은 키를 쓴다.
     * 끄면(OFF) Ctrl+Space 는 터미널에 그대로 간다 (emacs·tmux 의 C-Space).
     */
    public enum ToggleKey {
        CTRL_SPACE("ctrl-space"), SHIFT_SPACE("shift-space"), LANG_KEY("lang-key"), OFF("off");

        public final String value;

        ToggleKey(String value) { this.value = value; }

        /**
         * 설정 값 → 키. "auto"(기본)는 폰 언어로 정한다: 한국어면 Ctrl+Space (예전 Deck 과 같다), 아니면 한/영 키만 —
         * 한글을 쓰지 않는 사용자의 Ctrl+Space 를 가로채지 않게.
         * @param phoneLanguage 폰 언어 (Locale.getLanguage, 예: "ko")
         */
        public static ToggleKey of(String setting, String phoneLanguage) {
            for (ToggleKey k : values()) if (k.value.equals(setting)) return k;
            return "ko".equals(phoneLanguage) ? CTRL_SPACE : LANG_KEY;
        }
    }

    private static volatile ToggleKey toggleKey = ToggleKey.CTRL_SPACE;

    public static void setToggleKey(ToggleKey k) { toggleKey = k; }

    public static ToggleKey toggleKey() { return toggleKey; }

    private final Listener listener;
    private final List<Composition> opened = new ArrayList<>();
    private boolean hangul;

    public HangulInput(Listener listener) { this.listener = listener; }

    /** 내보낼 곳 하나를 연다. 한/영이 바뀌면 열린 조합은 모두 확정된다 */
    public Composition open(Output out) {
        Composition c = new Composition(out);
        opened.add(c);
        return c;
    }

    public boolean isHangul() { return hangul; }

    public void toggle() { setHangul(!hangul); }

    /** 한/영을 바꾸는 유일한 길: 조합 중이던 글자를 모두 확정하고 알린다 */
    public void setHangul(boolean on) {
        if (on == hangul) return;
        for (Composition c : opened) c.flush();
        hangul = on;
        listener.onHangulChanged(on);
    }
}
