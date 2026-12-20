package io.github.gjaku1031.pocketop.input;

import android.util.Log;

/**
 * 키 잡기 port: ⌘(Meta) 조합·Alt+Tab 같은 시스템 단축키를 안드로이드가 가로채지 않고 Pocketop 창에 주게 켜고 끈다.
 * 켜지 않으면 ⌘ 조합이 시스템 단축키가 된다 (⌘K = 삼성 캘린더, F-19). 데스크탑에서는 ⌘ 조합이 모두 KDE 로 가야 한다 (ADR-0031 결정 7).
 * adapter 는 삼성 숨은 API 하나 ({@link AndroidKeyGrab}, {@code PocketopActivity} 가 {@link Logged} 로 감싸 넘김). 안드로이드 공식 키 잡기는 쓰지 않는다 (F-50).
 */
public interface KeyGrab {
    /** @return 로그에 남길 이름 */
    String name();

    /**
     * 켜고 끈다.
     *
     * @param on 켜면 true (Pocketop 창이 시스템 단축키를 받는다)
     * @throws Exception 이 기기에서 안 된다 (까닭이 예외 글에)
     */
    void set(boolean on) throws Exception;

    /**
     * 로그를 남기는 감싸개: adapter 하나를 켜고 끌 때마다 로그 한 줄 (태그 {@link #TAG}, adapter 이름이 든다 — 폰에서 어느 것이 쓰였는지
     * 이것으로 본다). adapter 가 던지면 로그만 남긴다 (예전 {@code setMetaKeyCapture} 와 같다: 삼성이 아닌 폰).
     * 다른 adapter 로 넘어가지 않는다: 공식 키 잡기로 넘어가면 ESC 길게가 Pocketop 을 끝낸다 (F-50)
     */
    final class Logged implements KeyGrab {
        static final String TAG = "PocketopKeyGrab";
        private final KeyGrab grab;

        /**
         * 감싼다.
         *
         * @param grab 감쌀 adapter
         */
        public Logged(KeyGrab grab) { this.grab = grab; }

        @Override public String name() { return grab.name(); }

        @Override public void set(boolean on) {
            try {
                grab.set(on);
                Log.i(TAG, grab.name() + " " + (on ? "켬" : "끔"));
            } catch (Throwable t) {
                Log.w(TAG, grab.name() + " 불가: " + t);
            }
        }
    }
}
