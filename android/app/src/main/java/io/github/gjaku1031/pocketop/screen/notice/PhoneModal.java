package io.github.gjaku1031.pocketop.screen.notice;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.notice.AndroidNotices;
import io.github.gjaku1031.pocketop.notice.AndroidUnlock;
import io.github.gjaku1031.pocketop.notice.ModalRule;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.Outcome;
import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.notice.SecretStay;
import io.github.gjaku1031.pocketop.notice.UnlockSkip;
import io.github.gjaku1031.pocketop.shellinput.ShellInput;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.Theme;

import java.util.Arrays;

/**
 * 폰 모달: 기다리는 요청을 폰 화면 가운데에 하나씩 띄운다. 폰 화면이 보이는 동안만 ({@link #start}·{@link #stop}). 메인 스레드.
 * <p>
 * 창은 포커스를 받지 않는다: 모니터에서 글을 쓰는 중에 떠도 키와 마우스 잡기가 그대로이고, 치던 키가 버튼을 누르지 않는다.
 * 비밀값 창만 뜨자마자 칸이 포커스를 받는다. 그러지 않으면 칸을 누르기 전에 블루투스 키보드로 친 비밀값이 게스트나 스트림 PC 로 간다.
 * 창이 바뀐 직후의 누름과 키는 받지 않는다 ({@link ModalRule#takes}).
 */
public final class PhoneModal {
    private static final String TAG = "PocketopNotice";

    private final Activity act;
    private final Notices notices;
    private final AndroidUnlock unlock;
    private final UnlockSkip skip;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ModalRule rule = new ModalRule();
    private final Runnable observer = () -> main.post(this::refresh);
    private final Runnable skipObserver = () -> main.post(this::showSkip);
    private boolean started;
    private Dialog dialog;
    /** 창이 뜨고 닫힐 때 부를 것 */
    private Runnable watcher = () -> { };
    private EditText input;
    /** 비밀값 창에서 치던 글을 버렸다는 줄 */
    private TextView discardedView;
    /** 비밀값 창의 요청과, 사람이 거기에 답했는지 (답 없이 끝난 요청은 저절로 끝난 것이다) */
    private long secretId;
    private boolean answered;
    private final Runnable look = () -> this.stay.look(SystemClock.uptimeMillis());
    private final SecretStay stay = new SecretStay(new SecretStay.Port() {
        @Override public void keep(boolean phone) { ShellInput.of(act).typing(PhoneModal.this, phone); }
        @Override public void wake(long ms) { main.postDelayed(look, ms); }
        @Override public void sleep() { main.removeCallbacks(look); }
        @Override public void done() { close(); refresh(); }
    });
    /** 건너뛰기가 켜졌다는 줄 (허용 요청에만) */
    private TextView skipView;

    /**
     * 폰 모달을 만든다. 띄우기는 {@link #start} 부터다.
     *
     * @param act 창을 띄울 Activity
     * @param n   프로세스의 알림 묶음
     */
    public PhoneModal(Activity act, AndroidNotices n) {
        this.act = act;
        this.notices = n.notices;
        this.skip = n.skip;
        this.unlock = new AndroidUnlock(act, skip);
    }

    /** 요청의 줄을 듣기 시작하고 기다리는 것을 띄운다 (Activity 가 보일 때). 거듭 불러도 한 번이다. */
    public void start() {
        if (started) return;
        started = true;
        notices.addObserver(observer);
        skip.addObserver(skipObserver);
        refresh();
    }

    /** 듣기를 그만두고 창을 닫는다 (Activity 가 가려질 때). 기다리는 요청은 그대로다. */
    public void stop() {
        started = false;
        notices.removeObserver(observer);
        skip.removeObserver(skipObserver);
        unlock.cancel();
        rule.reset();
        close();
    }

    /**
     * 지금 보이는 것 한 줄 (디버그)
     *
     * @return 한 줄
     */
    public String state() {
        ModalRule.Shown s = rule.shown();
        if (stay.ending()) return "SECRET ENDING";
        return rule.guiding() ? "NO_LOCK" : s == null ? "-" : s.waiting().request().kind() + " " + s.at() + "/" + s.total();
    }

    /**
     * 알림 타일이나 시스템 알림을 눌렀다: 미룬 것까지 다시 띄운다. 기다리는 것이 없으면 false
     *
     * @return 띄웠으면 참
     */
    public boolean open() {
        rule.again(notices.waiting());
        refresh();
        return !notices.waiting().isEmpty();
    }

