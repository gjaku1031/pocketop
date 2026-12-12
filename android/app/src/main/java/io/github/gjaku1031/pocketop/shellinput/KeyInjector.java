package io.github.gjaku1031.pocketop.shellinput;

import android.annotation.SuppressLint;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 안드로이드에 키를 넣는다 (셸 uid 의 INJECT_EVENTS, {@code input keyevent} 와 같은 길). 입력 상주에서만 쓴다: 앱은 이 권한을 얻지 못한다.
 * 공개 API 가 아니라 이름으로 찾는다. 안드로이드 14 부터는 {@code InputManagerGlobal} 에 있다. 못 찾거나 거절되면 로그를 남기고 그 키를 버린다.
 * 시스템 서버를 부르는 일이라 제 스레드에서 차례대로 한다: 본 고리(키와 마우스)가 기다리지 않게.
 */
final class KeyInjector implements InputRelay.Phone {
    /** {@code InputManager.INJECT_INPUT_EVENT_MODE_ASYNC} */
    private static final int ASYNC = 0;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "deck-input-phone");
        t.setDaemon(true);
        return t;
    });
    /** 누르고 있는 키의 누른 때 (길게 누르기를 안드로이드가 이것으로 잰다). worker 만 */
    private final Map<Integer, Long> downAt = new HashMap<>();
    private Object manager;
    private Method inject;

    @Override public void key(int code, boolean down, int repeat) {
        long now = SystemClock.uptimeMillis();
        worker.execute(() -> send(code, down, repeat, now));
    }

    private void send(int code, boolean down, int repeat, long now) {
        if (down && repeat == 0) downAt.put(code, now);
        Long since = down ? downAt.get(code) : downAt.remove(code);
        KeyEvent e = new KeyEvent(since == null ? now : since, now, down ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP, code, repeat, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD);
        try {
            if (inject == null) find();
            if (!Boolean.TRUE.equals(inject.invoke(manager, e, ASYNC))) Log.w(InputRelay.TAG, "폰 키를 안드로이드가 받지 않음");
        } catch (ReflectiveOperationException | RuntimeException x) {
            Log.w(InputRelay.TAG, "폰 키를 넣지 못함", x);
        }
    }

    @SuppressLint({"PrivateApi", "DiscouragedPrivateApi"})   // app_process 로 뜬 셸 프로세스에는 비공개 API 막기가 없다
    private void find() throws ReflectiveOperationException {
        Class<?> c;
        try {
            c = Class.forName("android.hardware.input.InputManagerGlobal");
        } catch (ClassNotFoundException older) {
            c = Class.forName("android.hardware.input.InputManager");
        }
        manager = c.getMethod("getInstance").invoke(null);
        inject = c.getMethod("injectInputEvent", InputEvent.class, int.class);
    }
}
