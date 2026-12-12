package io.github.gjaku1031.pocketop;

import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.pacesetter.ActualRefreshFeed;
import io.github.gjaku1031.pocketop.pacesetter.MonitorFeed;
import io.github.gjaku1031.pocketop.report.AndroidReport;
import io.github.gjaku1031.pocketop.report.DeepDiagnosis;
import io.github.gjaku1031.pocketop.report.Report;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.io.IOException;
import java.util.List;

/**
 * 문제 보고 페이지 (#29): 깊은 진단 스위치, 저장과 공유, 보고의 모든 줄. 설정 안의 페이지다.
 * 열 때 한 번 모으고, 보인 그 글을 저장하고 공유한다. 사람이 공유를 고르기 전에는 폰 밖으로 나가는 것이 없다.
 * 깊은 진단을 켜는 명령은 두지 않는다: 사람이 켜는 것이다 (결정 56).
 */
final class ReportPage {
    final LinearLayout view;
    private final DeckActivity act;
    private final TextView deep, status;
    private final Lines lines = new Lines();
    /** 보이고 있는 보고. 모으는 중이면 null */
    private Report report;
    /** 열 때마다 는다: 늦게 끝난 앞의 모으기가 새것을 덮지 않게 */
    private int opened;

    ReportPage(DeckActivity act) {
        this.act = act;
        view = SettingsView.column(act);
        view.setPadding(28, 8, 28, 20);
        deep = button(this::toggleDeep);
        status = SettingsView.text(act, "", 13, TileGrid.SUB, false);
        LinearLayout out = new LinearLayout(act);
        out.addView(named(R.string.report_save, () -> store(false)), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        out.addView(named(R.string.report_share, () -> store(true)), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        ListView list = new ListView(act);
        list.setFocusable(false);
        list.setDivider(null);
        list.setAdapter(lines);
        view.addView(deep, SettingsView.gap(act));
        view.addView(out, SettingsView.gap(act));
        view.addView(status, SettingsView.gap(act));
        view.addView(list, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
    }

    private TextView button(Runnable r) {
        TextView t = SettingsView.text(act, "", 17, TileGrid.TEXT, true);
        SettingsView.press(act, t, TileGrid.TILE, r);
        return t;
    }

    private TextView named(int name, Runnable r) {
        TextView t = button(r);
        t.setTag(name);
        return t;
    }

    /** 페이지를 열었다: 다시 모은다 */
    void shown() {
        int mine = ++opened;
        report = null;
        lines.set(List.of());
        draw();
        List<String> monitor = List.of(MonitorFeed.of(act).monitor().describe(), ActualRefreshFeed.of(act).describe());
        new Thread(() -> {
            Report made = AndroidReport.collect(act, monitor);
            act.runOnUiThread(() -> {
                if (mine != opened) return;
                report = made;
                lines.set(made.lines());
                draw();
            });
        }, "deck-report").start();
    }

    /** 스위치와 안내를 다시 적는다. 남은 시간은 열려 있는 동안 1분마다 줄어든다 */
    void draw() {
        long left = DeepDiagnosis.of(act).leftMs();
        deep.setText(left > 0 ? Texts.get(R.string.report_deep_on, (int) ((left + 59_999) / 60_000)) : Texts.get(R.string.report_deep_off));
        status.setText(report == null ? Texts.get(R.string.report_collecting) : Texts.get(R.string.report_note));
        LinearLayout out = (LinearLayout) view.getChildAt(1);
        for (int n = 0; n < out.getChildCount(); n++) {
            TextView t = (TextView) out.getChildAt(n);
            t.setText(Texts.get((Integer) t.getTag()));
            t.setAlpha(report == null ? 0.4f : 1);
        }
        view.removeCallbacks(redraw);
        if (left > 0) view.postDelayed(redraw, left % 60_000 + 100);
    }

    private final Runnable redraw = this::redraw;

    private void redraw() { if (view.isShown()) draw(); }

    private void toggleDeep() {
        DeepDiagnosis d = DeepDiagnosis.of(act);
        if (d.leftMs() > 0) d.stop(); else d.start();
        draw();
    }

    /** 보인 글을 파일로. 공유면 그 파일을 다른 앱에 건넨다 */
    private void store(boolean share) {
        Report r = report;
        if (r == null) return;
        new Thread(() -> {
            try {
                Uri u = AndroidReport.save(act, r);
                act.runOnUiThread(() -> { if (share) share(u); else act.toast(PhoneHeadline.Toast.INFO, Texts.get(R.string.report_saved)); });
            } catch (IOException | RuntimeException e) {
                String why = FailureText.of(DeckActivity.TAG, Texts.get(R.string.report_not_saved), e);
                act.runOnUiThread(() -> act.toast(PhoneHeadline.Toast.WARN, why));
            }
        }, "deck-report-save").start();
    }

    private void share(Uri u) {
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.setClipData(ClipData.newRawUri(null, u));   // 고르기 창이 읽기 허락을 이어 준다
        try {
            act.startActivity(Intent.createChooser(i, null));
        } catch (ActivityNotFoundException e) {
            android.util.Log.w(DeckActivity.TAG, "보고를 공유할 앱이 없음", e);
            act.toast(PhoneHeadline.Toast.WARN, Texts.get(R.string.report_not_shared));
        }
    }

    String describe() { return deep.getText() + " | " + status.getText() + " | " + lines.getCount(); }

    /** 줄마다 뷰 하나: 수천 줄을 글 하나로 그리면 화면이 멈춘다 */
    private final class Lines extends BaseAdapter {
        private List<String> all = List.of();

        void set(List<String> l) { all = l; notifyDataSetChanged(); }

        @Override public int getCount() { return all.size(); }
        @Override public Object getItem(int n) { return all.get(n); }
        @Override public long getItemId(int n) { return n; }
        @Override public View getView(int n, View old, ViewGroup parent) {
            TextView t = old instanceof TextView ? (TextView) old : SettingsView.text(act, "", 12, TileGrid.TEXT, false);
            t.setTypeface(Typeface.MONOSPACE);
            t.setText(all.get(n));
            return t;
        }
    }
}
