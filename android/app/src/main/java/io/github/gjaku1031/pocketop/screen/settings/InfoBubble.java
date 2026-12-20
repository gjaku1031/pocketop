package io.github.gjaku1031.pocketop.screen.settings;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.TileGrid;

/**
 * 설정 줄의 ⓘ 를 누르면 뜨는 말풍선: ⓘ 를 가리키는 꼬리가 달리고 줄들 위에 떠 있다 (줄을 밀어내지 않는다).
 * <p>
 * 대화 상자(Dialog)·PopupWindow 가 아니라 설정 칸 안에 겹친 뷰다: 폰 화면의 다른 창({@code PhoneScreen#overlay})과 같이
 * 포커스를 가져가지 않아 잡은 마우스·키보드가 풀리지 않는다. 한 번에 하나만 뜬다.
 * 닫히는 때: 풍선 바깥을 누를 때 (ⓘ 를 다시 눌러도 그 누름은 바깥이다), 뒤로·Esc ({@code PhoneScreen#onBackKey} 가 {@link #close}),
 * 줄 목록을 굴리거나 다시 그릴 때.
 * 자리는 {@link BubblePlace}. 면은 줄(카드)보다 한 단계 밝은 {@link TileGrid#POPUP}, 얇은 테두리 {@link TileGrid#POPUP_EDGE}, 그림자 8dp:
 * 같은 색 줄 위에서 묻히던 것 (rc4). 글 대비는 4.5 이상.
 */
final class InfoBubble {
    /** 풍선의 가장 넓은 너비 (dp): 폰 세로에서는 칸에 맞춰 더 좁아진다 */
    private static final int MAX_W = 320;
    private static final int TAIL = 8, MARGIN = 8, PAD = 12, RADIUS = 12, LIFT = 8;

    /** 칸 전체를 덮는 투명한 층: 바깥 누름을 받는다 */
    final FrameLayout layer;
    private final Context c;
    private final ScrollView body;
    private final TextView text;
    private final View tail;
    /** 연 ⓘ (닫히면 null) */
    private View anchor;

    /**
     * 숨긴 채로 만든다. {@link #layer} 를 줄 목록 위에 칸 가득 겹쳐 단다.
     *
     * @param c 그릴 화면의 Context
     */
    InfoBubble(Context c) {
        this.c = c;
        layer = new FrameLayout(c);
        layer.setVisibility(View.GONE);
        layer.setClickable(true);
        layer.setFocusable(false);   // 포커스를 가져가면 잡은 마우스가 풀린다
        layer.setOnClickListener(v -> close());
        layer.setContentDescription(Texts.get(R.string.settings_info_hide));
        // 꼬리: 카드와 같은 색의 마름모를 몸통 뒤에 두어 반만 보이게 한다
        tail = new View(c);
        tail.setBackground(card(2));
        tail.setRotation(45f);
        tail.setElevation(dp(LIFT));
        layer.addView(tail, new FrameLayout.LayoutParams(dp(TAIL) * 2, dp(TAIL) * 2));
        text = SettingsView.text(c, "", 14, TileGrid.TEXT, false);
        text.setPadding(dp(PAD), dp(PAD - 2), dp(PAD), dp(PAD - 2));
        text.setLineSpacing(0, 1.1f);
        body = new ScrollView(c);
        body.setFocusable(false);
        body.setBackground(card(RADIUS));
        body.setElevation(dp(LIFT));
        body.setClickable(true);   // 풍선 안을 눌러도 닫히지 않는다 (글을 굴린다)
        body.addView(text);
        layer.addView(body, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT));
    }

    /** @return 지금 떠 있다 */
    boolean shown() { return layer.getVisibility() == View.VISIBLE; }

    /**
     * 그 ⓘ 에 풍선을 띄운다. 이미 떠 있으면 닫고 새로 띄운다.
     *
     * @param from ⓘ 단추
     * @param info 보일 글
     */
    void open(View from, String info) {
        anchor = from;
        text.setText(info);
        layer.setVisibility(View.VISIBLE);
        // 처음엔 자리를 모른다: 보이지 않게 두었다가 재고 나서 놓는다
        body.setAlpha(0f);
        tail.setAlpha(0f);
        layer.post(() -> place(from));
    }

    /**
     * 닫는다. 떠 있지 않으면 아무것도 하지 않는다.
     *
     * @return 떠 있던 것을 닫았다
     */
    boolean close() {
        if (!shown()) return false;
        layer.setVisibility(View.GONE);
        anchor = null;
        return true;
    }

    private void place(View from) {
        if (!shown() || from != anchor) return;
        int[] at = new int[2], base = new int[2];
        from.getLocationInWindow(at);
        layer.getLocationInWindow(base);
        int l = at[0] - base[0], t = at[1] - base[1];
        int w = Math.min(dp(MAX_W), layer.getWidth() - dp(MARGIN) * 2);
        text.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int bw = text.getMeasuredWidth(), bh = text.getMeasuredHeight();
        BubblePlace p = BubblePlace.of(layer.getWidth(), layer.getHeight(), l, t, l + from.getWidth(), t + from.getHeight(), bw, bh, dp(TAIL), dp(MARGIN));
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) body.getLayoutParams();
        lp.width = bw;
        lp.height = p.height();
        lp.leftMargin = p.x();
        lp.topMargin = p.y();
        body.setLayoutParams(lp);
        body.scrollTo(0, 0);
        FrameLayout.LayoutParams tl = (FrameLayout.LayoutParams) tail.getLayoutParams();
        tl.leftMargin = p.tailX() - dp(TAIL);
        tl.topMargin = p.below() ? p.y() - dp(TAIL) : p.y() + p.height() - dp(TAIL);
        tail.setLayoutParams(tl);
        body.setAlpha(1f);
        tail.setAlpha(1f);
    }

    /** 말풍선 면에 테두리 1dp: 줄들 위에서 떠 보이게 */
    private GradientDrawable card(int radius) {
        GradientDrawable d = TileGrid.card(TileGrid.POPUP, dp(radius));
        d.setStroke(Math.max(1, dp(1)), TileGrid.POPUP_EDGE);
        return d;
    }

    private int dp(float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }
}
