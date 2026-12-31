package io.github.gjaku1031.pocketop.screen.guide;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.ui.Theme;

/** 권한 화면과 설치 가이드의 글·단추 모양 */
public final class GuideViews {
    private final Context c;

    /**
     * 글·단추를 만드는 도구를 만든다.
     *
     * @param c 그릴 화면의 Context
     */
    public GuideViews(Context c) { this.c = c; }

    /** 제목, 굴러가는 몸통, 아래 단추 줄 */
    public record Page(TextView title, LinearLayout body, LinearLayout buttons) { }

    /**
     * Activity 에 안내 페이지의 틀을 세운다 (화면은 켜 둔다).
     *
     * @param act 틀을 세울 Activity (setContentView 를 바꾼다)
     * @return 제목·몸통·단추 줄
     */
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
        scroll.setDefaultFocusHighlightEnabled(false);   // 키보드로 짚으면 기본 강조가 글 전체를 회색으로 덮는다. 초점은 둔다: 화살표로 굴린다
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

    /**
     * 글 하나를 만든다.
     *
     * @param s     글
     * @param sp    글자 크기 (sp)
     * @param color 글자색 0xAARRGGBB
     * @param bold  굵게
     * @return 글 뷰
     */
    public TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(bold ? Theme.UI_BOLD : Theme.UI);
        return t;
    }

    /**
     * 설명 문단을 만든다 (흐린 글, 줄 사이를 띄운다).
     *
     * @param s 글
     * @return 글 뷰
     */
    public TextView para(String s) {
        TextView t = text(s, 15, Theme.SUBTEXT0, false);
        t.setLineSpacing(6, 1f);
        t.setPadding(0, 6, 0, 6);
        return t;
    }

    /**
     * 작은 제목을 만든다 (위를 띄운다).
     *
     * @param s 글
     * @return 글 뷰
     */
    public TextView heading(String s) {
        TextView t = text(s, 17, Theme.TEXT, true);
        t.setPadding(0, 26, 0, 2);
        return t;
    }

    /** 그림 안내의 줄 하나. tap 은 거기서 할 일, 누르지 않고 지나가는 줄이면 null */
    public record Line(String text, String tap) { }

    /**
     * 폰 설정 화면을 흉내 낸 그림: 누를 줄에 테두리와 할 일을 단다. 글자라서 언어를 따르고 글자 크기를 따른다
     *
     * @param lines 위에서부터의 줄들
     * @return 그림
     */
    public LinearLayout picture(Line... lines) {
        LinearLayout p = new LinearLayout(c);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setBackground(box(Theme.MANTLE, 0));
        p.setPadding(20, 14, 20, 14);
        for (Line l : lines) {
            LinearLayout row = new LinearLayout(c);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(26, 18, 26, 18);
            row.setBackground(box(Theme.SURFACE0, l.tap == null ? 0 : Theme.BLUE));
            row.addView(text(l.text, 14, Theme.TEXT, false), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            if (l.tap != null) {
                TextView tap = text(l.tap, 13, Theme.BLUE, true);
                tap.setPadding(20, 0, 0, 0);
                row.addView(tap);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 6, 0, 6);
            p.addView(row, lp);
        }
        return p;
    }

    /** @param line 테두리 색, 0 이면 없음 */
    private static GradientDrawable box(int bg, int line) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(bg);
        d.setCornerRadius(18);
        if (line != 0) d.setStroke(3, line);
        return d;
    }

    /** 짚은 단추: 밝은 고리와 단추 사이에 틈을 둔다. 바로 붙은 테두리는 파란 단추에서 보이지 않는다 */
    private static LayerDrawable ring(int bg) {
        LayerDrawable d = new LayerDrawable(new Drawable[] {box(Theme.TEXT, 0), box(Theme.CRUST, 0), box(bg, 0)});
        d.setLayerInset(1, 5, 5, 5, 5);
        d.setLayerInset(2, 10, 10, 10, 10);
        return d;
    }

    /**
     * 둥근 단추를 만든다.
     *
     * @param label 단추 글
     * @param bg    바탕색 0xAARRGGBB
     * @param fg    글자색 0xAARRGGBB
     * @param press null 이면 막힌 단추: 흐리고 눌리지 않는다
     * @return 단추
     */
    public TextView pill(String label, int bg, int fg, Runnable press) {
        TextView t = text(label, 16, fg, true);
        t.setPadding(44, 22, 44, 22);
        StateListDrawable back = new StateListDrawable();   // 키보드로 짚은 단추
        back.addState(new int[] {android.R.attr.state_focused}, ring(bg));
        back.addState(new int[0], box(bg, 0));
        t.setBackground(back);
        t.setEnabled(press != null);
        if (press == null) t.setAlpha(0.4f);
        else t.setOnClickListener(v -> press.run());
        return t;
    }

    /**
     * 글만큼의 너비, 위아래 사이
     *
     * @return 배치값
     */
    public static LinearLayout.LayoutParams wrap() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 10, 14, 4);
        return lp;
    }
}
