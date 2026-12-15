package io.github.gjaku1031.pocketop;

import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.extension.AndroidDeclaredPort;
import io.github.gjaku1031.pocketop.extension.Declared;
import io.github.gjaku1031.pocketop.extension.DeclaredWidgets;
import io.github.gjaku1031.pocketop.extension.Theme;
import io.github.gjaku1031.pocketop.extension.ThemeWork;
import io.github.gjaku1031.pocketop.extension.WornTheme;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.util.function.Consumer;

/**
 * 테마 페이지 (#43): 깔린 테마를 입히고 벗긴다. 설정 안의 페이지이고 모양은 {@link WidgetPage} 와 같다.
 * 무엇을 보이는지는 {@link ThemeRows}, 고른 뒤의 일은 {@link ThemeWork}. 입히면 폰 화면이 새로 세워져 이 페이지도 새것이 된다
 */
final class ThemePage {
    final ScrollView view;
    private final PocketopActivity act;
    private final LinearLayout list;
    private final Consumer<ThemeRows.Row> press;
    private ThemeRows.Shown drawn;

    /** @param press 지금 모습이 아닌 줄을 눌렀다 */
    ThemePage(PocketopActivity act, Consumer<ThemeRows.Row> press) {
        this.act = act;
        this.press = press;
        list = SettingsView.column(act);
        view = new ScrollView(act);
        view.setFocusable(false);
        view.setPadding(28, 8, 28, 20);
        view.addView(list);
    }

    private static Declared declared(PocketopActivity act) { return ((PocketopApp) act.getApplicationContext()).declared(); }

    /** 입은 테마 ({@link Theme#key}). 없으면 null */
    private static String worn(PocketopActivity act) {
        WornTheme w = WornTheme.read(act.settings.theme());
        return w == null || w.state() == WornTheme.State.PUTTING || w.state() == WornTheme.State.TAKING ? null : w.theme();
    }

    /** 설정 › 모양의 줄에 보일 지금 테마 */
    static String now(PocketopActivity act) { return ThemeRows.now(Theme.of(declared(act)), worn(act)); }

    private ThemeRows.Shown shown() {
        Declared d = declared(act);
        return ThemeRows.of(Theme.of(d), worn(act), ((PocketopApp) act.getApplicationContext()).themeWork().doing(), AndroidDeclaredPort.desktop(), DeclaredWidgets.names(d));
    }

    /** 보일 것이 그대로면 손대지 않는다 */
    void draw() {
        ThemeRows.Shown now = shown();
        if (now.equals(drawn)) return;
        drawn = now;
        list.removeAllViews();
        for (ThemeRows.Row r : now.rows()) list.addView(row(r), SettingsView.gap(act));
        if (now.empty() != null) list.addView(SettingsView.text(act, now.empty(), 15, TileGrid.SUB, false), SettingsView.gap(act));
    }

    private View row(ThemeRows.Row r) {
        LinearLayout texts = SettingsView.column(act);
        texts.addView(SettingsView.text(act, r.name(), 17, TileGrid.TEXT, true));
        if (r.owner() != null) texts.addView(SettingsView.text(act, r.owner(), 13, TileGrid.SUB, false));
        texts.addView(SettingsView.text(act, r.sub(), 13, TileGrid.SUB, false));
        LinearLayout row = new LinearLayout(act);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (r.state() != null) {
            TextView side = SettingsView.text(act, r.state(), 16, r.on() ? TileGrid.ON : TileGrid.SUB, true);
            side.setGravity(Gravity.END);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginStart(SettingsView.gap(act).topMargin * 2);
            row.addView(side, lp);
        }
        SettingsView.press(act, row, r.on() ? TileGrid.PRESSED : TileGrid.TILE, () -> {
            if (!r.on()) press.accept(r);
            act.recapture();
        });
        return row;
    }

    /** 디버그 {@code gui page} 의 답 */
    String describe() { return shown().toString(); }
}
