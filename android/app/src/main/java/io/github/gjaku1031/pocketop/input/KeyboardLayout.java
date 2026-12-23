package io.github.gjaku1031.pocketop.input;

/**
 * 알아보는 키보드 배열 (결정 73·91). 게스트 KWin 이 키를 푸는 XKB 배열의 이름이다: 앱은 데스크탑에 키의 자리(스캔코드)만 보낸다.
 * <p>
 * 라틴 글자 배열만 둔다. 다른 글자(키릴·그리스 …)의 배열은 영문 배열과 바꿔 가며 써야 해서 배열 하나만 넘겨서는 영문을 칠 수 없다.
 * 차례에 뜻이 있다: 글자가 똑같이 맞으면 앞의 것을 고른다 ({@link KeyboardLayoutMatch}).
 * 줄을 더하거나 XKB 이름을 바꾸면 {@code tools/dev/keyboard-glyphs.py} 로 글자 표({@link KeyboardGlyphs})를 다시 만든다.
 */
public enum KeyboardLayout {
    /** 한국어 키보드도 이것이다: 글자 자리가 같고 한글은 Pocketop 이 조합한다 */
    US("us", "us", ""),
    US_INTL("us-intl", "us", "intl"),
    GB("gb", "gb", ""),
    DE("de", "de", ""),
    FR("fr", "fr", ""),
    ES("es", "es", ""),
    IT("it", "it", ""),
    PT("pt", "pt", ""),
    BR("br", "br", ""),
    LATAM("latam", "latam", ""),
    CH("ch", "ch", ""),
    CH_FR("ch-fr", "ch", "fr"),
    BE("be", "be", ""),
    NL("nl", "nl", ""),
    DK("dk", "dk", ""),
    NO("no", "no", ""),
    SE("se", "se", ""),
    FI("fi", "fi", ""),
    IS("is", "is", ""),
    PL("pl", "pl", ""),
    CZ("cz", "cz", ""),
    SK("sk", "sk", ""),
    HU("hu", "hu", ""),
    RO("ro", "ro", ""),
    HR("hr", "hr", ""),
    SI("si", "si", ""),
    EE("ee", "ee", ""),
    LV("lv", "lv", ""),
    LT("lt", "lt", ""),
    TR("tr", "tr", ""),
    CA("ca", "ca", ""),
    JP("jp", "jp", ""),
    DVORAK("dvorak", "us", "dvorak"),
    COLEMAK("colemak", "us", "colemak");

    /** 글자 표({@link KeyboardGlyphs})에서 찾는 이름 */
    public final String id;
    /** XKB 배열과 변형 (변형이 없으면 "") */
    public final String xkbLayout, xkbVariant;

    KeyboardLayout(String id, String xkbLayout, String xkbVariant) {
        this.id = id; this.xkbLayout = xkbLayout; this.xkbVariant = xkbVariant;
    }

    /**
     * 게스트에 넘길 배열: 안드로이드에서 읽은 것, 읽지 못했으면 미국 배열. 앱에서 따로 고르는 설정은 0.5.5 에 뺐다
     * @param detected 안드로이드의 배열에서 알아낸 것 ({@link KeyboardLayoutMatch}), 모르면 null
     * @return 넘길 배열 (null 이 아니다)
     */
    public static KeyboardLayout effective(KeyboardLayout detected) { return detected != null ? detected : US; }

    /** @return 게스트 도우미({@code pocketop-keyboard-layout})와 컴포지터 프로세스에 넘기는 꼴: "de", "ch:fr" */
    public String xkb() { return xkbVariant.isEmpty() ? xkbLayout : xkbLayout + ":" + xkbVariant; }

    /** 자리마다 찍히는 글자: 기본·Shift·AltGr ({@link KeyboardGlyphs}) */
    String[] glyphs() { return KeyboardGlyphs.of(id); }

    /** 글자 표의 자리 차례대로의 리눅스 키 번호 ({@link KeyLocations#SLOTS} 와 같은 차례): 숫자 줄, 글자 줄 셋. 역슬래시의 자리는 표에 없다 */
    private static int scanAt(int slot) {
        if (slot == 0) return 41;
        if (slot <= 12) return slot + 1;
        if (slot <= 24) return slot + 3;
        return slot <= 35 ? slot + 5 : slot + 8;
    }

    /**
     * 이 배열에서 그 글자가 찍히는 자리를 찾는다. 수식키 없이 찍히는 것이 먼저고, Shift 로 찍히는 것이 다음이다 (프랑스 배열의 숫자).
     *
     * @param c 찍을 글자
     * @return 리눅스 키 번호, 없으면 0
     */
    public int scan(char c) {
        String[] g = glyphs();
        for (int i = 0; i < 2; i++) {
            int slot = c == KeyboardGlyphs.NONE || c == KeyboardGlyphs.DEAD ? -1 : g[i].indexOf(c);
            if (slot >= 0) return scanAt(slot);
        }
        return 0;
    }

    /**
     * 이 배열에서 그 글자는 Shift 를 눌러야 찍히는가.
     *
     * @param c 글자
     * @return 수식키 없이는 안 찍히고 Shift 로 찍히면 true
     */
    public boolean shifted(char c) { return glyphs()[0].indexOf(c) < 0 && glyphs()[1].indexOf(c) >= 0; }
}
