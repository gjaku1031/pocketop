package io.github.gjaku1031.pocketop;

import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.report.AndroidCrash;
import io.github.gjaku1031.pocketop.report.SentCrash;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.text.DateFormat;
import java.util.Date;
import java.util.List;

/** 보낸 크래시 보고 (#23): 번호와 때, 줄마다 서버에서 지우기. 설정 안의 페이지다 */
final class CrashPage {
    final ScrollView view;
    private final PocketopActivity act;
    private List<SentCrash> sent = List.of();
    private int waiting;

    CrashPage(PocketopActivity act, ScrollView view) {
        this.act = act;
        this.view = view;
    }

    /** 페이지를 열었다: 다시 읽는다 */
    void shown() {
        AndroidCrash.of(act).mine((all, notYet) -> {
            sent = all;
            waiting = notYet;
            draw();
        });
    }

    private void draw() {
        LinearLayout list = SettingsView.column(act);
        list.addView(SettingsView.text(act, Texts.get(R.string.crash_notice), 13, TileGrid.SUB, false), SettingsView.gap(act));
        if (waiting > 0) list.addView(SettingsView.text(act, Texts.get(R.string.crashes_waiting, waiting), 15, TileGrid.TEXT, false), SettingsView.gap(act));
        if (sent.isEmpty()) list.addView(SettingsView.text(act, Texts.get(R.string.crashes_none), 15, TileGrid.TEXT, false), SettingsView.gap(act));
        else list.addView(SettingsView.text(act, Texts.get(R.string.crashes_number_note), 13, TileGrid.SUB, false), SettingsView.gap(act));
        DateFormat when = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Texts.locale());
        for (SentCrash s : sent) {
            LinearLayout row = new LinearLayout(act), texts = SettingsView.column(act);
            row.setGravity(Gravity.CENTER_VERTICAL);
            texts.addView(SettingsView.text(act, when.format(new Date(s.at())), 17, TileGrid.TEXT, true));
            texts.addView(SettingsView.text(act, Texts.get(R.string.crashes_number, s.id()), 13, TileGrid.SUB, false));
            row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            TextView delete = SettingsView.text(act, Texts.get(R.string.crashes_delete), 15, TileGrid.TEXT, true);
            delete.setGravity(Gravity.CENTER);
            SettingsView.press(act, delete, TileGrid.TILE, () -> {
                delete.setEnabled(false);   // 답이 오기까지 몇 초 걸릴 수 있다
                delete.setAlpha(0.4f);
                AndroidCrash.of(act).delete(s.id(), gone -> {
                    act.toast(gone ? PhoneHeadline.Toast.INFO : PhoneHeadline.Toast.WARN, Texts.get(gone ? R.string.crashes_deleted : R.string.crashes_not_deleted));
                    shown();
                });
            });
            row.addView(delete);
            list.addView(row, SettingsView.gap(act));
        }
        view.removeAllViews();
        view.addView(list);
    }

    @NotShown("디버그 인텐트의 답")
    String describe() { return "보냄 " + sent + ", 기다림 " + waiting; }
}
