package io.github.gjaku1031.pocketop;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.backup.ImportReport;
import io.github.gjaku1031.pocketop.backup.ImportResults;
import io.github.gjaku1031.pocketop.command.PocketopCommands;
import io.github.gjaku1031.pocketop.notice.AndroidNotices;
import io.github.gjaku1031.pocketop.screen.guide.GuideViews;
import io.github.gjaku1031.pocketop.screen.notice.PhoneModal;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.Theme;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 백업에서 가져온 뒤의 한 화면: 옮긴 것, 옮기지 않은 것, 할 일. 꾸러미를 깔 때 더할 저장소를 여기서 하나씩 뺀다 */
public final class ImportResultActivity extends Activity {
    private GuideViews.Page page;
    private GuideViews views;
    private PhoneModal modal;
    private ImportResults results;
    /** 빼기로 한 저장소의 주소 */
    private final List<String> skip = new ArrayList<>();
    private boolean installing;
    /** 마지막 설치가 안 된 까닭 */
    private String failed;

    /**
     * 아직 보이지 않은 결과가 있으면 띄운다. 앱이 다시 뜬 뒤에 부른다. 아무 스레드에서나.
     *
     * @param c 아무 Context
     */
    static void showUnseen(Context c) {
        if (new ImportResults(c).takeUnseen()) c.startActivity(new Intent(c, ImportResultActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        page = GuideViews.page(this);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        views = new GuideViews(this);
        modal = new PhoneModal(this, AndroidNotices.of(this));
        results = new ImportResults(this);
        page.title().setText(Texts.get(R.string.cmd_import_result_title));
        draw();
    }

    @Override protected void onResume() {
        super.onResume();
        modal.start();
    }

    @Override protected void onPause() {
        modal.stop();
        super.onPause();
    }

    private void draw() {
        LinearLayout body = page.body();
        body.removeAllViews();
        page.buttons().removeAllViews();
        ImportReport r = results.last();
        if (failed != null) {
            TextView t = views.para(failed);
            t.setTextColor(Theme.RED);
            body.addView(t);
        }
        for (ImportReport.Section s : r == null ? List.<ImportReport.Section>of() : r.sections()) {
            body.addView(views.heading(s.title()));
            for (String l : s.lines()) body.addView(views.para(l));
        }
        if (r != null && r.waiting()) {
            if (!r.addresses().isEmpty()) {
                body.addView(views.heading(Texts.get(R.string.import_sources_title)));
                body.addView(views.para(Texts.get(R.string.import_sources_sub)));
                for (String a : r.addresses()) body.addView(source(a));
            }
            button(Texts.get(installing ? R.string.import_installing : R.string.import_install), Theme.BLUE, Theme.CRUST, installing ? null : this::install);
        }
        button(Texts.get(R.string.guide_home), Theme.SURFACE0, Theme.TEXT, this::finish);
    }

    private CheckBox source(String address) {
        CheckBox b = new CheckBox(this);
        b.setText(address);
        b.setTextColor(Theme.TEXT);
        b.setTextSize(15);
        b.setChecked(!skip.contains(address));
        b.setEnabled(!installing);
        b.setOnCheckedChangeListener((v, on) -> { if (on) skip.remove(address); else if (!skip.contains(address)) skip.add(address); });
        return b;
    }

    /** 명령을 지난다: 무엇이 깔리고 어느 저장소가 들어가는지는 그 명령의 허용 창이 모두 보인다 */
    private void install() {
        installing = true;
        failed = null;
        draw();
        List<String> first = new ArrayList<>();
        for (String a : skip) first.add(a.split(" ")[0]);
        PocketopCommands.get(this).screen.run("backup_packages", () -> first.isEmpty() ? Map.of() : Map.of("skip", String.join(" ", first)), reply -> runOnUiThread(() -> {
            installing = false;
            failed = reply.error ? reply.text : null;
            if (!isDestroyed()) draw();
        }));
    }

    private void button(String label, int bg, int fg, Runnable press) { page.buttons().addView(views.pill(label, bg, fg, press), GuideViews.wrap()); }
}
