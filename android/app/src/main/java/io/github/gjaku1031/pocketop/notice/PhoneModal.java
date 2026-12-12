package io.github.gjaku1031.pocketop.notice;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.Theme;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.util.Arrays;

/**
 * 폰 모달: 기다리는 요청을 폰 화면 가운데에 하나씩 띄운다. 폰 덱이 보이는 동안만 ({@link #start}·{@link #stop}). 메인 스레드.
 * <p>
 * 창은 처음에 포커스를 받지 않는다: 모니터에서 글을 쓰는 중에 떠도 키와 마우스 잡기가 그대로이고, 치던 키가 버튼을 누르지 않는다.
 * 비밀값 칸을 손으로 눌러야 포커스를 받는다. 그때부터는 블루투스 키보드의 키도 게스트나 스트림 PC 가 아니라 이 칸으로 온다.
 */
public final class PhoneModal {
    private static final String TAG = "DeckNotice";

    private final Activity act;
    private final Notices notices;
    private final AndroidUnlock unlock;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ModalRule rule = new ModalRule();
    private final Runnable observer = () -> main.post(this::refresh);
    private boolean started;
    private Dialog dialog;
    private EditText input;
    private ModalRule.Shown shown;
    /** 화면 잠금이 없어 거절했다는 안내를 보이는 중: 사람이 닫을 때까지 다음 요청을 띄우지 않는다 */
    private boolean guiding;

    public PhoneModal(Activity act, AndroidNotices n) {
        this.act = act;
        this.notices = n.notices;
        this.unlock = new AndroidUnlock(act, n.skip);
    }

    public void start() {
        if (started) return;
        started = true;
        notices.addObserver(observer);
        refresh();
    }

    public void stop() {
        started = false;
        notices.removeObserver(observer);
        unlock.cancel();
        guiding = false;
        shown = null;
        close();
    }

    /** 지금 보이는 것 한 줄 (디버그) */
    public String state() { return guiding ? "NO_LOCK" : shown == null ? "-" : shown.waiting().request().kind() + " " + shown.at() + "/" + shown.total(); }

    /** 알림 타일이나 시스템 알림을 눌렀다: 미룬 것까지 다시 띄운다. 기다리는 것이 없으면 false */
    public boolean open() {
        rule.again();
        refresh();
        return !notices.waiting().isEmpty();
    }

    private void refresh() {
        if (!started || guiding) return;
        ModalRule.Shown now = rule.pick(notices.waiting());
        if (now != null && now.equals(shown)) return;
        // 같은 요청이고 수만 바뀌었으면 넣던 글을 잃지 않게 제목만 고친다
        if (now != null && shown != null && now.waiting().id() == shown.waiting().id()) { shown = now; countView.setText(count()); return; }
        unlock.cancel();
        close();
        shown = now;
        if (now != null) show();
    }

    private TextView countView;

    private String count() { return shown.total() > 1 ? shown.at() + "/" + shown.total() : ""; }

    private void show() {
        DeckRequest r = shown.waiting().request();
        long id = shown.waiting().id();
        LinearLayout card = card();
        countView = text(count(), 13, Theme.SUBTEXT0, false);
        card.addView(countView);
        card.addView(text(r.title(), 20, Theme.TEXT, true));
        card.addView(scroll(text(r.body(), 15, Theme.SUBTEXT0, false)));
        if (r.kind() == DeckRequest.Kind.SHOW) {
            TextView code = text(r.big(), 56, Theme.TEXT, true);
            code.setGravity(Gravity.CENTER);
            card.addView(code);
        }
        boolean secret = r.kind() == DeckRequest.Kind.SECRET;
        if (secret) card.addView(input = input(r.big(), id));
        LinearLayout buttons = buttons(card);
        switch (r.kind()) {
            case APPROVE:
                button(buttons, Texts.get(R.string.notice_button_deny), false, () -> notices.deny(id));
                button(buttons, Texts.get(R.string.notice_button_allow), true, () -> allow(id));
                break;
            case SECRET:
                button(buttons, Texts.get(R.string.notice_button_stop), false, () -> notices.deny(id));
                button(buttons, Texts.get(R.string.notice_button_enter), true, () -> enter(id));
                break;
            case SHOW:
                button(buttons, Texts.get(R.string.notice_button_stop), false, () -> notices.deny(id));
                break;
            case ACT:
                button(buttons, Texts.get(R.string.notice_button_later), false, () -> notices.deny(id));
                button(buttons, r.yes(), true, () -> allow(id));
                break;
        }
        open(card, secret, () -> {
            rule.later(notices.waiting());
            shown = null;
            close();
        });
        Log.i(TAG, "폰 모달 " + r.kind() + ": " + r.title());
    }

