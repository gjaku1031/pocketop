package io.github.gjaku1031.pocketop.input;

import android.app.Activity;

import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 키 잡기 port({@link KeyGrab})의 안드로이드 adapter.
 * 안드로이드 16.1+ 공식 키 잡기({@code setKeyboardCaptureEnabled}, 권한 {@code CAPTURE_KEYBOARD})는 쓰지 않는다 (F-50, UPSTREAM.md U-67):
 * 그것을 켠 창에서는 ESC 가 안드로이드 'ESC 로 앱 끝내기' 몸짓이 되어 ESC 마다 Toast, 1초 누르면 Pocketop 태스크가 지워진다.
 * 삼성 것으로도 ⌘ 조합·Alt+Tab 이 Pocketop 에 온다 (12-09 폰 실기). 그래서 공식 adapter 를 지웠다
 */
public final class AndroidKeyGrab {
    private AndroidKeyGrab() { }

    /**
     * 삼성 숨은 API {@code SemWindowManager.requestMetaKeyEvent} (상류 문라이트와 같은 방식, F-19).
     * 삼성이 아니면 클래스가 없어 던진다
     */
    public static final class Samsung implements KeyGrab {
        private final Activity act;

        /**
         * 그 창의 키 잡기를 만든다.
         *
         * @param act 키를 받을 Activity (그 창에 켠다)
         */
        public Samsung(Activity act) { this.act = act; }

        @NotShown("로그")
        @Override public String name() { return "삼성 requestMetaKeyEvent"; }

        @Override public void set(boolean on) throws Exception {
            Class<?> c = Class.forName("com.samsung.android.view.SemWindowManager");
            Object wm = c.getMethod("getInstance").invoke(null);
            if (wm == null) throw new IllegalStateException("SemWindowManager.getInstance() 가 null");
            c.getDeclaredMethod("requestMetaKeyEvent", android.content.ComponentName.class, boolean.class).invoke(wm, act.getComponentName(), on);
        }
    }
}
