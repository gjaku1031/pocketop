package io.github.gjaku1031.pocketop.ui;

/**
 * 모니터 화면 틀 색 (Catppuccin Mocha, 0xAARRGGBB). 바탕 → 상단 바 → 카드 → 선택 순으로 밝아짐.
 * 안드로이드 API 를 쓰지 않는 한 곳이다: {@link Theme} 가 이 값을 쓴다.
 */
public final class Palette {
    public static final int CRUST = 0xFF11111B, MANTLE = 0xFF181825, BASE = 0xFF1E1E2E,
            SURFACE0 = 0xFF313244, SURFACE1 = 0xFF45475A, OVERLAY0 = 0xFF6C7086,
            SUBTEXT0 = 0xFFA6ADC8, TEXT = 0xFFCDD6F4, LAVENDER = 0xFFB4BEFE,
            BLUE = 0xFF89B4FA, GREEN = 0xFFA6E3A1,
            RED = 0xFFF38BA8, YELLOW = 0xFFF9E2AF, MAUVE = 0xFFCBA6F7;

    /** Claude 브랜드 주황 '클레이' #D97757 */
    public static final int CLAUDE = 0xFFD97757;

    private Palette() { }

    /**
     * 폰 화면 배경색 설정의 값 → 색: 고를 이름(모두 처음 타일색보다 어둡다)이나 테마의 {@code #rrggbb}. 모르는 값이면 처음 색
     *
     * @param name 설정 값 (고를 이름 또는 "#rrggbb")
     * @return 색 0xAARRGGBB
     */
    public static int pocketop(String name) {
        switch (name) {
            case "black": return 0xFF000000;
            case "graphite": return 0xFF161618;
            case "forest": return 0xFF0C1712;
            case "plum": return 0xFF1A0F1B;
            default:
                Integer c = PocketopColors.parse(name);
                return c == null ? CRUST : c;
        }
    }

    /**
     * "#rrggbb" (게스트 위젯이 읽는 꼴)
     *
     * @param argb 색 (알파는 버린다)
     * @return "#rrggbb"
     */
    public static String hex(int argb) { return String.format("#%06x", argb & 0xFFFFFF); }
}
