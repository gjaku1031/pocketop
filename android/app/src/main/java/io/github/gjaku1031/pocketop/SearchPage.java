package io.github.gjaku1031.pocketop;

import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.extension.AppFeatures;
import io.github.gjaku1031.pocketop.input.HangulInput;
import io.github.gjaku1031.pocketop.search.ClipHistory;
import io.github.gjaku1031.pocketop.search.SearchKey;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.SettingEffects;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 모니터의 검색창을 고르는 폰의 페이지 (#160): 쓰기, 여닫는 키, 찾을 것, 클립보드 기록. 런처 확장의 설정이 연다 (규격 3.5 의 {@code search-box}).
 * 클립보드 기록을 켜는 길은 이 페이지 하나다
 */
final class SearchPage {
    final ScrollView view;
    private final PocketopActivity act;
    private final PhoneScreen pocketop;
    private final LinearLayout list;

    SearchPage(PocketopActivity act, PhoneScreen pocketop) {
        this.act = act;
        this.pocketop = pocketop;
        list = SettingsView.column(act);
        view = new ScrollView(act);
        view.setFocusable(false);
        view.setPadding(28, 8, 28, 20);
        view.addView(list);
    }

    private ClipHistory history() { return ((PocketopApp) act.getApplication()).clipHistory(); }

    void draw() {
        PocketopSettings s = act.settings;
        list.removeAllViews();
        // 켜는 확장이 없다: 파일로 깐 확장의 타일이나 설정으로 들어왔다 (AppFeatures.opens). 스위치를 보이면 켠 줄 안다
        if (!((PocketopApp) act.getApplication()).features().on(AppFeatures.Feature.SEARCH_BOX)) {
            list.addView(SettingsView.text(act, Texts.get(R.string.ext_search_official_only), 15, TileGrid.SUB, false), SettingsView.gap(act));
            return;
        }
        toggle(R.string.search_use, R.string.search_use_sub, s.searchBox(), () -> set(PocketopSettings.SEARCH_BOX, s.searchBox() ? "off" : "on"));
        if (!s.searchBox()) return;
        row(Texts.get(R.string.search_key), Texts.get(R.string.search_key_sub), s.searchKey(), true, this::pickKey);
        title(R.string.search_find);
        find(PocketopSettings.Find.APPS, R.string.search_find_apps, R.string.search_find_apps_sub);
        find(PocketopSettings.Find.WINDOWS, R.string.search_find_windows, R.string.search_find_windows_sub);
        find(PocketopSettings.Find.ACTIONS, R.string.search_find_actions, R.string.search_find_actions_sub);
        find(PocketopSettings.Find.CALC, R.string.search_find_calc, R.string.search_find_calc_sub);
        title(R.string.search_clips);
        boolean on = s.clipHistory();
        toggle(R.string.search_clips_use, R.string.search_clips_use_sub, on, () -> set(PocketopSettings.CLIP_HISTORY, on ? "off" : "on"));
        if (on) row(Texts.get(R.string.search_clips_clear), Texts.get(R.string.search_clips_count, history().size()), "", true, () -> { history().clear(); act.toast(PhoneHeadline.Toast.INFO, Texts.get(R.string.search_clips_cleared)); });
    }

    private void title(int text) { list.addView(SettingsView.text(act, Texts.get(text), 15, TileGrid.ACCENT, true), SettingsView.gap(act)); }

    private void find(PocketopSettings.Find f, int name, int sub) {
        boolean on = act.settings.finds(f);
        toggle(name, sub, on, () -> {
            act.settings.setFinds(f, !on);
            SettingEffects.of(act).changed(PocketopSettings.SEARCH_FIND);
        });
    }

    private void toggle(int name, int sub, boolean on, Runnable turn) { row(Texts.get(name), Texts.get(sub), Texts.get(on ? R.string.settings_on : R.string.settings_off), on, turn); }

    private void row(String name, String sub, String value, boolean on, Runnable press) {
        LinearLayout texts = SettingsView.column(act);
        texts.addView(SettingsView.text(act, name, 17, TileGrid.TEXT, true));
        texts.addView(SettingsView.text(act, sub, 13, TileGrid.SUB, false));
        LinearLayout row = new LinearLayout(act);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView side = SettingsView.text(act, value, 16, on ? TileGrid.ON : TileGrid.SUB, true);
        side.setGravity(Gravity.END);
        row.addView(side);
        SettingsView.press(act, row, TileGrid.TILE, () -> {
            press.run();
            draw();
            act.recapture();
        });
        list.addView(row, SettingsView.gap(act));
    }

    private void set(String key, String value) {
        act.settings.setString(key, value);
        SettingEffects.of(act).changed(key);
    }

    private void pickKey() {
        Map<String, Runnable> what = new LinkedHashMap<>();
        for (String k : SearchKey.OFFERED) what.put(k, () -> key(k));
        what.put(Texts.get(R.string.search_key_other), () -> pocketop.moonPage.type(Texts.get(R.string.search_key), Texts.get(R.string.search_key_type), SearchKey.DEFAULT, Texts.get(R.string.page_ok),
                SearchKey::read, this::key, e -> {
                    e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                    e.setText(act.settings.searchKey());
                    e.selectAll();
                }));
        pocketop.ask(Texts.get(R.string.search_key), null, what);
    }

    private void key(String k) {
        // 한/영 키가 먼저다 (KeyRoute): 같은 키로 두면 검색창이 열리지 않는다
        if (k.equals("Ctrl+Space") && HangulInput.toggleKey() == HangulInput.ToggleKey.CTRL_SPACE) { act.toast(PhoneHeadline.Toast.WARN, Texts.get(R.string.search_key_hangul)); return; }
        set(PocketopSettings.SEARCH_KEY, k);
        draw();
    }

    @NotShown("디버그 인텐트의 답")
    String describe() {
        PocketopSettings s = act.settings;
        return "검색창 " + (s.searchBox() ? "켬" : "끔") + " 키=" + s.searchKey() + " 앱=" + s.finds(PocketopSettings.Find.APPS) + " 창=" + s.finds(PocketopSettings.Find.WINDOWS) + " 동작=" + s.finds(PocketopSettings.Find.ACTIONS) + " 계산=" + s.finds(PocketopSettings.Find.CALC) + " " + history();
    }
}
