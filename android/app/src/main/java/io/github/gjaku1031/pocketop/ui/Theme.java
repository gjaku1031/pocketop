package io.github.gjaku1031.pocketop.ui;

import android.graphics.Color;
import android.graphics.Typeface;

/** 모니터 화면 틀 색·글꼴 (Catppuccin Mocha). 바탕 → 상단 바 → 카드 → 선택 순으로 밝아짐 */
public final class Theme {
    /** 색은 {@link Palette} 한 곳에 (데스크탑 위 막대도 같은 값, #421) */
    public static final int CRUST = Palette.CRUST, MANTLE = Palette.MANTLE, BASE = Palette.BASE,
            SURFACE0 = Palette.SURFACE0, SURFACE1 = Palette.SURFACE1, OVERLAY0 = Palette.OVERLAY0,
            SUBTEXT0 = Palette.SUBTEXT0, TEXT = Palette.TEXT, LAVENDER = Palette.LAVENDER,
            BLUE = Palette.BLUE, GREEN = Palette.GREEN,
            RED = Palette.RED, YELLOW = Palette.YELLOW, MAUVE = Palette.MAUVE;

    /** 화면 틀 글꼴 (터미널 밖) */
    public static final Typeface UI = Fonts.ui(Fonts.UiWeight.REGULAR, Typeface.create("sans-serif", Typeface.NORMAL)),
            UI_MEDIUM = Fonts.ui(Fonts.UiWeight.MEDIUM, Typeface.create("sans-serif-medium", Typeface.NORMAL)),
            UI_BOLD = Fonts.ui(Fonts.UiWeight.BOLD, Typeface.create("sans-serif", Typeface.BOLD));

    // Nerd Font 아이콘
    public static final String I_SIDEBAR = "\uf0db", I_FOLDER = "\uf07b", I_FOLDER_OPEN = "\uf07c", I_PHONE = "\uf10b",
            I_TAB = "\uf2d0", I_TERMINAL = "\uf120", I_CLOUD = "\uf0c2", I_COPY = "\uf0c5", I_PASTE = "\uf0ea",
            I_PEN = "\uf040", I_SPLIT_R = "\ueb56", I_SPLIT_D = "\ueb57", I_ZOOM = "\uf065", I_UNZOOM = "\uf066",
            I_MOUSE = "\uf245", I_CLOSE = "\uf00d", I_PLUS = "\uf067",
            I_SEARCH = "\uf002", I_GLOBE = "\uf0ac", I_CLAUDE = "\uec82", I_OPENAI = "\uec81", I_GOOGLE = "\uf1a0";

    public static final int CLAUDE = Palette.CLAUDE, CODEX = Color.rgb(230, 230, 230), ANTIGRAVITY = Color.rgb(66, 133, 244);

    private Theme() { }
}
