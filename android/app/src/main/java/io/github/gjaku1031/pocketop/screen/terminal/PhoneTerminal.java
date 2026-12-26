package io.github.gjaku1031.pocketop.screen.terminal;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Paint;
import android.os.SystemClock;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.screen.phone.PhoneScreenTiles;
import io.github.gjaku1031.pocketop.PocketopActivity;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.input.HangulInput;
import io.github.gjaku1031.pocketop.input.HangulKeys;
import io.github.gjaku1031.pocketop.input.KeyRoute;
import io.github.gjaku1031.pocketop.terminal.TerminalBackend;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.KeyRows;
import io.github.gjaku1031.pocketop.ui.TileGrid;

/**
 * 폰 터미널: 폰 화면 전체에 로컬 터미널(게스트 bash)을 띄운다. 모니터에서 로컬 셸을 보던 '폰 (로컬)' 스페이스는
 * 없앴다 (ADR-0029 결정 4): 로컬 셸은 여기서만 보인다. 셸은 세션의 로컬 터미널을 그대로 붙여 쓴다(새로 띄우지 않음).
 * 홈의 '폰 터미널' 타일로 열고 뒤로 가기로 닫는다.
 *
 * 한/영: 폰 키보드는 TYPE_NULL 입력란으로 받아 키 이벤트로 오게 하고, 한글은 IME 조합 대신 Pocketop 의 한/영 입력
 * ({@link HangulInput}) 조합 하나를 열어 만든다 (데스크탑과 같은 규칙). 키보드가 글자로 보내면(commitText)
 * ASCII 는 키로 바꿔 같은 길을 태우고, 한글처럼 이미 완성된 글자는 그대로 셸에 쓴다.
 */
public final class PhoneTerminal {
    static final String TAG = "PocketopPhoneTerm";

    private final PocketopActivity act;
    /** 폰 터미널로 내보내는 조합 (데스크탑의 것과 따로) */
    private final HangulInput.Composition comp;
    private boolean open, ctrlLatched;
    /** 폰 키보드(IME)가 자체 조합 중인 글자 (한국어 자판으로 칠 때) */
    private String imeComposing = "";
    private int savedSoftInput, savedOrientation;

    private LinearLayout root;
    private Host host;
    private View termView;
    private Preedit preedit;
    private TextView homeKey, hangulKey, ctrlKey;

    /**
     * 폰 터미널을 만든다. 여는 것은 따로다.
     *
     * @param act 폰 화면의 Activity
     */
    public PhoneTerminal(PocketopActivity act) {
        this.act = act;
        comp = act.hangul.open(new HangulInput.Output() {
            @Override public void commit(String text) { TerminalBackend b = local(); if (b != null) b.write(text); }
            @Override public void preedit(String composing) { if (preedit != null) preedit.invalidate(); }
        });
    }

    /**
     * 열려 있는지.
     *
     * @return 열려 있으면 참
     */
    public boolean isOpen() { return open; }

    /** 이 화면이 보이는 로컬 셸, 닫혀 있으면 null */
    private TerminalBackend shown;

    /** 지금 이 화면이 보이는 터미널, 닫혀 있으면 null */
    private TerminalBackend local() { return shown; }

    // ================= 열기 · 닫기 =================
    /** 로컬 셸을 연다. 이미 열려 있으면 그대로 */
    public void open() {
        TerminalBackend shell = act.session == null ? null : act.session.local();
        if (shell == null) return;
        act.session.retryShell();   // 되풀이해 끝나 그만 띄운 셸이면 다시 해 본다
        if (shown != null) return;
        act.phoneOutput.off();   // 폰 화면은 하나다: 둘째 화면으로 쓰고 있었으면 돌려받는다
        shown = shell;
        show(shell);
    }

    /** 명령 {@code terminal close}: 사람이 뒤로를 누른 것과 같다. 셸은 그대로 돈다 */
    public void close() { back(); }

    /** 사람이 닫았다. 셸은 그대로 돈다 */
    private void back() {
        TerminalBackend from = shown;
        if (from == null) return;
        commitIme();   // 조합 중 글자는 치던 곳에 넣는다
        comp.flush();
        shown = null;
        close(from, true);
    }

