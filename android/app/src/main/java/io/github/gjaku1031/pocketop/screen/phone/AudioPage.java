package io.github.gjaku1031.pocketop.screen.phone;

import android.content.Context;
import android.content.res.ColorStateList;
import android.media.AudioManager;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.PocketopActivity;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.media.GuestVolume;
import io.github.gjaku1031.pocketop.screen.settings.SettingsView;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.util.List;
import java.util.function.IntConsumer;

/**
 * 소리 페이지: 왼쪽은 출력 장치, 오른쪽은 음량. 무엇을 보이는지는 {@link PhoneScreenState#audioRows},
 * 언제 다시 그리는지는 {@link PhoneScreenPages} 가 정한다 ({@link PhoneScreen} 에서 떼어 냄)
 */
final class AudioPage {
    final LinearLayout view;
    private final PocketopActivity act;
    /** 출력 장치를 골랐다: 같은 줄이어도 다음 묶음에서 다시 그린다 */
    private final Runnable renew;
    /** 음량 막대와 값을 지금 폰 값으로 다시 그린다 ({@link #show} 가 만든다, 그 전엔 아무것도 안 함) */
    private Runnable refresh = () -> { };
    /** 음량 알림을 그만 듣는 길 (듣지 않으면 null) */
    private Runnable unwatch;
    /** 사용자가 막대를 끄는 중: 알림이 와도 막대를 옮기지 않는다 (손가락 밑에서 튕기지 않게) */
    private boolean dragging;

    AudioPage(PocketopActivity act, Runnable renew) {
        this.act = act;
        this.renew = renew;
        view = new LinearLayout(act);
        view.setOrientation(LinearLayout.HORIZONTAL);
        // 설정 화면과 같은 바깥 여백
        view.setPadding(dp(10), dp(3), dp(10), dp(8));
    }

    /**
     * 페이지가 보이는 동안 폰 음량·음소거·출력 장치가 바뀌면 바로 다시 그린다 (폰 볼륨 단추, KDE 위젯, 명령으로 바꾼 것도).
     * 듣는 것은 음량 맞춤과 같은 알림이다 ({@link GuestVolume#watch}). 메인 스레드
     *
     * @param on 페이지가 보인다
     */
    void watch(boolean on) {
        if (on == (unwatch != null)) return;
        if (on) {
            unwatch = GuestVolume.watch(act, () -> refresh.run());
            refresh.run();
        } else {
            unwatch.run();
            unwatch = null;
        }
    }

    private int dp(float v) { return Math.round(v * act.getResources().getDisplayMetrics().density); }

    /** 묶음 제목 (출력 장치·음량): 설정의 작은 글과 같은 크기 */
    private TextView heading(int name) {
        TextView t = SettingsView.text(act, Texts.get(name), 14, TileGrid.SUB, true);
        t.setPadding(dp(4), dp(2), dp(4), dp(2));
        return t;
    }

    /**
     * 오디오 출력 페이지를 그 줄들로 새로 만든다 ({@link PhoneScreenPages} 가 줄이 바뀔 때만 부른다).
     * 꼴은 설정 화면과 한 식구다: 48dp 얇은 줄 ({@link SettingsView#slim}), 줄 안 단추는 '변경' 꼴 ({@link SettingsView#chip})
     *
     * @param rows 출력 장치 줄들 (위에서 아래로)
     */
    void show(List<PhoneScreenState.AudioRow> rows) {
        view.removeAllViews();
        AudioManager am = (AudioManager) act.getSystemService(Context.AUDIO_SERVICE);

        // 왼쪽: 출력 장치 목록
        LinearLayout list = SettingsView.column(act);
        list.addView(heading(R.string.pocketop_audio_outputs));
        for (PhoneScreenState.AudioRow r : rows) {
            boolean on = r.on;
            LinearLayout row = SettingsView.column(act);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(SettingsView.text(act, (on ? "● " : "○ ") + r.label, 16, on ? TileGrid.ON : TileGrid.TEXT, true));
            if (r.sub != null) row.addView(SettingsView.text(act, r.sub, 13, TileGrid.SUB, false));
            // Activity 가 모으기에 알려 다시 그린다
            SettingsView.press(act, row, on ? TileGrid.PRESSED : TileGrid.TILE, () -> { renew.run(); act.setAudioTarget(r.key); act.recapture(); });
            SettingsView.slim(act, row);
            row.setPadding(dp(14), dp(6), dp(14), dp(6));
            list.addView(row, SettingsView.slimGap(act));
        }
        ScrollView ls = new ScrollView(act);
        ls.setFocusable(false);
        ls.addView(list);
        view.addView(ls, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));