    /**
     * 창이 뜨고 닫힐 때마다 부를 것을 단다 (폰 화면 끄기: 창이 뜨면 폰 화면을 켠다).
     *
     * @param r 부를 것 (메인 스레드)
     */
    public void watch(Runnable r) { watcher = r; }

    /**
     * 창이 떠 있는지. 생체 확인도 이 창 위에 뜬다.
     *
     * @return 떠 있으면 참
     */
    public boolean showing() { return dialog != null; }

    private void refresh() {
        if (!started || stay.ending()) return;   // 다 버리고 닫힌 뒤에 다시 온다
        if (input != null && !answered && notices.waiting().stream().noneMatch(w -> w.id() == secretId)) { vanished(); return; }
        switch (rule.update(notices.waiting(), SystemClock.uptimeMillis())) {
            case KEEP: break;
            case COUNT: countView.setText(count()); break;
            case SWAP:
                unlock.cancel();
                close();
                if (rule.shown() != null) show();
                break;
        }
    }

    private TextView countView;

    private String count() { return rule.shown().total() > 1 ? rule.shown().at() + "/" + rule.shown().total() : ""; }

    private void showSkip() { if (skipView != null) skipView.setVisibility(skip.on() ? View.VISIBLE : View.GONE); }

    private void show() {
        PocketopRequest r = rule.shown().waiting().request();
        if (r.kind() == PocketopRequest.Kind.SECRET) { showSecret(r, rule.shown().waiting().id()); return; }
        long id = rule.shown().waiting().id();
        LinearLayout card = card();
        boolean listed = r.list() != null;
        card.addView(head(r, listed ? 18 : 20));
        if (listed) list(card, r.list());
        else {
            TextView body = text(r.body(), 15, Theme.SUBTEXT0, false);
            if (r.kind() == PocketopRequest.Kind.APPROVE && android.text.util.Linkify.addLinks(body, android.text.util.Linkify.WEB_URLS)) body.setLinkTextColor(Theme.BLUE);   // 약관
            card.addView(scroll(body));
        }
        if (r.kind() == PocketopRequest.Kind.SHOW) {
            TextView code = text(r.big(), 56, Theme.TEXT, true);
            code.setGravity(Gravity.CENTER);
            card.addView(code);
        }
        if (r.kind() == PocketopRequest.Kind.APPROVE) {
            card.addView(skipView = text(Texts.get(R.string.notice_skip_on), 15, Theme.YELLOW, true));
            showSkip();
        }
        if (r.option() != null) card.addView(option = option(r.option()));
        LinearLayout buttons = buttons(card);
        switch (r.kind()) {
            case APPROVE: case ALLOW:
                button(buttons, Texts.get(R.string.notice_button_deny), false, () -> notices.deny(id));
                allowButton = button(buttons, Texts.get(R.string.notice_button_allow), true, () -> { if (rule.unread()) page(); else allow(id); });
                showUnread();
                break;
            case SECRET: break;   // showSecret
            case SHOW:
                button(buttons, Texts.get(R.string.notice_button_stop), false, () -> notices.deny(id));
                break;
            case ACT:
                button(buttons, r.no() != null ? r.no() : Texts.get(R.string.notice_button_later), false, () -> notices.deny(id));
                button(buttons, r.yes(), true, () -> allow(id));
                break;
        }
        if (r.block() != null) card.addView(block(r.block(), id));
        open(card, false, listed, this::later);
        Log.i(TAG, "폰 모달 " + r.kind() + ": " + r.title());
    }

