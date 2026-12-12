package io.github.gjaku1031.pocketop.setup;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.ui.Theme;

/** 권한 화면과 설치 가이드의 글·단추 모양 */
public final class GuideViews {
    private final Context c;

    public GuideViews(Context c) { this.c = c; }

    /** 제목, 굴러가는 몸통, 아래 단추 줄 */
    public record Page(TextView title, LinearLayout body, LinearLayout buttons) { }

    public static Page page(Activity act) {
        act.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        GuideViews v = new GuideViews(act);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.CRUST);
        root.setPadding(56, 36, 56, 28);
        TextView title = v.text("", 24, Theme.TEXT, true);
        root.addView(title);
        ScrollView scroll = new ScrollView(act);
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, 18, 0, 18);
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout buttons = new LinearLayout(act);
        buttons.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        root.addView(buttons);
        act.setContentView(root);
        return new Page(title, body, buttons);
    }

    public TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(bold ? Theme.UI_BOLD : Theme.UI);
        return t;
    }

    public TextView para(String s) {
        TextView t = text(s, 15, Theme.SUBTEXT0, false);
        t.setLineSpacing(6, 1f);
        t.setPadding(0, 6, 0, 6);
        return t;
    }

    public TextView heading(String s) {
        TextView t = text(s, 17, Theme.TEXT, true);
        t.setPadding(0, 26, 0, 2);
        return t;
    }

    /** @param press null 이면 막힌 단추: 흐리고 눌리지 않는다 */
    public TextView pill(String label, int bg, int fg, Runnable press) {
        TextView t = text(label, 16, fg, true);
        t.setPadding(44, 22, 44, 22);
        GradientDrawable d = new GradientDrawable();
        d.setColor(bg);
        d.setCornerRadius(18);
        t.setBackground(d);
        t.setEnabled(press != null);
        if (press == null) t.setAlpha(0.4f);
        else t.setOnClickListener(v -> press.run());
        return t;
    }

    /** 글만큼의 너비, 위아래 사이 */
    public static LinearLayout.LayoutParams wrap() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 10, 14, 4);
        return lp;
    }
}
