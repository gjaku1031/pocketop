package io.github.gjaku1031.pocketop.screen.settings;

import android.app.AlertDialog;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.PocketopActivity;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.settings.BackgroundColor;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.Theme;

import java.util.function.Consumer;

/**
 * 설정 › 모양 › 배경색의 '직접 고르기' 창 (사용자 12-20): R·G·B 미끄럼 셋과 {@code #RRGGBB} 글 칸, 고르는 대로 바뀌는 미리 보기, 적용·취소.
 * <p>
 * 너무 밝은 색은 막지 않고 {@link BackgroundColor#readable} 이 어둡게 맞춘 색을 미리 보기에 칠하고 그렇게 맞춘다고 적는다.
 * 적용하면 맞춘 색의 {@code #rrggbb} 를 넘긴다 (저장은 부른 쪽이 설정 명령으로). 닫히면 폰 화면이 다시 마우스·키보드를 잡는다.
 */
public final class ColorPicker {
    private static final String[] CHANNELS = {"R", "G", "B"};
    private static final float T_BODY = 17, T_SMALL = 15;

    private final PocketopActivity act;
    private final SeekBar[] bars = new SeekBar[3];
    private final TextView[] numbers = new TextView[3];
    /** 미리 보기: 맞춘 배경색 위의 앱 글 */
    private final TextView sample, note;
    private final EditText hex;
    /** 미끄럼과 글 칸이 서로를 고치는 동안 되울리지 않게 */
    private boolean syncing;
    private int color;

    private ColorPicker(PocketopActivity act, int start) {
        this.act = act;
        this.color = start & 0xFFFFFF;
        sample = text(Texts.get(R.string.color_pick_sample), T_BODY, BackgroundColor.TEXT);
        sample.setGravity(Gravity.CENTER);
        note = text("", T_SMALL, Theme.SUBTEXT0);
        hex = new EditText(act);
    }

    /**
     * 창을 띄운다.
     *
     * @param act  폰 화면의 액티비티
     * @param now  지금 저장된 배경색 값 (미리 둔 이름이나 {@code #rrggbb})
     * @param navy 남색 (처음 바탕색, 고른 색이 없을 때 처음 자리)
     * @param done 적용하면 맞춘 {@code #rrggbb} 를 받는다
     */
    public static void show(PocketopActivity act, String now, int navy, Consumer<String> done) {
        new ColorPicker(act, BackgroundColor.color(now, navy)).open(done);
    }

    private void open(Consumer<String> done) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(6), dp(24), dp(6));
        box.addView(sample, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(72)));
        note.setPadding(0, dp(6), 0, dp(6));
        box.addView(note);
        for (int i = 0; i < 3; i++) box.addView(channel(i));
        hex.setHint("#RRGGBB");
        hex.setTextColor(Theme.TEXT);
        hex.setHintTextColor(Theme.OVERLAY0);
        hex.setSingleLine(true);
        hex.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        // 가로로 쥔 폰에서 키보드가 창을 다 덮는 입력 화면으로 바뀌면 미리 보기가 안 보인다
        hex.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        hex.setTextSize(TypedValue.COMPLEX_UNIT_SP, T_BODY);
        hex.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                if (syncing) return;
                Integer c = BackgroundColor.parse(s.toString().trim());
                if (c != null) set(c, false);
            }
        });
        box.addView(hex);
        ScrollView scroll = new ScrollView(act);
        scroll.addView(box);
        set(color, true);

        TextView title = text(Texts.get(R.string.color_pick_title), T_BODY + 2, Theme.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(dp(24), dp(20), dp(24), dp(6));
        io.github.gjaku1031.pocketop.shellinput.ShellInput.of(act).typing(hex);
        AlertDialog d = new AlertDialog.Builder(act).setCustomTitle(title).setView(scroll)
                .setNegativeButton(Texts.get(R.string.page_cancel), null)
                .setPositiveButton(Texts.get(R.string.color_pick_apply), (x, w) -> done.accept(BackgroundColor.hex(BackgroundColor.readable(color))))
                .setOnDismissListener(x -> act.recapture()).create();
        d.show();
        for (int w : new int[]{AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE}) {
            Button b = d.getButton(w);
            if (b != null) b.setTextSize(TypedValue.COMPLEX_UNIT_SP, T_BODY);
        }
    }

    /** R·G·B 한 줄: 이름, 미끄럼 0~255, 지금 값 */
    private View channel(int i) {
        LinearLayout row = new LinearLayout(act);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(text(CHANNELS[i], T_BODY, Theme.TEXT), new LinearLayout.LayoutParams(dp(24), LinearLayout.LayoutParams.WRAP_CONTENT));
        SeekBar bar = new SeekBar(act);
        bar.setMax(255);
        bar.setFocusable(false);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean user) {
                if (!user || syncing) return;
                int shift = 16 - 8 * i;
                set(color & ~(0xFF << shift) | v << shift, true);
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        bars[i] = bar;
        row.addView(bar, new LinearLayout.LayoutParams(0, dp(48), 1));
        numbers[i] = text("", T_SMALL, Theme.SUBTEXT0);
        numbers[i].setGravity(Gravity.END);
        row.addView(numbers[i], new LinearLayout.LayoutParams(dp(40), LinearLayout.LayoutParams.WRAP_CONTENT));
        return row;
    }

    /**
     * 고른 색을 바꾸고 미끄럼·숫자·미리 보기를 맞춘다.
     *
     * @param rgb      고른 색 (맞추기 전)
     * @param fillText 글 칸도 고칠지 (글 칸에서 고칠 때는 쓰는 중인 글을 건드리지 않는다)
     */
    private void set(int rgb, boolean fillText) {
        color = rgb & 0xFFFFFF;
        syncing = true;
        for (int i = 0; i < 3; i++) {
            int v = color >> (16 - 8 * i) & 0xFF;
            if (bars[i] != null && bars[i].getProgress() != v) bars[i].setProgress(v);
            if (numbers[i] != null) numbers[i].setText(String.valueOf(v));
        }
        if (fillText) hex.setText(BackgroundColor.hex(color).toUpperCase(java.util.Locale.ROOT));
        syncing = false;
        int shown = BackgroundColor.readable(color);
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(shown);
        fill.setCornerRadius(dp(10));
        fill.setStroke(dp(1), Theme.OVERLAY0);
        sample.setBackground(fill);
        boolean darkened = (shown & 0xFFFFFF) != color;
        note.setText(darkened ? Texts.get(R.string.color_pick_darkened, BackgroundColor.hex(shown)) : "");
        note.setVisibility(darkened ? View.VISIBLE : View.INVISIBLE);
    }

    private TextView text(String s, float sp, int color) {
        TextView t = new TextView(act);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTypeface(Theme.UI);
        return t;
    }

    private int dp(float v) { return Math.round(v * act.getResources().getDisplayMetrics().density); }
}