    /** 그 터미널을 폰 터미널 글자 크기 설정(phoneTextSize)으로 화면에 붙인다 */
    private void attach(TerminalBackend b) {
        b.setTextSize(act.settings.phoneTextSize());
        termView = b.createView(act);   // 이제 이 뷰가 터미널을 쥔다 (backend 의 뷰는 하나)
        host.addView(termView, 0, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void show(TerminalBackend b) {
        open = true;
        act.guiText.flush();   // 데스크탑 쪽에서 조합 중이던 글자
        build();
        attach(b);
        act.setContentView(root);
        Window win = act.getWindow();
        savedSoftInput = win.getAttributes().softInputMode;
        // 창은 시스템 바 밑까지 그린다(immersive) → 키보드 높이는 insets 로 받아 직접 줄인다 (applyInsets)
        win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        savedOrientation = act.getRequestedOrientation();
        // 폰을 돌린 대로 가로·세로. FULL_USER 는 자동 회전이 꺼져 있으면 잠긴 방향에 머문다
        act.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR);
        refreshKeys();
        host.requestFocus();
        // 하드웨어 키보드가 있으면 폰 키보드를 띄우지 않는다: IME 를 끈 창 그대로라 Ctrl+Space 등을 Pocketop 이 받는다 (⌨ 로만 띄움)
        boolean hw = hardwareKeyboard();
        if (!hw) host.post(() -> setIme(true));
        Log.i(TAG, "열림 (하드웨어 키보드 " + (hw ? "있음 → 폰 키보드 안 띄움" : "없음 → 폰 키보드") + ")");
        act.capture.phoneTerminal(true);   // 문라이트 스트림 중이었다면: PC 에 눌린 키를 뗀다
        if (act.presentation != null) act.presentation.modal.focusChanged();
    }

    /** Activity 가 사라진다 (onDestroy) */
    public void destroy() {
        TerminalBackend b = shown;
        if (b == null) return;
        commitIme();   // 조합 중 글자는 버리지 않고 셸에 (닫기 전에: 닫힌 뒤엔 key() 가 받지 않는다)
        comp.flush();
        shown = null;
        close(b, false);
    }

    /**
     * full = false 는 Activity 가 사라질 때({@link #destroy}): 터미널에서 폰 뷰를 떼고 창 설정만 되돌린다.
     * 화면 바꾸기·모니터 다시 짜기·홈 보이기는 사라질 Activity 에 하지 않는다.
     */
    private void close(TerminalBackend from, boolean full) {
        open = false;
        hideKeyboard();
        from.releaseView(termView);
        Window win = act.getWindow();
        win.setSoftInputMode(savedSoftInput);
        win.addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        act.setRequestedOrientation(savedOrientation);
        root = null; host = null; termView = null; preedit = null;
        Log.i(TAG, "닫힘" + (full ? "" : " (Activity 끝)"));
        if (!full) return;
        act.showPocketop();
        act.pocketop.show(PhoneScreenTiles.Page.HOME);
        act.capture.phoneTerminal(false);   // 폰 터미널 동안 풀린 마우스 잡기를 되돌린다
        if (act.presentation != null) act.presentation.modal.focusChanged();
    }

    /** 한/영이 바뀌었다 (타일·Ctrl+Space 어느 쪽이든) */
    public void onHangulChanged() { refreshKeys(); if (preedit != null) preedit.invalidate(); }

    /** 언어가 바뀌었다: 열려 있으면 아래 줄의 글을 고친다 (닫혀 있으면 열 때 새로 만든다) */
    public void relabel() {
        if (!open) return;
        homeKey.setText(homeLabel());
        refreshKeys();
    }

    /** 닫는 버튼의 글 */
    private String homeLabel() { return Texts.get(R.string.pocketop_terminal_home); }

    // ================= 키 =================
    /**
     * 열려 있으면 키는 모두 여기(로컬 터미널)로 ({@link KeyRoute} 의 PHONE_TERMINAL. 볼륨·전원·홈은 거기서 안드로이드로 갔다)
     *
     * @param e 키 사건
     * @return 먹었으면 참 (닫혀 있으면 거짓)
     */
    public boolean key(KeyEvent e) {
        if (!open) return false;
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_BACK) {
            // 물리 마우스 오른쪽 클릭도 BACK 으로 온다: 그건 닫지 않는다 (장치 소스로 구분)
            if (e.getAction() == KeyEvent.ACTION_UP && !e.isFromSource(InputDevice.SOURCE_MOUSE)) back();
            return true;
        }
        TerminalBackend b = local();
        if (b == null) return true;
        // 그만 띄운 셸이면 새로 누른 아무 키나 다시 띄우기다 (누르고 있어 되풀이되는 키는 아니다)
        if (e.getAction() != KeyEvent.ACTION_UP && e.getRepeatCount() == 0 && !KeyEvent.isModifierKey(k) && act.session.retryShell()) return true;
        // Ctrl+Space 한/영, A–Z 조합, 조합 중 DEL. 먹지 않은 키는 조합 중 글자를 확정한 뒤 터미널로
        if (e.getAction() == KeyEvent.ACTION_MULTIPLE) comp.flush();   // 글자 묶음은 조합기를 안 거친다: 조합 중 글자 먼저
        HangulInput.Key hk = HangulKeys.of(e, ctrlLatched, false);
        if (hk.isToggle() && e.getAction() == KeyEvent.ACTION_DOWN) Log.d(TAG, "Ctrl+Space: dispatchKeyEvent(KeyRoute) 에서 받음 → 한/영");
        if (comp.key(hk)) return true;
        boolean modifier = KeyEvent.isModifierKey(k);
        if (ctrlLatched && !modifier && e.getAction() != KeyEvent.ACTION_MULTIPLE)
            e = new KeyEvent(e.getDownTime(), e.getEventTime(), e.getAction(), k, e.getRepeatCount(),
                    e.getMetaState() | KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON,
                    e.getDeviceId(), e.getScanCode(), e.getFlags(), e.getSource());
        if (e.getAction() == KeyEvent.ACTION_UP) b.keyUp(k, e);
        else {
            b.keyDown(k, e);
            if (ctrlLatched && !modifier && e.getAction() == KeyEvent.ACTION_DOWN) { ctrlLatched = false; refreshKeys(); }
        }
        return true;
    }

