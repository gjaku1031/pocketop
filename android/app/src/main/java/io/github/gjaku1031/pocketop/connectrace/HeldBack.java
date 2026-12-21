package io.github.gjaku1031.pocketop.connectrace;

/**
 * 상주가 앱에 알리는 물러난 상태 (ADR-0075): 지금(모니터가 없으면 마지막으로) 붙은 모니터가 목표 주사율을 버티지 못해 무엇으로 쓰는가.
 * 모니터를 가리는 값은 들지 않는다. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 *
 * @param epoch  기억의 세대 (앱이 올린다. 다르면 이미 지운 것이다)
 * @param count  이 세대에 기억하는 모니터 수
 * @param goalHz 버티지 못한 목표 주사율 (Hz). 지금 모니터가 물러난 모니터가 아니면 0
 * @param usedHz 대신 쓰는 주사율 (정수로 반올림한 Hz)
 * @param at     물러난 시각 (epoch ms)
 */
public record HeldBack(int epoch, int count, int goalHz, int usedHz, long at) {
    /** 물러난 것이 없다 */
    public static final HeldBack NONE = new HeldBack(0, 0, 0, 0, 0);
    private static final String HEAD = "v1 ";

    /**
     * 지금 모니터가 물러난 모니터인가.
     *
     * @return 그러면 true
     */
    public boolean now() { return goalHz > 0; }

    /** 파일에 적는 한 줄 */
    String text() { return HEAD + epoch + " " + count + " " + goalHz + " " + usedHz + " " + at; }

    /** {@link #text} 를 읽는다. 없거나 모르는 꼴이면 {@link #NONE} */
    static HeldBack parse(String s) {
        if (s == null || !s.startsWith(HEAD)) return NONE;
        String[] f = s.substring(HEAD.length()).trim().split(" ");
        if (f.length != 5) return NONE;
        try {
            return new HeldBack(Integer.parseInt(f[0]), Integer.parseInt(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3]), Long.parseLong(f[4]));
        } catch (NumberFormatException e) {
            return NONE;
        }
    }

    /** 앱의 지금 세대로 본 것: 세대가 다르면 이미 지운 기억이다 */
    HeldBack inEpoch(int nowEpoch) { return epoch == nowEpoch ? this : NONE; }
}