    private void allow(long id) {
        if (notices.allow(id, unlock) != Notices.Allow.NO_LOCK) return;
        // 이미 거절했다 (결정 86). 다시 시키면 되게 화면 잠금부터 정하게 한다
        guiding = true;
        close();
        shown = null;
        LinearLayout card = card();
        card.addView(text(Texts.get(R.string.notice_no_lock_title), 20, Theme.TEXT, true));
        card.addView(text(Texts.get(R.string.notice_no_lock_text), 15, Theme.SUBTEXT0, false));
        LinearLayout buttons = buttons(card);
        Runnable done = () -> { guiding = false; close(); refresh(); };
        button(buttons, Texts.get(R.string.notice_button_close), false, done);
        button(buttons, Texts.get(R.string.notice_button_settings), true, () -> { done.run(); unlock.openLockSettings(); });
        open(card, false, done);
    }

    // ================= 비밀값 칸 =================
    @android.annotation.SuppressLint("ClickableViewAccessibility")   // 누름을 가로채지 않는다: 칸의 performClick 은 그대로 돈다
    private EditText input(String hint, long id) {
        EditText e = new EditText(act);
        e.setHint(hint);
        e.setHintTextColor(Theme.OVERLAY0);
        e.setTextColor(Theme.TEXT);
        e.setTextSize(18);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        e.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        // 자동 완성 서비스가 저장할지 묻지 않게, 화면 상태에 담기지 않게
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        e.setSaveEnabled(false);
        e.setOnEditorActionListener((v, action, ev) -> { enter(id); return true; });
        e.setOnTouchListener((v, ev) -> {
            if (ev.getAction() == MotionEvent.ACTION_UP) focusInput();
            return false;   // 칸이 하던 일(커서 놓기, 길게 눌러 붙여넣기)은 그대로
        });
        return e;
    }

    private void focusInput() {
        Window w = dialog == null ? null : dialog.getWindow();
        if (w == null || input == null) return;
        w.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        EditText e = input;
        e.requestFocus();
        e.post(() -> act.getSystemService(InputMethodManager.class).showSoftInput(e, 0));
    }

    private void enter(long id) {
        if (input == null || input.length() == 0) return;
        Editable t = input.getText();
        char[] c = new char[t.length()];
        t.getChars(0, c.length, c, 0);
        wipeInput();
        notices.enter(id, c);
    }

    private void wipeInput() {
        if (input == null) return;
        Editable t = input.getText();
        char[] blank = new char[t.length()];
        Arrays.fill(blank, ' ');
        t.replace(0, t.length(), new String(blank));
        t.clear();
    }

    // ================= 창 =================
    private void open(LinearLayout card, boolean secret, Runnable onOutside) {
        dialog = new Dialog(act);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        // 창은 화면 전체고 카드는 그 가운데다. 포커스를 받지 않는 창은 제 바깥 누름을 뒤의 창에 넘겨, 카드만 한 창이면 뒤의 타일이 같이 눌린다
        FrameLayout all = new FrameLayout(act);
        all.setBackgroundColor(0x99000000);
        all.setOnClickListener(v -> onOutside.run());
        card.setClickable(true);
        int width = Math.min(dp(520), act.getResources().getDisplayMetrics().widthPixels - dp(32));
        all.addView(card, new FrameLayout.LayoutParams(width, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        dialog.setContentView(all);
        dialog.setOnCancelListener(d -> onOutside.run());   // 칸이 포커스를 받은 뒤의 뒤로 키
        Window w = dialog.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        // 최근 앱 그림과 화면 녹화에 비밀값 칸이 남지 않게
        if (secret) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dialog.show();
        w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
    }

    private void close() {
        wipeInput();
        input = null;
        if (dialog != null) dialog.dismiss();
        dialog = null;
    }

    private int dp(float v) { return Math.round(v * act.getResources().getDisplayMetrics().density); }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(act);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(22), dp(18), dp(22), dp(16));
        c.setBackground(round(TileGrid.TILE));
        return c;
    }

    private ScrollView scroll(View v) {
        // 글이 길어도 버튼이 화면 밖으로 밀리지 않게
        ScrollView s = new ScrollView(act) {
            @Override protected void onMeasure(int w, int h) { super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(dp(150), View.MeasureSpec.AT_MOST)); }
        };
        s.addView(v);
        return s;
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(act);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(bold ? Theme.UI_BOLD : Theme.UI);
        t.setPadding(0, dp(4), 0, dp(4));
        return t;
    }

    private LinearLayout buttons(LinearLayout card) {
        LinearLayout row = new LinearLayout(act);
        row.setPadding(0, dp(12), 0, 0);
        card.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private void button(LinearLayout row, String label, boolean main, Runnable r) {
        TextView b = text(label, 17, main ? Theme.CRUST : Theme.TEXT, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(12), dp(13), dp(12), dp(13));
        b.setBackground(round(main ? Theme.BLUE : Theme.SURFACE1));
        b.setFilterTouchesWhenObscured(true);   // 다른 앱이 이 창 위에 그림을 덮어 누르게 하지 못하게
        b.setOnClickListener(v -> r.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(4), 0, dp(4), 0);
        row.addView(b, lp);
    }

    private static GradientDrawable round(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(28);
        return d;
    }
}