    /** 비밀값 창. 화면 키보드가 늘 같이 떠 자리가 좁다: 글을 한데 모아 줄이고 입력칸과 버튼은 그대로 둔다 ({@link SecretCard}) */
    private void showSecret(PocketopRequest r, long id) {
        LinearLayout words = new LinearLayout(act);
        words.setOrientation(LinearLayout.VERTICAL);
        secretId = id;
        answered = false;
        words.addView(discardedView = text(Texts.get(R.string.notice_secret_discarded), 13, Theme.YELLOW, true));   // 자리가 좁아도 보이게 맨 위에
        discardedView.setVisibility(View.GONE);
        words.addView(head(r, 20));
        words.addView(text(r.body(), 15, Theme.SUBTEXT0, false));
        ScrollView scroll = new ScrollView(act);
        scroll.setScrollbarFadingEnabled(false);   // 아래에 더 있다는 것이 보이게
        scroll.setFocusable(false);   // 글을 치는 포커스를 가져가지 않게
        scroll.addView(words);
        // 비밀값 칸은 버튼과 한 줄에: 가로로 쥔 폰에서 키보드가 뜨면 남는 높이가 156dp 다 (노트20)
        LinearLayout row = row();
        row.addView(input = input(r.big(), id), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2f));
        button(row, Texts.get(R.string.notice_button_stop), false, () -> { answered = true; notices.deny(id); });
        button(row, Texts.get(R.string.notice_button_enter), true, () -> enter(id));
        SecretCard card = new SecretCard(act);
        card.fill(scroll, row, r.block() == null ? null : block(r.block(), id));
        dress(card);
        stay.opening();   // 창이 뜨기 전에: 그 사이에 친 글이 모니터로 가지 않게
        open(card, true, false, this::later);
        Log.i(TAG, "폰 모달 " + r.kind() + ": " + r.title());
    }

    /**
     * 사람이 답하지 않았는데 비밀값 요청이 끝났다 (시간이 넘음, 묻던 쪽이 그만둠). 창은 그대로 두고 칸만 비운다: 이어 치는 글과 Enter 를 이 창이
     * 받아 버리고, 손을 멈추면 닫는다 ({@link SecretStay})
     */
    private void vanished() {
        act.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(input.getWindowToken(), 0);
        wipeInput();
        input.setFilters(new InputFilter[] {(s, from, to, d, at, end) -> ""});   // 화면 키보드가 내려가기 전에 넣는 글도
        boolean expired = notices.outcome(secretId) == Outcome.EXPIRED;
        Toast.makeText(act, Texts.get(expired ? R.string.notice_secret_expired : R.string.notice_secret_gone), Toast.LENGTH_LONG).show();
        Log.i(TAG, "비밀값 요청이 저절로 끝남" + (expired ? " (시간이 넘음)" : "") + ": 손을 멈추면 닫는다");
        stay.vanished(SystemClock.uptimeMillis());
    }

    private void later() {
        rule.later(notices.waiting());
        close();
    }

    /** 제목과 몇 번째인지 */
    private LinearLayout head(PocketopRequest r, float sp) {
        LinearLayout head = new LinearLayout(act);
        head.addView(text(r.title(), sp, Theme.TEXT, true), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(countView = text(count(), 13, Theme.SUBTEXT0, false));
        return head;
    }

    private TextView block(String label, long id) {
        TextView block = text(label, 13, Theme.SUBTEXT0, false);
        block.setGravity(Gravity.CENTER);
        block.setPadding(dp(8), dp(12), dp(8), dp(4));
        block.setFilterTouchesWhenObscured(true);
        block.setOnClickListener(v -> { answered = true; notices.block(id); });
        return block;
    }

    private void allow(long id) {
        if (notices.allow(id, unlock, option != null && option.isChecked()) != Notices.Allow.NO_LOCK) return;
        // 이미 거절했다 (결정 86). 다시 시키면 되게 화면 잠금부터 정하게 한다
        rule.guide(SystemClock.uptimeMillis());
        close();
        LinearLayout card = card();
        card.addView(text(Texts.get(R.string.notice_no_lock_title), 20, Theme.TEXT, true));
        card.addView(text(Texts.get(R.string.notice_no_lock_text), 15, Theme.SUBTEXT0, false));
        LinearLayout buttons = buttons(card);
        Runnable done = () -> { rule.guided(); close(); refresh(); };
        button(buttons, Texts.get(R.string.notice_button_close), false, done);
        button(buttons, Texts.get(R.string.notice_button_settings), true, () -> { done.run(); unlock.openLockSettings(); });
        open(card, false, false, done);
    }

    /** 허용과 함께 고를 것 ({@link PocketopRequest#option}) */
    private CheckBox option;

    private CheckBox option(String label) {
        CheckBox b = new CheckBox(act);
        b.setText(label);
        b.setTextSize(15);
        b.setTextColor(Theme.TEXT);
        b.setTypeface(Theme.UI);
        b.setButtonTintList(android.content.res.ColorStateList.valueOf(Theme.BLUE));
        b.setMinHeight(dp(44));
        b.setFilterTouchesWhenObscured(true);
        return b;
    }

    // ================= 끝까지 보아야 하는 목록 =================
    private ScrollView listView;
    private TextView allowButton;

    /** 경고와 늘 보일 글은 목록 밖에, 남는 높이는 모두 목록에. 화면이 낮으면 목록만 줄어든다 (weight) */
    private void list(LinearLayout card, PocketopRequest.Checklist l) {
        card.addView(text(l.about(), 13, Theme.SUBTEXT0, false));
        if (l.warning() != null) card.addView(text(l.warning(), 15, Theme.RED, true));
        card.addView(text(l.always(), 13, Theme.TEXT, false));
        LinearLayout all = new LinearLayout(act);
        all.setOrientation(LinearLayout.VERTICAL);
        for (PocketopRequest.Group g : l.groups()) {
            TextView title = text(g.title(), 14, g.loud() ? Theme.YELLOW : Theme.TEXT, true);
            title.setPadding(0, dp(10), 0, 0);
            all.addView(title);
            StringBuilder b = new StringBuilder();
            for (String line : g.lines()) b.append(b.length() == 0 ? "• " : "\n• ").append(line);
            TextView lines = text(b.toString(), 13, Theme.SUBTEXT0, false);
            lines.setTextDirection(View.TEXT_DIRECTION_LTR);
            lines.setPadding(dp(8), dp(2), 0, 0);
            all.addView(lines);
        }
        if (l.groups().isEmpty()) all.addView(text(Texts.get(R.string.notice_list_empty), 14, Theme.SUBTEXT0, false));
        listView = new ScrollView(act);
        listView.setScrollbarFadingEnabled(false);   // 아래에 더 있다는 것이 보이게
        listView.addView(all);
        Runnable look = this::look;
        listView.setOnScrollChangeListener((v, x, y, ox, oy) -> look.run());
        // 크기가 정해진 뒤와 화면이 돌아 바뀐 뒤
        listView.addOnLayoutChangeListener((v, a, b, c, d, e, f, g, h) -> look.run());
        card.addView(listView, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    }

    private void look() {
        if (listView == null) return;
        int room = listView.getHeight();
        if (rule.saw(listView.getScrollY() + room, listView.getChildAt(0).getHeight(), room, SystemClock.uptimeMillis())) main.post(this::showUnread);
    }

    /** 한 화면씩. 앞에서 보던 줄이 하나 남게 조금 덜 넘긴다 */
    private void page() { if (listView != null) listView.smoothScrollBy(0, Math.max(dp(24), listView.getHeight() - dp(28))); }

    private void showUnread() {
        if (allowButton == null) return;
        boolean more = rule.unread();
        allowButton.setText(Texts.get(more ? R.string.notice_button_more : R.string.notice_button_allow));
        allowButton.setTextColor(more ? Theme.TEXT : Theme.CRUST);
        allowButton.setBackground(round(more ? Theme.SURFACE1 : Theme.BLUE));
    }

    // ================= 비밀값 칸 =================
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
        e.setFocusedByDefault(true);
        // 치는 동안에는 시간이 넘어도 닫지 않게
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int at, int n, int after) { }
            @Override public void onTextChanged(CharSequence s, int at, int before, int n) { }
            @Override public void afterTextChanged(Editable s) { if (s.length() > 0) notices.typed(id); }
        });
        // 화면 키보드의 '완료' 만 (ev 가 없다). 물리 키보드의 Enter 는 secretKey 가 먼저 받는다
        e.setOnEditorActionListener((v, action, ev) -> { if (ev == null && rule.takes(SystemClock.uptimeMillis()) && !rule.discarded()) enter(id); return true; });
        return e;
    }

    /** 비밀값 창에 온 키 ({@link ModalRule#secretKey}). 먹었으면 true */
    private boolean secretKey(KeyEvent e) {
        if (input == null) return true;   // 닫히는 창에 남은 키
        if (stay.ending()) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) stay.pressed(e.getEventTime());
            return true;
        }
        View at = dialog.getCurrentFocus();
        ModalRule.SecretFocus focus = at == input ? ModalRule.SecretFocus.FIELD : at == null ? ModalRule.SecretFocus.NONE : ModalRule.SecretFocus.BUTTON;
        ModalRule.SecretKey what = rule.secretKey(e.getKeyCode(), e.getAction(), e.isCanceled(), e.isSystem(), e.isPrintingKey(), focus, e.getDownTime(), e.getEventTime());
        if (rule.discarded()) discardedView.setVisibility(View.VISIBLE);
        switch (what) {
            case DROP: return true;
            case ENTER: enter(secretId); return true;
            case TO_FIELD: input.requestFocus(); return false;
            default: return false;
        }
    }

    private void enter(long id) {
        if (input == null || input.length() == 0) return;
        Editable t = input.getText();
        char[] c = new char[t.length()];
        t.getChars(0, c.length, c, 0);
        wipeInput();
        answered = notices.enter(id, c);   // 바로 앞에 시간이 넘었으면 받지 않는다: 저절로 끝난 것이다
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
    private void open(ViewGroup card, boolean secret, boolean wide, Runnable onOutside) {
        dialog = new Dialog(act);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        // 창은 화면 전체고 카드는 그 가운데다. 포커스를 받지 않는 창은 제 바깥 누름을 뒤의 창에 넘겨, 카드만 한 창이면 뒤의 타일이 같이 눌린다
        FrameLayout all = new FrameLayout(act) {
            private boolean early;

            @Override public boolean dispatchTouchEvent(MotionEvent e) {
                if (secret && stay.ending()) {   // 내려가는 화면 키보드를 마저 누른 손가락이 뒤의 타일을 누르지 않게
                    stay.pressed(e.getEventTime());
                    return true;
                }
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) early = !rule.takes(e.getDownTime());
                return early || super.dispatchTouchEvent(e);
            }

            /** 키보드 앱(IME)보다 먼저: 치던 글의 나머지를 그쪽이 조합해 칸에 넣지 않게 */
            @Override public boolean dispatchKeyEventPreIme(KeyEvent e) {
                return secret && (stay.ending() || !rule.takes(e.getDownTime())) && secretKey(e) || super.dispatchKeyEventPreIme(e);
            }

            /** 창이 떠 있는 채 폰을 돌리면 폭이 바뀐다: 가로의 폭 그대로면 세로에서 버튼이 화면 밖이다 */
            @Override protected void onMeasure(int w, int h) {
                // 목록은 넓게: 가로로 쥔 폰은 높이가 360dp 남짓이라, 줄이 덜 접혀야 목록 자리가 남는다
                card.getLayoutParams().width = Math.max(0, Math.min(dp(wide ? 760 : 520), View.MeasureSpec.getSize(w) - dp(32)));
                super.onMeasure(w, h);
            }
        };
        all.setBackgroundColor(0x99000000);
        all.setOnClickListener(v -> onOutside.run());
        card.setClickable(true);
        // 누를 수 있는 뷰는 저절로 포커스도 받는다. 바깥이 포커스를 가지면 물리 키보드의 Enter 가 바깥을 누른 것이 되어 창이 닫힌다
        all.setFocusable(false);
        card.setFocusable(false);
        all.addView(card, new FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        dialog.setContentView(all);
        dialog.setOnCancelListener(d -> onOutside.run());   // 비밀값 창의 뒤로 키
        dialog.setOnKeyListener((d, code, e) -> secret ? secretKey(e) : !rule.takes(e.getDownTime()));
        Window w = dialog.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        if (secret) {
            w.addFlags(WindowManager.LayoutParams.FLAG_SECURE);   // 최근 앱 그림과 화면 녹화에 비밀값 칸이 남지 않게
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            input.requestFocus();
        } else w.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        dialog.show();
        w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        watcher.run();
    }

    private void close() {
        // 비밀값 창이 띄운 키보드는 창이 닫혀도 남아 폰 화면 아래를 가리고, 뒤로 키로도 내려가지 않는다 (노트20)
        if (input != null) act.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(input.getWindowToken(), 0);
        wipeInput();
        input = null;
        discardedView = null;
        skipView = null;
        listView = null;
        allowButton = null;
        option = null;
        if (dialog != null) dialog.dismiss();
        dialog = null;
        stay.closed();
        watcher.run();
    }

    private int dp(float v) { return Math.round(v * act.getResources().getDisplayMetrics().density); }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(act);
        c.setOrientation(LinearLayout.VERTICAL);
        dress(c);
        return c;
    }

    private void dress(View card) {
        card.setPadding(dp(22), dp(18), dp(22), dp(16));
        card.setBackground(round(Theme.BASE));   // 폰 화면의 색(TileGrid)이 아니다: 배경색 설정이 허용 확인창을 바꾸면 안 된다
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

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(act);
        row.setPadding(0, dp(12), 0, 0);
        return row;
    }

    private LinearLayout buttons(LinearLayout card) {
        LinearLayout row = row();
        card.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private TextView button(LinearLayout row, String label, boolean main, Runnable r) {
        TextView b = text(label, 17, main ? Theme.CRUST : Theme.TEXT, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(12), dp(13), dp(12), dp(13));
        b.setBackground(round(main ? Theme.BLUE : Theme.SURFACE1));
        b.setFilterTouchesWhenObscured(true);   // 다른 앱이 이 창 위에 그림을 덮어 누르게 하지 못하게
        b.setOnClickListener(v -> r.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(4), 0, dp(4), 0);
        row.addView(b, lp);
        return b;
    }

    private static GradientDrawable round(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(28);
        return d;
    }
}
