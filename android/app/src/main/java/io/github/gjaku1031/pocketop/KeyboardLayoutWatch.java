package io.github.gjaku1031.pocketop;

import android.content.Context;
import android.hardware.input.InputManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import io.github.gjaku1031.pocketop.input.KeyLocations;
import io.github.gjaku1031.pocketop.input.KeyboardLayout;
import io.github.gjaku1031.pocketop.input.KeyboardLayoutMatch;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 게스트 데스크탑에 넘길 키보드 배열 지켜보기 (#30, 결정 73·91, ADR-0040). 설정에서 고른 값이 먼저고, 고르지 않았으면 바깥 키보드에
 * 안드로이드가 쓰는 배열을 읽는다 ({@link KeyboardLayout#effective}). 그 배열은 안드로이드 설정에서 바뀌므로 장치 소식이 올 때와
 * 화면이 다시 보일 때 다시 읽는다. 폰 터미널·Pocketop 단축키·한글 조합은 안드로이드가 푼 키를 그대로 쓰므로 여기와 무관하다.
 * {@link #detected} 만 아무 스레드에서, 나머지는 메인 스레드에서 부른다.
 */
final class KeyboardLayoutWatch {
    static final String TAG = "PocketopKeyboard";
    /** 장치 소식은 몰려 온다 (붙는 동안 여러 번, 배터리 값): 잠잠해진 뒤 한 번만 읽는다 */
    private static final long SETTLE_MS = 500;

    /** 다시 읽는 까닭. 로그에만 적는다 */
    @NotShown("로그")
    enum Why {
        START("시작"), DEVICES("바깥 키보드 소식"), SETTING("설정"), RESUMED("화면이 다시 보임"), DEBUG("디버그");
        final String log;
        Why(String log) { this.log = log; }
    }

    private final InputManager input;
    private final PocketopSettings settings;
    /** XKB 배열을 받는 쪽 (컴포지터 프로세스로 가는 길). 같은 값을 다시 줘도 된다 */
    private final Consumer<String> guest;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable devicesChanged = () -> look(Why.DEVICES);
    private volatile KeyboardLayout detected;
    /** 마지막으로 정한 것을 적은 줄 (로그와 디버그 답) */
    private String line = "";

    private final InputManager.InputDeviceListener devices = new InputManager.InputDeviceListener() {
        @Override public void onInputDeviceAdded(int id) { soon(); }
        @Override public void onInputDeviceRemoved(int id) { soon(); }
        @Override public void onInputDeviceChanged(int id) { soon(); }
    };

    KeyboardLayoutWatch(Context c, PocketopSettings settings, Consumer<String> guest) {
        input = c.getSystemService(InputManager.class);
        this.settings = settings;
        this.guest = guest;
    }

    void start() {
        input.registerInputDeviceListener(devices, main);
        look(Why.START);
    }

    void stop() {
        input.unregisterInputDeviceListener(devices);
        main.removeCallbacks(devicesChanged);
    }

    private void soon() {
        main.removeCallbacks(devicesChanged);
        main.postDelayed(devicesChanged, SETTLE_MS);
    }

    /** 다시 정해 게스트에 알린다. 바뀐 것이 있을 때만 로그에 적는다 */
    @NotShown("로그")
    void look(Why why) {
        List<KeyboardLayout> each = new ArrayList<>();
        StringBuilder found = new StringBuilder();
        for (int id : KeyLocations.externalKeyboards()) {
            KeyboardLayout l = KeyboardLayoutMatch.nearest(KeyLocations.glyphs(id));
            each.add(l);
            found.append(found.length() == 0 ? "" : ", ").append(l == null ? "모름" : l.id);
        }
        KeyboardLayout read = KeyboardLayoutMatch.among(each);
        String setting = settings.getString(PocketopSettings.KEYBOARD_LAYOUT);
        KeyboardLayout now = KeyboardLayout.effective(setting, read);
        String said = "고른 값 " + setting + ", 바깥 키보드 " + each.size() + "개" + (each.isEmpty() ? "" : " (" + found + ")")
                + (KeyLocations.readable() ? "" : ", 이 폰은 배열을 읽지 못함") + " → " + now.xkb();
        if (!said.equals(line)) Log.i(TAG, "키보드 배열 (" + why.log + "): " + said);
        line = said;
        detected = read;
        guest.accept(now.xkb());
    }

    /** 안드로이드의 배열에서 알아낸 것. 모르면 null */
    KeyboardLayout detected() { return detected; }

    /** 데스크탑에 알린 배열 */
    KeyboardLayout effective() { return KeyboardLayout.effective(settings.getString(PocketopSettings.KEYBOARD_LAYOUT), detected); }

    /** 디버그 {@code gui "keyboard"}: 지금 다시 읽고 답한다 */
    @NotShown("디버그 인텐트의 답")
    String describe() {
        look(Why.DEBUG);
        return line;
    }
}