    // ================= 글자 크기 =================
    /**
     * KeyRoute 의 TEXT_SIZE (Ctrl + / − / 0) 가 폰 터미널이 열려 있을 때 온다. Ctrl+0 은 설정의 기본값으로.
     * 뷰가 글꼴을 다시 재고 TerminalGrid 로 열·행을 다시 계산한다.
     *
     * @param delta 글자 크기에 더할 px, {@code KeyRoute.TEXT_RESET} 이면 기본값으로
     */
    public void resizeText(int delta) {
        TerminalBackend b = local();
        if (!open || b == null) return;
        io.github.gjaku1031.pocketop.settings.PocketopSettings.Slider s =
                (io.github.gjaku1031.pocketop.settings.PocketopSettings.Slider) io.github.gjaku1031.pocketop.settings.PocketopSettings.item(io.github.gjaku1031.pocketop.settings.PocketopSettings.PHONE_TEXT_SIZE);
        int px = resized(act.settings.phoneTextSize(), delta, (int) s.def, (int) s.min, (int) s.max);
        comp.flush();
        act.settings.setPhoneTextSize(px);
        // 설정 반영 표: 화면 할 일이 이 터미널 글자 크기를 바꾸고, 듣는 쪽(폰 화면 상태 모으기)이 글자 크기 줄을 다시
        io.github.gjaku1031.pocketop.settings.SettingEffects.of(act).changed(io.github.gjaku1031.pocketop.settings.PocketopSettings.PHONE_TEXT_SIZE);
        if (preedit != null) preedit.invalidate();
        Log.i(TAG, "글자 크기 " + px + "px");
    }

    /** 새 글자 크기: delta 만큼(Ctrl+0 = {@link KeyRoute#TEXT_RESET} 이면 original 로), min..max 로 자름 */
    static int resized(int current, int delta, int original, int min, int max) {
        int v = delta == KeyRoute.TEXT_RESET ? original : current + delta;
        return Math.max(min, Math.min(max, v));
    }

    /** 키 줄 버튼: 폰 키보드가 조합 중이던 글자를 먼저 확정하고 키 하나를 누르고 뗀다 */
    private void toolbarKey(int keyCode) {
        commitIme();
        tap(keyCode);
    }

    /** 폰 키보드(IME)가 조합 중이던 글자를 확정해 셸에 쓴다. 키보드도 조합을 잊게 입력을 다시 시작한다 */
    private void commitIme() {
        if (imeComposing.isEmpty()) return;
        String s = imeComposing;
        imeComposing = "";
        typed(s);
        if (host != null) imm().restartInput(host);
        if (preedit != null) preedit.invalidate();
    }

