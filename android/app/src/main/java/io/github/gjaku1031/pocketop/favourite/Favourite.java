package io.github.gjaku1031.pocketop.favourite;

import androidx.annotation.StringRes;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 즐겨찾기 타일 하나 (결정 64): 쓰는 사람이 홈의 빈칸에 만든 것.
 * 값은 바꾸지 않고 새로 만든다. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 *
 * @param no      타일의 이름({@link #id})에 쓰는 번호. 한 사람의 목록 안에서 겹치지 않는다
 * @param value   앱은 실행 항목의 id, 단축키는 {@link Shortcut#text}, 명령은 적은 글 그대로, PC 는 페어링 기록의 uuid, 폰 화면은 {@link #TOGGLE}
 * @param icon    고른 글리프 한 글자. 고르지 않았으면 빈 글
 * @param picture 앱이 제 아이콘으로 쓰는 그림의 게스트 경로. 없으면 빈 글
 */
public record Favourite(int no, Kind kind, String name, String value, String icon, String picture) {
    /** 저장하는 말은 바꾸지 않는다 */
    public enum Kind {
        APP("app", "\uf2d0", R.string.favourite_app), KEYS("keys", "\uf11c", R.string.favourite_keys),
        COMMAND("command", "\uf120", R.string.favourite_command), PC("pc", "\uf108", R.string.favourite_pc),
        PHONE_SCREEN("phone-screen", "\uf070", R.string.favourite_phone_screen);

        final String word;
        /** 고르지 않았을 때의 글리프 */
        public final String glyph;
        @StringRes private final int label;

        Kind(String word, String glyph, int label) { this.word = word; this.glyph = glyph; this.label = label; }

        /**
         * 종류의 보일 이름 (지금 앱 언어).
         *
         * @return 보일 이름
         */
        public String label() { return Texts.get(label); }

        static Kind of(String word) {
            for (Kind k : values()) if (k.word.equals(word)) return k;
            return null;
        }
    }

    /** 타일 id 의 머리. {@code settings.HomeSlots} 가 받는 글자만 쓴다 */
    private static final String HEAD = "fav:";
    /** 폰 화면 타일이 하는 일: 켜져 있으면 끄고, 꺼져 있으면 켠다 */
    public static final String TOGGLE = "toggle";
    public static final int MAX_NAME = 40, MAX_COMMAND = 2000;
    private static final int MAX_VALUE = 200, MAX_PATH = 1000;

    /**
     * 홈의 칸에 쓰는 타일 id.
     *
     * @return {@code fav:} 와 번호
     */
    public String id() { return HEAD + no; }

    /**
     * 그 타일 id 가 즐겨찾기의 것인지 본다.
     *
     * @param id 홈의 타일 id
     * @return 즐겨찾기 타일이면 참
     */
    public static boolean mine(String id) { return id.startsWith(HEAD); }

    /**
     * 타일에 그릴 글리프.
     *
     * @return 고른 글리프, 없으면 종류의 글리프
     */
    public String glyph() { return icon.isEmpty() ? kind.glyph : icon; }

    /**
     * 이름만 바꾼 것을 만든다.
     *
     * @param to 새 이름 ({@link #name(String)} 으로 다듬은 것)
     * @return 새 값
     */
    public Favourite renamed(String to) { return new Favourite(no, kind, to, value, icon, picture); }
    /**
     * 할 일을 바꾼다. 앞의 할 일에서 저절로 붙은 이름이면 이름도 새것을 따라가고, 사람이 적은 이름은 그대로다
     *
     * @param to 새 할 일
     * @return 새 값
     */
    public Favourite valued(String to) {
        String now = name.equals(autoName(kind, value)) ? autoName(kind, to) : null;
        return new Favourite(no, kind, now == null ? name : now, to, icon, picture);
    }
    /**
     * 글리프만 바꾼 것을 만든다.
     *
     * @param glyph 고른 글리프 한 글자, 고르지 않으면 빈 글
     * @return 새 값
     */
    public Favourite drawn(String glyph) { return new Favourite(no, kind, name, value, glyph, picture); }

    /**
     * 이름 칸에 먼저 넣어 두는 이름: 단축키는 그 키, 명령은 첫 낱말에서 폴더를 뗀 것. 지을 수 없으면 null (앱과 PC 의 이름은 목록에서 온다)
     *
     * @param kind  종류
     * @param value 할 일
     * @return 지은 이름 또는 null
     */
    public static String autoName(Kind kind, String value) {
        if (kind == Kind.KEYS) return name(value);
        if (kind != Kind.COMMAND) return null;
        String w = value.split("\\s+")[0];
        return name(w.substring(w.lastIndexOf('/') + 1));
    }

    /**
     * 쓸 수 있는 이름으로 다듬는다: 보이지 않는 글자를 빼고 길이를 줄인다. 남는 것이 없으면 null
     *
     * @param typed 사람이 적은 이름
     * @return 다듬은 이름 ({@value #MAX_NAME} 글자까지) 또는 null
     */
    public static String name(String typed) {
        StringBuilder b = new StringBuilder();
        typed.codePoints().filter(Favourite::shown).limit(MAX_NAME).forEach(b::appendCodePoint);
        String s = b.toString().strip();
        return s.isEmpty() ? null : s;
    }

    private static boolean shown(int c) {
        int type = Character.getType(c);
        return type != Character.CONTROL && type != Character.FORMAT && type != Character.SURROGATE
                && type != Character.LINE_SEPARATOR && type != Character.PARAGRAPH_SEPARATOR;
    }

    /**
     * 적은 명령. 비었거나 너무 길면 null
     *
     * @param typed 사람이 적은 명령
     * @return 앞뒤 빈칸을 뺀 명령, 비었거나 {@value #MAX_COMMAND} 자를 넘거나 NUL 이 들었으면 null
     */
    public static String command(String typed) {
        String s = typed.strip();
        return s.isEmpty() || s.length() > MAX_COMMAND || s.indexOf('\0') >= 0 ? null : s;
    }

    /**
     * 저장할 수 있는 꼴인가. 다른 앱의 백업에서 온 것도 이것으로 거른다
     *
     * @return 저장할 수 있으면 참
     */
    public boolean valid() {
        if (no < 1 || no > 99_999 || !name.equals(name(name))) return false;
        if (icon.length() > 2 || icon.codePointCount(0, icon.length()) > 1) return false;
        if (!picture.isEmpty() && (!picture.startsWith("/") || picture.length() > MAX_PATH || picture.contains("/../") || picture.indexOf('\0') >= 0)) return false;
        switch (kind) {
            case KEYS: { Shortcut s = Shortcut.parse(value); return s != null && s.text().equals(value); }
            case COMMAND: return value.equals(command(value));
            case PHONE_SCREEN: return value.equals(TOGGLE);
            default: return !value.isEmpty() && value.length() <= MAX_VALUE && value.indexOf('/') < 0 && value.codePoints().allMatch(Favourite::shown) && !value.startsWith("-");
        }
    }
}
