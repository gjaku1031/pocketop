package io.github.gjaku1031.pocketop.screen.phone;

import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.PocketopActivity;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.notice.AndroidNotices;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.screen.settings.SettingsView;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.util.List;
import java.util.function.Consumer;

/**
 * 지난 알림 페이지 (#16): 알림 타일로 연다. 무엇을 보이는지는 {@link NoticeBoard},
 * 언제 다시 그리는지는 {@link PhoneScreenPages} 가 정한다 ({@link PhoneScreen} 에서 떼어 냄, #187)
 */
final class NoticePage {
    final ScrollView view;
    private final PocketopActivity act;
    private final LinearLayout list;
    /** 여는 자리가 있는 줄을 눌렀다 */
    private final Consumer<Notices.Opens> open;

    NoticePage(PocketopActivity act, Consumer<Notices.Opens> open) {
        this.act = act;
        this.open = open;
        list = new LinearLayout(act);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(28, 8, 28, 20);
        view = new ScrollView(act);
        view.setFocusable(false);
        view.addView(list);
    }

    private static Drawable round(int color) { return TileGrid.card(color, 18); }

    /** 지난 알림 페이지를 그 줄들로 새로 만든다 ({@link PhoneScreenPages} 가 줄이 바뀔 때만 부른다): 제목, 아래에 결과와 때, 오른쪽에 지우기. 여는 자리가 있는 줄은 누를 수 있다 */
    void show(List<NoticeBoard.Row> rows) {
        list.removeAllViews();
        if (rows.isEmpty()) list.addView(PhoneScreen.label(act, Texts.get(R.string.notice_none), 18, TileGrid.SUB, false));
        for (NoticeBoard.Row r : rows) {
            LinearLayout line = new LinearLayout(act);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setBackground(round(TileGrid.TILE));
            LinearLayout words = new LinearLayout(act);
            words.setOrientation(LinearLayout.VERTICAL);
            words.setPadding(28, 14, 0, 14);
            for (TextView t : new TextView[]{PhoneScreen.label(act, r.title(), 18, TileGrid.TEXT, true), PhoneScreen.label(act, r.sub(), 13, TileGrid.SUB, false)}) {
                t.setSingleLine(false);
                t.setEllipsize(null);
                words.addView(t);
            }
            line.addView(words, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            if (r.past().opens() != null) {
                SettingsView.press(act, line, TileGrid.TILE, () -> open.accept(r.past().opens()));
                line.setPadding(0, 0, 0, 0);   // 여백은 글과 지우기가 저마다 갖고 있다
                line.addView(PhoneScreen.label(act, "›", 24, TileGrid.SUB, true));
            }
            TextView remove = PhoneScreen.label(act, "×", 24, TileGrid.SUB, true);
            remove.setGravity(Gravity.CENTER);
            remove.setContentDescription(Texts.get(R.string.notice_remove, r.title()));
            SettingsView.press(act, remove, TileGrid.TILE, () -> {
                AndroidNotices.of(act).notices.removePast(r.past());
                act.recapture();
            });
            line.addView(remove);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 10, 0, 0);
            list.addView(line, lp);
        }
    }
}
