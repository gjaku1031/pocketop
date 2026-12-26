package io.github.gjaku1031.pocketop.moonlight;

import android.view.KeyEvent;

import com.limelight.binding.input.KeyboardTranslator;

/**
 * 안드로이드 키 → 스트림 PC 의 키 (Windows 가상 키). 표는 상류 {@link KeyboardTranslator} 것이고,
 * 거기 없는 키보드의 한/영·한자 키, + 키의 Shift, 숫자판 Enter 의 확장 키 표시만 Pocketop 이 여기서 더한다.
 */
final class StreamKeys {
    static final int VK_HANJA = 0x19;
    /** 확장 키 표시 (common-c Limelight.h 의 MODIFIER_EXTENDED). Sunshine 이 읽고, Apollo 는 보지 않는다 */
    static final int MOD_EXTENDED = 0x10;
    /** 상류가 보내는 키 값의 윗바이트 (KeyboardTranslator.KEY_PREFIX). PC 는 아랫바이트만 본다 */
    private static final int KEY_PREFIX = 0x8000;

    private final KeyboardTranslator translator;

    StreamKeys(KeyboardTranslator translator) { this.translator = translator; }

    /** Windows 가상 키 (1~255). PC 키로 바꿀 수 없으면 0 */
    int vk(int keyCode, int scanCode, int deviceId) {
        // 리눅스 KEY_HANGEUL(122)·KEY_HANJA(123): 안드로이드 기본 키 배열이 KANA·EISU 로 준다
        if (keyCode == KeyEvent.KEYCODE_KANA) return StreamInput.VK_HANGUL;
        if (keyCode == KeyEvent.KEYCODE_EISU) return VK_HANJA;
        return translator.translate(keyCode, scanCode, deviceId) & 0xFF;
    }

    /**
     * 그 키를 미국 배열 기준 값으로 맞춰 보냈는지. 맞췄으면 PC 가 스캔코드로 넣고(게임·한글 IME 가 물리 키 자리로 읽는다),
     * 아니면 PC 의 지금 배열로 풀어 넣는다. 장치를 모르면(-1: adb·화면 키보드) 맞추지 못한 것으로 본다 (상류와 같다)
     */
    boolean normalized(int keyCode, int deviceId) { return translator.hasNormalizedMapping(keyCode, deviceId); }

    /**
     * 그 키와 함께 보낼 수식키. 안드로이드의 + 키(KEYCODE_PLUS)는 Shift 없이도 + 인데 PC 키는 =/+ 하나뿐이라, Shift 를 더해야 + 가 된다
     * (본가 b9c5eddd). 미국 배열로 맞춘 키({@link #normalized})에는 더하지 않는다: 그때는 글자가 아니라 눌린 자리의 키를 보낸다.
     * 숫자판 Enter 는 Windows 에서 Enter 와 가상 키가 같고 확장 키 표시로만 갈린다 (moonlight-qt c0f62ad6 과 같다).
     *
     * @param keyCode   안드로이드 키 번호
     * @param deviceId  입력 장치, 모르면 -1
     * @param modifiers 지금 눌린 수식키 ({@code StreamInput.MOD_*} 의 합)
     * @return PC 로 보낼 수식키의 합
     */
    int modifiers(int keyCode, int deviceId, int modifiers) {
        if (keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) return modifiers | MOD_EXTENDED;
        return keyCode == KeyEvent.KEYCODE_PLUS && !normalized(keyCode, deviceId) ? modifiers | StreamInput.MOD_SHIFT : modifiers;
    }

    /** PC 로 보내는 키 값 (상류 형식) */
    static short wire(int vk) { return (short) (KEY_PREFIX | (vk & 0xFF)); }
}
