package io.github.gjaku1031.pocketop.input;

import android.content.Context;
import android.hardware.input.InputManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 게스트 데스크탑에 넘길 키보드 배열 지켜보기 (결정 73·91, ADR-0040). 바깥 키보드에 안드로이드가 쓰는 배열을 읽고, 읽지
 * 못했으면 미국 배열이다 ({@link KeyboardLayout#effective}). 앱에 따로 고르는 설정은 없다 (0.5.5). 그 배열은 안드로이드 설정에서 바뀌므로 장치 소식이 올 때와
 * 화면이 다시 보일 때 다시 읽는다. 자리마다 푼 키를 기억하는 셸 입력에도 그때 알린다. 폰 터미널·Pocketop 단축키·한글 조합은 안드로이드가 푼 키를 그대로 쓰므로 여기와 무관하다.
 * {@link #detected} 만 아무 스레드에서, 나머지는 메인 스레드에서 부른다.
 */
public final class KeyboardLayoutWatch {
    static final String TAG = "PocketopKeyboard";
    /** 장치 소식은 몰려 온다 (붙는 동안 여러 번, 배터리 값): 잠잠해진 뒤 한 번만 읽는다 */
    private static final long SETTLE_MS = 500;

    /** 다시 읽는 까닭. 로그에만 적는다 */
    @NotShown("로그")
    public enum Why {
        START("시작"), DEVICES("바깥 키보드 소식"), RESUMED("화면이 다시 보임"), DEBUG("디버그");
        final String log;
        Why(String log) { this.log = log; }
    }

    private final InputManager input;
    /** XKB 배열을 받는 쪽 (컴포지터 프로세스로 가는 길). 같은 값을 다시 줘도 된다 */
    private final Consumer<String> guest;
    /** 푼 키를 기억해 둔 쪽에 "버리고 다시 물어라" 를 전하는 길 */
    private final Runnable forget;
    /** 지금 붙은 바깥 키보드의 장치 번호들 (시험이 바꿔 끼운다) */
    private final Supplier<List<Integer>> keyboards;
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

    /**
     * 지켜보기를 만든다. 듣기는 {@link #start} 부터.
     *
     * @param c      아무 Context (입력 관리자를 얻는다)
     * @param guest  XKB 배열({@link KeyboardLayout#xkb})을 받는 쪽. 같은 값을 다시 줘도 된다
     * @param forget 배열이 바뀌었을 수 있을 때마다 부른다: 자리마다 푼 키를 기억해 둔 쪽(셸 입력)이 버리고 다시 묻는다.
     *               배열이 그대로여도 부르므로 여러 번 불려도 되는 것이어야 한다
     */
    public KeyboardLayoutWatch(Context c, Consumer<String> guest, Runnable forget) {
        this(c.getSystemService(InputManager.class), KeyLocations::externalKeyboards, guest, forget);
    }

    /** 시험용: 붙은 키보드를 넘겨준다 (단위 시험의 {@code InputDevice} 는 껍데기다) */
    KeyboardLayoutWatch(InputManager input, Supplier<List<Integer>> keyboards, Consumer<String> guest, Runnable forget) {
        this.input = input;
        this.keyboards = keyboards;
        this.guest = guest;
        this.forget = forget;
    }

    /** 장치 소식을 듣기 시작하고 지금 한 번 읽는다 */
    public void start() {
        input.registerInputDeviceListener(devices, main);
        look(Why.START);
    }

    /** 장치 소식 듣기를 그만둔다 (미뤄 둔 읽기도 버린다) */
    public void stop() {
        input.unregisterInputDeviceListener(devices);
        main.removeCallbacks(devicesChanged);
    }

    private void soon() {
        main.removeCallbacks(devicesChanged);
        main.postDelayed(devicesChanged, SETTLE_MS);
    }

    /**
     * 다시 정해 게스트와 셸 입력에 알린다. 바뀐 것이 있을 때만 로그에 적는다.
     *
     * @param why 다시 읽는 까닭 (로그에만)
     */
    @NotShown("로그")
    public void look(Why why) {
        // 정한 배열이 앞과 같아도 알린다: 앱이 모르는 배열끼리 바뀌면 여기의 답은 그대로인데 키는 달라진다
        forget.run();
        List<KeyboardLayout> each = new ArrayList<>();
        StringBuilder found = new StringBuilder();
        for (int id : keyboards.get()) {
            KeyboardLayout l = KeyboardLayoutMatch.nearest(KeyLocations.glyphs(id));
            each.add(l);
            found.append(found.length() == 0 ? "" : ", ").append(l == null ? "모름" : l.id);
        }
        KeyboardLayout read = KeyboardLayoutMatch.among(each);
        KeyboardLayout now = KeyboardLayout.effective(read);
        String said = "바깥 키보드 " + each.size() + "개" + (each.isEmpty() ? "" : " (" + found + ")")
                + (KeyLocations.readable() ? "" : ", 이 폰은 배열을 읽지 못함") + " → " + now.xkb();
        if (!said.equals(line)) Log.i(TAG, "키보드 배열 (" + why.log + "): " + said);
        line = said;
        detected = read;
        guest.accept(now.xkb());
    }

    /** 안드로이드의 배열에서 알아낸 것. 모르면 null */
    KeyboardLayout detected() { return detected; }

    /** @return 데스크탑에 알린 배열 (null 이 아니다) */
    public KeyboardLayout effective() { return KeyboardLayout.effective(detected); }

    /**
     * 디버그 {@code debug keyboard}: 지금 다시 읽고 답한다.
     *
     * @return 정한 배열과 키보드마다 읽은 것을 적은 한 줄
     */
    @NotShown("디버그 인텐트의 답")
    public String describe() {
        look(Why.DEBUG);
        return line;
    }
}
