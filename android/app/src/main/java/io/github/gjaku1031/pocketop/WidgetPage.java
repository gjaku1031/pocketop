package io.github.gjaku1031.pocketop;

import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.util.List;

/**
 * 위젯 배치 페이지 (#120): 자리마다 위젯을 켜고 끄고 차례를 바꾸고, 오른쪽 칸을 칸째로 끈다 (#140). 설정 안의 페이지다. 무엇을 보이는지는 {@link WidgetPlaces}, 하는 일은 {@link PhoneWidgets}.
 * 누르면 바로 옆의 오른쪽 칸과 머리줄이 바뀐다: 따로 저장하는 것이 없다
 */
final class WidgetPage {
    final ScrollView view;
    private final PocketopActivity act;
    private final PhoneWidgets widgets;
    private final LinearLayout list;
    private List<WidgetPlaces.Place> drawn = List.of();

    WidgetPage(PocketopActivity act, PhoneWidgets widgets) {
        this.act = act;
        this.widgets = widgets;
        list = SettingsView.column(act);
        view = new ScrollView(act);
        view.setFocusable(false);
        view.setPadding(28, 8, 28, 20);
        view.addView(list);
        widgets.onChange(() -> { if (view.getVisibility() == View.VISIBLE) draw(); });
    }

    /** 위젯의 값이 올 때마다 불린다: 보일 것이 그대로면 손대지 않는다 */
    void draw() {
        List<WidgetPlaces.Place> now = widgets.places();
        if (now.equals(drawn)) return;
        drawn = now;
        list.removeAllViews();
        for (WidgetPlaces.Place p : now) {
            list.addView(SettingsView.text(act, p.title(), 15, TileGrid.ACCENT, true), SettingsView.gap(act));
            if (p.note() != null) list.addView(SettingsView.text(act, p.note(), 13, TileGrid.SUB, false), SettingsView.gap(act));
            if (p.toggle() != null) list.addView(toggle(p.toggle()), SettingsView.gap(act));
            if (p.empty() != null) list.addView(SettingsView.text(act, p.empty(), 15, TileGrid.TEXT, false), SettingsView.gap(act));
            for (WidgetPlaces.Row r : p.rows()) list.addView(row(r), SettingsView.gap(act));
        }
    }

    /** 오른쪽 칸 보이기 (#140) */
    private View toggle(WidgetPlaces.Toggle t) {
        LinearLayout texts = SettingsView.column(act);
        texts.addView(SettingsView.text(act, t.name(), 17, TileGrid.TEXT, true));
        texts.addView(SettingsView.text(act, t.sub(), 13, TileGrid.SUB, false));
        return pressed(texts, t.on(), () -> widgets.showSide(!t.on()));
    }

    /** 줄을 누르면 켜고 끈다. 그 안의 단추: 다시 해 보기, 앞으로, 뒤로 */
    private View row(WidgetPlaces.Row r) {
        LinearLayout texts = SettingsView.column(act);
        texts.addView(SettingsView.text(act, r.name(), 17, r.on() ? TileGrid.TEXT : TileGrid.SUB, true));
        if (r.owner() != null) texts.addView(SettingsView.text(act, r.owner(), 13, TileGrid.SUB, false));
        if (r.why() != null) {
            texts.addView(SettingsView.text(act, r.why(), 13, TileGrid.WARN, false));
            LinearLayout.LayoutParams lp = SettingsView.gap(act);
            lp.width = LinearLayout.LayoutParams.WRAP_CONTENT;
            texts.addView(button(Texts.get(R.string.widgets_retry), 15, () -> widgets.retry(r.id())), lp);
        }
        return pressed(texts, r.on(), () -> widgets.turn(r.id(), !r.on()),
                arrow("↑", R.string.widgets_up, r.up(), () -> widgets.move(r.id(), -1)),
                arrow("↓", R.string.widgets_down, r.down(), () -> widgets.move(r.id(), 1)));
    }

    /** 글과 단추들, 오른쪽 끝에 켬이나 끔. 줄을 누르면 turn */
    private View pressed(View texts, boolean on, Runnable turn, View... buttons) {
        LinearLayout row = new LinearLayout(act);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        for (View b : buttons) row.addView(b);
        TextView side = SettingsView.text(act, Texts.get(on ? R.string.settings_on : R.string.settings_off), 16, on ? TileGrid.ON : TileGrid.SUB, true);
        side.setGravity(Gravity.END);
        side.setMinEms(3);   // 켬과 끔의 너비가 달라도 화살표가 움직이지 않게
        row.addView(side);
        SettingsView.press(act, row, TileGrid.TILE, () -> press(turn));
        return row;
    }

    private View arrow(String sign, int name, boolean can, Runnable r) {
        TextView b = button(sign, 22, can ? r : () -> { });   // 끝에서도 누름을 받는다: 흘리면 줄이 눌려 위젯이 꺼진다
        b.setContentDescription(Texts.get(name));
        b.setAlpha(can ? 1 : 0.3f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(SettingsView.gap(act).topMargin * 2);
        b.setLayoutParams(lp);
        return b;
    }

    private TextView button(String text, float sp, Runnable r) {
        TextView b = SettingsView.text(act, text, sp, TileGrid.TEXT, true);
        b.setGravity(Gravity.CENTER);
        SettingsView.press(act, b, TileGrid.PRESSED, () -> press(r));
        return b;
    }

    private void press(Runnable r) {
        r.run();
        act.recapture();
    }

    /** 디버그 {@code gui page} 의 답 */
    String describe() { return widgets.places().toString(); }
}
