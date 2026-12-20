package io.github.gjaku1031.pocketop.screen.settings;

import android.util.Log;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import io.github.gjaku1031.pocketop.PocketopActivity;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.io.IOException;
import java.util.List;

/** 설정 안의 라이선스 목록과 글 하나 ({@link PhoneScreen} 에서 떼어 냄, #187) */
public final class LicensePage {
    /** 목록 페이지와 글 페이지 */
    public final ScrollView list, doc;
    private final PocketopActivity act;
    /** 목록에서 하나를 골랐다: 글 페이지를 연다 */
    private final Runnable opened;
    private Legal.Doc shown;

    public LicensePage(PocketopActivity act, ScrollView list, ScrollView doc, Runnable opened) {
        this.act = act;
        this.list = list;
        this.doc = doc;
        this.opened = opened;
    }

    /** 모습이 바뀌어 새로 세운 폰 화면이 보던 글을 잇는다 */
    public void succeed(LicensePage old) { shown = old.shown; }

    private List<Legal.Doc> legal() {
        try {
            return Legal.list(act.getAssets());
        } catch (IOException e) {
            Log.w(PocketopActivity.TAG, "라이선스 목록을 읽지 못함", e);
            return List.of();
        }
    }

    public void drawList() {
        LinearLayout rows = SettingsView.column(act);
        for (Legal.Doc d : legal()) {
            LinearLayout row = SettingsView.column(act);
            row.addView(SettingsView.text(act, d.name(), 17, TileGrid.TEXT, true));
            row.addView(SettingsView.text(act, d.path(), 13, TileGrid.SUB, false));
            SettingsView.press(act, row, TileGrid.TILE, () -> { shown = d; opened.run(); });
            rows.addView(row, SettingsView.gap(act));
        }
        list.removeAllViews();
        list.addView(rows);
    }

    /** @return 머리줄에 쓸 이름. 고른 것이 없으면 (디버그로 바로 연 때) null */
    public String drawDoc() {
        doc.removeAllViews();
        if (shown == null) return null;
        try {
            doc.addView(SettingsView.text(act, Legal.text(act.getAssets(), shown), 13, TileGrid.TEXT, false));
        } catch (IOException e) {
            Log.w(PocketopActivity.TAG, "라이선스를 읽지 못함: " + shown.path(), e);
        }
        doc.scrollTo(0, 0);
        return shown.name();
    }

    /** 디버그 답 */
    public String describeList() { return legal().toString(); }

    public String describeDoc() { return String.valueOf(shown); }
}
