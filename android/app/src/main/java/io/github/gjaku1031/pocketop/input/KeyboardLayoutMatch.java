package io.github.gjaku1031.pocketop.input;

/**
 * 안드로이드에서 고른 물리 키보드 배열과 가장 가까운 XKB 배열 고르기 (#30, 결정 73·91).
 * 안드로이드는 고른 배열의 이름을 앱에 알려 주지 않는다. 자리마다 찍히는 글자는 읽을 수 있어({@link KeyLocations#glyphs})
 * 그것을 배열마다의 글자 표({@link KeyboardGlyphs})와 견준다. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
public final class KeyboardLayoutMatch {
    private KeyboardLayoutMatch() { }

    /**
     * 기본·Shift 글자 가운데 이만큼은 맞아야 고른다. 같은 나라 배열이라도 안드로이드와 xkeyboard-config 가 몇 자리는 다르게 적어
     * 다 맞기를 바랄 수 없고, 너무 낮추면 표에 없는 배열(그리스어 등)이 숫자 줄만 맞아 엉뚱한 것으로 간다.
     */
    static final float ENOUGH = 0.9f;
    /**
     * 기본·Shift 가 똑같이 맞은 배열끼리는 AltGr 글자가 이만큼 더 맞아야 표의 앞쪽 것을 밀어낸다. 하나둘은 우연이다:
     * 안드로이드의 기본 배열은 왼쪽 Alt 에 단 글자(Alt+s = ß, Alt+c = ç)와 죽은 키도 AltGr 자리에 돌려준다.
     * 죽은 키는 어느 악센트인지 가르지 않으므로 AltGr 에서는 세지 않는다.
     */
    static final int ALTGR_MARGIN = 3;
    /** 읽은 글자가 이보다 적으면 견주지 않는다 (글자판이 없는 장치). 기본·Shift 두 줄의 2/3 */
    static final int MIN_READ = KeyboardGlyphs.SLOTS * 2 * 2 / 3;

    /**
     * @param read 자리마다 읽은 글자 셋(기본·Shift·AltGr). 차례와 표시({@link KeyboardGlyphs#NONE}·{@code DEAD})는 글자 표와 같다
     * @return 가장 가까운 배열. 충분히 맞는 것이 없으면 null
     */
    public static KeyboardLayout nearest(String[] read) {
        if (read == null || read.length != 3) return null;
        int counted = known(read[0]) + known(read[1]);
        if (counted < MIN_READ) return null;
        // 기본·Shift 가 가장 많이 맞는 배열들. 여럿이면(미국·폴란드·루마니아는 AltGr 글자만 다르다) 표의 앞쪽이 먼저다
        KeyboardLayout first = null, byAltGr = null;
        int most = -1, firstAltGr = 0, mostAltGr = -1;
        for (KeyboardLayout l : KeyboardLayout.values()) {
            String[] g = l.glyphs();
            int same = same(read[0], g[0], true) + same(read[1], g[1], true);
            if (same < most) continue;
            int altGr = same(read[2], g[2], false);
            if (same > most) { most = same; first = l; firstAltGr = altGr; byAltGr = null; mostAltGr = -1; }
            if (altGr > mostAltGr) { byAltGr = l; mostAltGr = altGr; }
        }
        if (most < ENOUGH * counted) return null;
        return mostAltGr - firstAltGr >= ALTGR_MARGIN ? byAltGr : first;
    }

    /**
     * 바깥 키보드가 여럿일 때: 미국 배열이 아닌 것이 있으면 그것(여럿이면 먼저 붙은 것)이다. 사용자가 안드로이드 설정에서 일부러 고른
     * 배열이고, 마우스 수신기처럼 글자판으로 잡히는 장치는 기본 배열(미국)로 남아 있다.
     * @param each 키보드마다 {@link #nearest} 의 답 (모르면 null)
     * @return 하나도 알아내지 못했으면 null
     */
    public static KeyboardLayout among(java.util.List<KeyboardLayout> each) {
        KeyboardLayout any = null;
        for (KeyboardLayout l : each) {
            if (l != null && l != KeyboardLayout.US) return l;
            if (l != null) any = l;
        }
        return any;
    }

    /** 안드로이드가 글자를 준 자리의 수 */
    private static int known(String read) {
        int n = 0;
        for (int i = 0; i < read.length(); i++) if (read.charAt(i) != KeyboardGlyphs.NONE) n++;
        return n;
    }

    /** 안드로이드가 글자를 준 자리 가운데 표와 같은 것의 수. dead 가 false 면 죽은 키끼리는 세지 않는다 */
    private static int same(String read, String glyphs, boolean dead) {
        int n = 0;
        for (int i = 0; i < read.length() && i < glyphs.length(); i++) {
            char c = read.charAt(i);
            if (c != KeyboardGlyphs.NONE && c == glyphs.charAt(i) && (dead || c != KeyboardGlyphs.DEAD)) n++;
        }
        return n;
    }
}