        // 오른쪽: 음량 한 줄 [－ ──●── ＋ 45%] (Android 미디어 음량 — 지금 출력 장치에 적용)
        LinearLayout side = SettingsView.column(act);
        side.addView(heading(R.string.pocketop_volume));
        LinearLayout vol = new LinearLayout(act);
        vol.setGravity(Gravity.CENTER_VERTICAL);
        vol.setBackground(TileGrid.card(TileGrid.TILE, dp(8)));
        SettingsView.slim(act, vol);
        vol.setPadding(dp(4), 0, dp(14), 0);
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        TextView pct = SettingsView.text(act, "", 15, TileGrid.ACCENT, true);
        pct.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        pct.setMinWidth(dp(48));
        SeekBar bar = new SeekBar(act);
        bar.setMax(max);
        bar.setProgress(am.getStreamVolume(AudioManager.STREAM_MUSIC));
        bar.setProgressTintList(ColorStateList.valueOf(TileGrid.ACCENT));
        bar.setThumbTintList(ColorStateList.valueOf(TileGrid.ACCENT));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(TileGrid.SUB));
        bar.setFocusable(false);   // 포커스를 가져가면 잡은 마우스가 풀린다
        bar.setContentDescription(Texts.get(R.string.pocketop_volume));
        Runnable show = () -> {
            int v = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            boolean mute = am.isStreamMute(AudioManager.STREAM_MUSIC);
            pct.setText(mute ? Texts.get(R.string.pocketop_volume_muted) : Math.round(v * 100f / max) + "%");
            pct.setTextColor(mute ? TileGrid.SUB : TileGrid.ACCENT);
            if (!dragging && bar.getProgress() != v) bar.setProgress(v);
        };
        refresh = show;
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean user) {
                if (user) am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0);
                show.run();
            }
            @Override public void onStartTrackingTouch(SeekBar s) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar s) { dragging = false; show.run(); act.recapture(); }
        });
        // －·＋ 단추와 마우스 휠은 같은 한 칸 올리고 내리기다
        IntConsumer step = dir -> {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                    dir < 0 ? AudioManager.ADJUST_LOWER : AudioManager.ADJUST_RAISE, 0);
            show.run();
            act.recapture();
        };
        View.OnGenericMotionListener wheel = (v, e) -> {
            if (e.getAction() != MotionEvent.ACTION_SCROLL) return false;
            float y = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
            if (y == 0) return false;
            step.accept(y > 0 ? 1 : -1);
            return true;
        };
        vol.setOnGenericMotionListener(wheel);
        bar.setOnGenericMotionListener(wheel);
        TextView less = SettingsView.text(act, "－", 15, TileGrid.TEXT, true);
        SettingsView.chip(act, less, () -> step.accept(-1));
        less.setContentDescription(Texts.get(R.string.settings_less));
        TextView more = SettingsView.text(act, "＋", 15, TileGrid.TEXT, true);
        SettingsView.chip(act, more, () -> step.accept(1));
        more.setContentDescription(Texts.get(R.string.settings_more));
        vol.addView(less);
        vol.addView(bar, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        vol.addView(more);
        vol.addView(pct);
        side.addView(vol, SettingsView.slimGap(act));
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        half.setMarginStart(dp(10));
        view.addView(side, half);
        show.run();
    }
}
