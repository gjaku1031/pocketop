package io.github.gjaku1031.pocketop.ui;

/**
 * 폰 화면의 모습 한 벌: 색, 글꼴 이름, 배경 그림의 이름({@link Wallpaper}). 저장된 설정에서 나온다 ({@link #of}).
 * 색과 글꼴은 뷰를 만들 때 정해지므로 모습이 바뀌면 폰 화면을 새로 세운다
 */
public record PocketopLook(PocketopColors colors, String font, String wallpaper) {
    /**
     * 저장된 글을 색·글꼴로 푼다.
     *
     * @param saved 설정의 저장된 글 ({@code PocketopSettings#look})
     * @return 폰 화면의 모습
     */
    public static PocketopLook of(io.github.gjaku1031.pocketop.settings.PocketopSettings.Look saved) {
        return new PocketopLook(PocketopColors.of(PocketopColors.read(saved.colors()), Palette.pocketop(saved.background())), saved.font(), saved.wallpaper());
    }

    /** 이제부터 만드는 폰 화면의 뷰가 이 모습이 되게. 메인 스레드에서 */
    public void wear() {
        TileGrid.wear(colors);
        Fonts.setPocketop(font);
    }

    /**
     * 바탕의 색이나 그림만 다르다: 뷰는 그대로 두고 바탕만 다시 칠하면 된다
     *
     * @param o 견줄 앞의 모양
     * @return 글꼴이 같고 바탕 말고 색이 같으면 참
     */
    public boolean sameViews(PocketopLook o) { return font.equals(o.font) && colors.sameButBackground(o.colors); }
}
