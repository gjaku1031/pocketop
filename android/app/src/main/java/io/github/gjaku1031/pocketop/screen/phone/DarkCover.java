package io.github.gjaku1031.pocketop.screen.phone;

import android.app.Activity;
import android.graphics.Color;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.phonescreen.PhoneDark;
import io.github.gjaku1031.pocketop.phonescreen.PhoneDarkFeed;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.Theme;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * 폰 화면 끄기의 화면 쪽: 창 전체를 덮는 검은 덮개와 창의 밝기 ({@link PhoneDarkFeed.Screen}). 덮개는 포커스를 받지 않아 키보드·마우스 잡기가 그대로고,
 * 닿은 손가락은 삼킨다: 꺼진 줄 알고 만진 것이 뒤의 타일을 누르지 않게. 두 번 두드리면 켠다.
 * 패널이 꺼진 동안의 두드림은 지킴이({@code panel.PanelGuard})도 따로 본다. 메인 스레드에서 쓴다.
 */
public final class DarkCover implements PhoneDarkFeed.Screen {
    /** 창의 밝기 (0~1). 0 은 폰에 따라 화면을 아예 끄는 값이라 쓰지 않는다 */
    private static final float DIMMEST = 0.01f;
    /** 안내 글을 옮기는 사이: 같은 자리를 오래 켜 두지 않는다 (번인) */
    private static final long MOVE_MS = 60_000;
    /** 안내 글이 설 자리 (남는 폭과 높이의 몇 할) */
    private static final float[][] PLACES = {{.5f, .5f}, {.2f, .3f}, {.8f, .7f}, {.3f, .8f}, {.7f, .2f}, {.5f, .1f}, {.1f, .6f}, {.9f, .4f}, {.5f, .9f}};
    private static final int HINT = Color.rgb(0x50, 0x50, 0x50);

    private final Activity act;
    private final BooleanSupplier asking, secondScreen;
    private final Consumer<Boolean> covered;
    private final PhoneDarkFeed feed;
    private final Runnable move = this::moveHint, words = this::say;
    private boolean front, volumeUp, volumeDown;
    private FrameLayout cover;
    private TextView hint;
    private int place;
    private long tapAt;

    /**
     * 만든다. {@link #attach} 부터 폰 화면 끄기가 이 창에 닿는다.
     *
     * @param act          덮을 창의 Activity
     * @param asking       허용·본인 확인 창이 떠 있는지
     * @param secondScreen 폰 화면이 데스크탑의 둘째 화면인지
     * @param covered      덮개를 얹거나(참) 걷은(거짓) 바로 뒤에 부른다: 덮인 화면이 갱신을 쉬게
     */
    public DarkCover(Activity act, BooleanSupplier asking, BooleanSupplier secondScreen, Consumer<Boolean> covered) {
        this.act = act;
        this.asking = asking;
        this.secondScreen = secondScreen;
        this.covered = covered;
        feed = PhoneDarkFeed.of(act);
    }

    /** Activity 가 만들어졌다 */
    public void attach() {
        feed.attach(this);
        feed.addObserver(words);
    }

    /** Activity 가 끝난다: 어두웠으면 켠다 */
    public void detach() {
        feed.removeObserver(words);
        feed.detach(this);
    }

    /**
     * 이 창이 앞에 왔거나 가려졌거나, 포커스가 바뀌었다.
     *
     * @param resumed 화면이 onResume 과 onPause 사이다
     * @param focused 창에 포커스가 있다
     */
    public void front(boolean resumed, boolean focused) {
        front = PhoneDarkFeed.front(resumed, focused, act.isInMultiWindowMode());
        feed.look();
    }

    /** 허용·본인 확인 창이나 둘째 화면이 뜨거나 닫혔다 */
    public void changed() { feed.look(); }

    /** 사람이 폰을 썼다 (터치, 폰 터미널에 친 키) */
    public void touched() { feed.dark().touched(); }

    /**
     * 이 창에 온 키에서 볼륨 위아래 동시 누름을 본다. 키는 먹지 않는다.
     *
     * @param e 키
     */
    public void key(KeyEvent e) {
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (e.getKeyCode() == KeyEvent.KEYCODE_VOLUME_UP) volumeUp = down;
        else if (e.getKeyCode() == KeyEvent.KEYCODE_VOLUME_DOWN) volumeDown = down;
        else return;
        if (volumeUp && volumeDown) feed.dark().light(PhoneDark.Why.VOLUME);
    }

    @Override public boolean front() { return front; }
    @Override public boolean asking() { return asking.getAsBoolean(); }
    @Override public boolean secondScreen() { return secondScreen.getAsBoolean(); }

    @Override public void dim(boolean on) {
        WindowManager.LayoutParams p = act.getWindow().getAttributes();
        p.screenBrightness = on ? DIMMEST : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        act.getWindow().setAttributes(p);
    }

    @Override public void cover(boolean on) {
        if (on == (cover != null)) return;
        if (!on) {
            cover.removeCallbacks(move);
            ((ViewGroup) cover.getParent()).removeView(cover);
            cover = null;
            covered.accept(false);
            return;
        }
        tapAt = 0;
        cover = new FrameLayout(act) {
            @Override public boolean dispatchTouchEvent(MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_UP) tapped(e);
                return true;
            }
        };
        cover.setBackgroundColor(Color.BLACK);
        cover.setFocusable(false);
        hint = new TextView(act);
        hint.setTextColor(HINT);
        hint.setTextSize(15);
        hint.setTypeface(Theme.UI);
        say();
        cover.addView(hint, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START));
        // 창의 맨 위에: 폰 터미널을 여닫으며 내용(setContentView)을 갈아도 남는다
        ((ViewGroup) act.getWindow().getDecorView()).addView(cover, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        cover.post(move);
        covered.accept(true);
    }

    /** 덮개의 글: 켜는 법과, 어둡게만 했으면 완전히 끄려면 할 일 */
    private void say() {
        if (cover == null) return;
        String tip = PhoneDarkWords.tip(feed.dark()), how = Texts.get(R.string.phone_dark_hint);
        hint.setText(tip == null ? how : String.join("\n", how, tip));
    }

    private void tapped(MotionEvent e) {
        long at = e.getEventTime();
        if (at - e.getDownTime() > ViewConfiguration.getLongPressTimeout()) return;
        boolean twice = tapAt != 0 && at - tapAt <= 2L * ViewConfiguration.getDoubleTapTimeout();
        tapAt = twice ? 0 : at;
        if (twice) feed.dark().light(PhoneDark.Why.TOUCH);
    }

    private void moveHint() {
        if (cover == null) return;
        float[] at = PLACES[place++ % PLACES.length];
        hint.setTranslationX(at[0] * Math.max(0, cover.getWidth() - hint.getWidth()));
        hint.setTranslationY(at[1] * Math.max(0, cover.getHeight() - hint.getHeight()));
        cover.postDelayed(move, MOVE_MS);
    }
}