    /** 키 하나를 누르고 뗀다 */
    private void tap(int keyCode) {
        long t = SystemClock.uptimeMillis();
        key(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, keyCode, 0));
        key(new KeyEvent(t, t, KeyEvent.ACTION_UP, keyCode, 0));
    }

    /** 폰 키보드가 글자로 보낸 것 (commitText) */
    private void typed(String s) {
        if (s.isEmpty()) return;
        if (asKeys(s)) {
            // ASCII 는 키로 바꿔 한/영 조합·Ctrl 고정을 태운다 (키보드에 따라 영문 글자도 commitText 로 온다)
            KeyEvent[] evs = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(s.toCharArray());
            if (evs != null) { for (KeyEvent ev : evs) key(ev); return; }
        }
        comp.flush();
        TerminalBackend b = local();
        if (b != null && !act.session.retryShell()) b.write(s);
    }

    /** 키 이벤트로 바꿔 보낼 글인가: 출력 가능한 ASCII 와 줄바꿈만 (한글·이모지는 완성된 글자라 그대로 쓴다) */
    static boolean asKeys(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\n' && (c < 0x20 || c > 0x7E)) return false;
        }
        return true;
    }

    // ================= 화면 =================
    private void build() {
        root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        root.setOnApplyWindowInsetsListener((v, in) -> { applyInsets(v, in); return WindowInsets.CONSUMED; });
        host = new Host(act);
        preedit = new Preedit(act);
        host.addView(preedit, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(host, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 폰 키보드에 없는 키 (키보드 바로 위에 붙는다). 세로로 들면 두 줄: 윗줄이 홈~Ctrl, 아랫줄이 화살표와 키보드
        KeyRows keys = new KeyRows(act);
        keys.setBackgroundColor(TileGrid.BG);
        homeKey = keyButton(homeLabel(), this::back);
        keys.addView(homeKey);
        hangulKey = keyButton("", () -> act.hangul.toggle());
        keys.addView(hangulKey);
        keys.addView(keyButton("Esc", () -> toolbarKey(KeyEvent.KEYCODE_ESCAPE)));
        keys.addView(keyButton("Tab", () -> toolbarKey(KeyEvent.KEYCODE_TAB)));
        ctrlKey = keyButton("Ctrl", () -> { ctrlLatched = !ctrlLatched; refreshKeys(); });
        keys.addView(ctrlKey);
        keys.addView(keyButton("←", () -> toolbarKey(KeyEvent.KEYCODE_DPAD_LEFT)));
        keys.addView(keyButton("↓", () -> toolbarKey(KeyEvent.KEYCODE_DPAD_DOWN)));
        keys.addView(keyButton("↑", () -> toolbarKey(KeyEvent.KEYCODE_DPAD_UP)));
        keys.addView(keyButton("→", () -> toolbarKey(KeyEvent.KEYCODE_DPAD_RIGHT)));
        keys.addView(keyButton("⌨", this::toggleKeyboard));
        root.addView(keys, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** 카메라 구멍과 키보드를 피한다: 키보드가 뜨면 아래를 그만큼 비워 터미널 행이 줄고 프롬프트가 보인다 */
    private void applyInsets(View v, WindowInsets in) {
        Insets cut = in.getInsets(WindowInsets.Type.displayCutout());
        Insets ime = in.getInsets(WindowInsets.Type.ime());
        v.setPadding(cut.left, cut.top, cut.right, Math.max(cut.bottom, ime.bottom));
    }

    private TextView keyButton(String label, Runnable r) {
        TextView t = new TextView(act);
        t.setText(label);
        // 16sp. 폰의 글자 크기를 크게 둔 사람에게도 세로의 다섯 칸에서 글이 잘리지 않게 20dp 까지만
        DisplayMetrics dm = act.getResources().getDisplayMetrics();
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.min(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16, dm), 20 * dm.density));
        t.setTextColor(TileGrid.TEXT);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setFocusable(false);   // 터미널 칸이 포커스(키보드)를 잃지 않게
        t.setOnClickListener(v -> r.run());
        return t;
    }

    private void refreshKeys() {
        if (hangulKey == null) return;
        boolean on = act.hangul.isHangul();
        hangulKey.setText(on ? Texts.get(R.string.pocketop_input_hangul) : Texts.get(R.string.pocketop_input_latin));
        hangulKey.setTextColor(on ? TileGrid.ON : TileGrid.TEXT);
        ctrlKey.setTextColor(ctrlLatched ? TileGrid.ON : TileGrid.TEXT);
    }

    private InputMethodManager imm() { return act.getSystemService(InputMethodManager.class); }

    /** 하드웨어 키보드가 연결돼 있고 쓸 수 있는 상태 */
    private boolean hardwareKeyboard() {
        Configuration c = act.getResources().getConfiguration();
        return c.keyboard != Configuration.KEYBOARD_NOKEYS && c.hardKeyboardHidden != Configuration.HARDKEYBOARDHIDDEN_YES;
    }

    /**
     * 폰 키보드 켜기·끄기. PocketopActivity 창은 하드웨어 키를 IME 가 가로채지 않게 IME 를 끈 창(FLAG_ALT_FOCUSABLE_IM)이라
     * 폰 키보드를 띄울 때만 그 플래그를 풀고, 내리면 다시 건다 (풀려 있으면 삼성 키보드가 Ctrl+Space 를 먼저 먹는다, 실기 11-28)
     */
    private void setIme(boolean on) {
        if (host == null) return;
        Window win = act.getWindow();
        if (on) {
            win.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
            host.requestFocus();
            imm().showSoftInput(host, 0);
        } else {
            hideKeyboard();
            win.addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        }
    }

    private void hideKeyboard() { if (host != null) imm().hideSoftInputFromWindow(host.getWindowToken(), 0); }

    private void toggleKeyboard() {
        if (host == null) return;
        WindowInsets in = host.getRootWindowInsets();
        setIme(in == null || !in.isVisible(WindowInsets.Type.ime()));
    }

    /** 터미널 뷰를 담는 칸. 폰 키보드의 입력을 받고, 누르면 키보드를 띄우고, 끌면 스크롤백을 본다 */
    private final class Host extends FrameLayout {
        private float downY, lastY;
        private boolean dragging;

        Host(Context c) {
            super(c);
            setFocusable(true);
            setFocusableInTouchMode(true);
            setDefaultFocusHighlightEnabled(false);   // 하드웨어 키보드로 치면 기본 포커스 강조가 터미널을 회색으로 덮는다 (F-49)
        }

        @Override public boolean onCheckIsTextEditor() { return true; }

        /** 폰 키보드가 떠 있어도 하드웨어 Ctrl+Space 는 IME 보다 먼저 잡아 Pocketop 의 한/영으로 (IME 가 자판 바꾸기로 먹지 않게) */
        @Override public boolean onKeyPreIme(int keyCode, KeyEvent e) {
            if (open && io.github.gjaku1031.pocketop.input.HangulKeys.of(e, false, false).isToggle()) {   // 설정의 한/영 바꾸기 키
                if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                    Log.d(TAG, "Ctrl+Space: onKeyPreIme 에서 잡음 (IME 활성) → 한/영");
                    commitIme();
                    act.hangul.toggle();
                }
                return true;
            }
            return super.onKeyPreIme(keyCode, e);
        }

        @Override public InputConnection onCreateInputConnection(EditorInfo out) {
            // TYPE_NULL: 키보드가 글자 대신 키 이벤트를 보내게 한다 (자동 완성·자체 조합 없이)
            out.inputType = InputType.TYPE_NULL;
            out.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN | EditorInfo.IME_FLAG_NO_EXTRACT_UI;
            return new TermInput(this);
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent e) { return true; }

        @Override public boolean onTouchEvent(MotionEvent e) {
            TerminalBackend b = local();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: downY = lastY = e.getY(); dragging = false; return true;
                case MotionEvent.ACTION_MOVE: {
                    if (b == null || b.isAlternateBuffer() || b.isMouseTracking()) return true;
                    int lh = Math.max(1, b.lineHeight());
                    if (!dragging && Math.abs(e.getY() - downY) > lh) dragging = true;
                    if (!dragging) return true;
                    int lines = (int) ((e.getY() - lastY) / lh);
                    if (lines != 0) { b.scrollBy(-lines); lastY += lines * lh; }   // 아래로 끌면 이전 줄
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    if (!dragging) performClick();
                    return true;
                default: return true;
            }
        }

        /**
         * 마우스 휠. 폰 터미널이 열려 있는 동안은 마우스 잡기를 풀어 포인터가 폰 화면에 있으므로({@code InputCapture#phoneTerminal})
         * 휠은 포인터 아래의 이 칸에 ACTION_SCROLL 로 온다. 터미널 뷰와 조합 글자 칸은 받지 않고 여기로 넘긴다.
         * 터치패드의 두 손가락 끌기는 안드로이드 판에 따라 손가락 터치({@link #onTouchEvent})나 소수 값의 ACTION_SCROLL(여기)로 온다
         */
        @Override public boolean onGenericMotionEvent(MotionEvent e) {
            if (e.isFromSource(InputDevice.SOURCE_CLASS_POINTER) && e.getActionMasked() == MotionEvent.ACTION_SCROLL) {
                TerminalBackend b = local();
                // 뷰는 이 칸을 꽉 채우고 (0, 0) 에서 시작하므로 이 칸의 좌표가 곧 뷰의 좌표다
                if (b != null) b.wheel(e.getAxisValue(MotionEvent.AXIS_VSCROLL), e.getX(), e.getY(), e.getMetaState());
                return true;
            }
            return super.onGenericMotionEvent(e);
        }

        /** 누르기 = 폰 키보드 띄우기, 하드웨어 키보드가 있으면 띄우지 않는다 (접근성 도구의 클릭도 같은 길) */
        @Override public boolean performClick() {
            super.performClick();
            act.session.retryShell();
            if (!hardwareKeyboard()) setIme(true);
            return true;
        }
    }

    /** 폰 키보드 → 터미널 */
    private final class TermInput extends BaseInputConnection {
        TermInput(View v) { super(v, false); }

        @Override public boolean commitText(CharSequence text, int newCursorPosition) {
            act.phoneUsed();
            imeComposing = "";
            typed(text.toString());
            if (preedit != null) preedit.invalidate();
            return true;
        }

        /** 키보드가 한국어 자판이면 스스로 조합한다: 조합 중 글자는 커서 자리에 보이기만 한다 */
        @Override public boolean setComposingText(CharSequence text, int newCursorPosition) {
            act.phoneUsed();
            imeComposing = text.toString();
            if (preedit != null) preedit.invalidate();
            return true;
        }

        @Override public boolean finishComposingText() {
            String s = imeComposing;
            imeComposing = "";
            if (!s.isEmpty()) typed(s);
            if (preedit != null) preedit.invalidate();
            return true;
        }

        /** 입력란이 비어 있다고 알렸는데도 지우기로 오면 DEL 키로 */
        @Override public boolean deleteSurroundingText(int before, int after) {
            act.phoneUsed();
            for (int i = 0; i < before; i++) tap(KeyEvent.KEYCODE_DEL);
            return true;
        }
    }

    /** 조합 중 글자 (커서 자리, 2칸 폭). 모니터의 OverlayView 와 같은 모양 */
    private final class Preedit extends View implements ViewTreeObserver.OnPreDrawListener {
        private final Paint bg = new Paint(), text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int drawnCol = -1, drawnRow = -1;

        Preedit(Context c) {
            super(c);
            bg.setColor(Color.rgb(49, 50, 68));
            text.setColor(Color.rgb(249, 226, 175));
            text.setTypeface(act.termTypeface());
            setFocusable(false);
        }

        @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); getViewTreeObserver().addOnPreDrawListener(this); }

        @Override protected void onDetachedFromWindow() { getViewTreeObserver().removeOnPreDrawListener(this); super.onDetachedFromWindow(); }

        /** 조합 중에 커서가 옮겨 가면 따라간다: 폰을 돌리면 줄·칸 수가 바뀌고 셸이 프롬프트를 다시 그린다 */
        @Override public boolean onPreDraw() {
            TerminalBackend b = local();
            if (b != null && !composing().isEmpty() && (b.cursorCol() != drawnCol || b.cursorRow() != drawnRow)) invalidate();
            return true;
        }

        private String composing() { return comp.isComposing() ? comp.composing() : imeComposing; }

        @Override protected void onDraw(Canvas c) {
            TerminalBackend b = local();
            String s = composing();
            if (b == null || s.isEmpty()) return;
            drawnCol = b.cursorCol();
            drawnRow = b.cursorRow();
            if (b.topRow() != 0) return;
            float cw = b.cellWidth();
            int lh = b.lineHeight();
            text.setTextSize(lh * 0.8f);
            float x = b.cursorCol() * cw, y = b.cursorRow() * lh, w = Math.max(cw * 2, text.measureText(s) + cw);
            c.drawRect(x, y, x + w, y + lh, bg);
            c.drawText(s, x + (w - text.measureText(s)) / 2, y + lh * 0.82f, text);
            c.drawRect(x, y + lh - 3, x + w, y + lh, text);
        }
    }
}
