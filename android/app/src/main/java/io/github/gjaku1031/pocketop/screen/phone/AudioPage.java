package io.github.gjaku1031.pocketop.screen.phone;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.PocketopActivity;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.util.List;

/**
 * 소리 페이지: 왼쪽은 출력 장치, 오른쪽은 음량. 무엇을 보이는지는 {@link PhoneScreenState#audioRows},
 * 언제 다시 그리는지는 {@link PhoneScreenPages} 가 정한다 ({@link PhoneScreen} 에서 떼어 냄, #187)
 */
final class AudioPage {
    final LinearLayout view;
    private final PocketopActivity act;
    /** 출력 장치를 골랐다: 같은 줄이어도 다음 묶음에서 다시 그린다 */
    private final Runnable renew;

    AudioPage(PocketopActivity act, Runnable renew) {
        this.act = act;
        this.renew = renew;
        view = new LinearLayout(act);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setPadding(28, 8, 28, 20);
    }

    private static Drawable round(int color) { return TileGrid.card(color, 18); }

    /** 오디오 출력 페이지를 그 줄들로 새로 만든다 ({@link PhoneScreenPages} 가 줄이 바뀔 때만 부른다) */
    void show(List<PhoneScreenState.AudioRow> rows) {
        view.removeAllViews();
        AudioManager am = (AudioManager) act.getSystemService(Context.AUDIO_SERVICE);

        // 왼쪽 절반: 출력 장치 목록
        LinearLayout list = new LinearLayout(act);
        list.setOrientation(LinearLayout.VERTICAL);
        list.addView(PhoneScreen.label(act, Texts.get(R.string.pocketop_audio_outputs), 15, TileGrid.SUB, true));
        for (PhoneScreenState.AudioRow r : rows) {
            boolean on = r.on;
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(28, 16, 28, 16);
            row.setBackground(round(on ? TileGrid.PRESSED : TileGrid.TILE));
            row.addView(PhoneScreen.label(act, (on ? "● " : "○ ") + r.label, 17, on ? TileGrid.ON : TileGrid.TEXT, true));
            if (r.sub != null) row.addView(PhoneScreen.label(act, r.sub, 13, TileGrid.SUB, false));
            row.setFocusable(false);
            row.setOnClickListener(v -> { renew.run(); act.setAudioTarget(r.key); act.recapture(); });   // Activity 가 모으기에 알려 다시 그린다
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 10, 0, 0);
            list.addView(row, lp);
        }
        ScrollView ls = new ScrollView(act);
        ls.setFocusable(false);
        ls.addView(list);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        half.setMargins(0, 0, 24, 0);
        view.addView(ls, half);

        // 오른쪽 절반: 음량 (Android 미디어 음량 — 지금 출력 장치에 적용)
        LinearLayout vol = new LinearLayout(act);
        vol.setOrientation(LinearLayout.VERTICAL);
        vol.setPadding(36, 24, 36, 24);
        vol.setBackground(round(TileGrid.TILE));
        vol.setGravity(Gravity.CENTER_HORIZONTAL);
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        TextView title = PhoneScreen.label(act, Texts.get(R.string.pocketop_volume), 15, TileGrid.SUB, true);
        TextView pct = PhoneScreen.label(act, "", 44, TileGrid.TEXT, true);
        pct.setGravity(Gravity.CENTER);
        SeekBar bar = new SeekBar(act);
        bar.setMax(max);
        bar.setProgress(am.getStreamVolume(AudioManager.STREAM_MUSIC));
        bar.setScaleY(2.2f);
        bar.setFocusable(false);
        Runnable show = () -> {
            int v = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            pct.setText(Math.round(v * 100f / max) + "%");
            if (bar.getProgress() != v) bar.setProgress(v);
        };
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean user) {
                if (user) am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0);
                show.run();
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { act.recapture(); }
        });
        LinearLayout btns = new LinearLayout(act);
        btns.setGravity(Gravity.CENTER);
        for (int dir : new int[]{-1, 1}) {
            TextView b = PhoneScreen.label(act, dir < 0 ? "－" : "＋", 34, TileGrid.TEXT, true);
            b.setGravity(Gravity.CENTER);
            b.setBackground(round(TileGrid.PRESSED));
            b.setOnClickListener(v -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                        dir < 0 ? AudioManager.ADJUST_LOWER : AudioManager.ADJUST_RAISE, 0);
                show.run();
                act.recapture();
            });
            b.setFocusable(false);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, 130, 1f);
            bl.setMargins(12, 0, 12, 0);
            btns.addView(b, bl);
        }
        vol.addView(title, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        vol.addView(pct, pl);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sl.setMargins(0, 0, 0, 40);
        vol.addView(bar, sl);
        vol.addView(btns, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        view.addView(vol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        show.run();
    }
}
