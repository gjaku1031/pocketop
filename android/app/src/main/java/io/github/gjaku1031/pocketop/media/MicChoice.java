package io.github.gjaku1031.pocketop.media;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.log.Masked;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.ShownText;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 마이크 고르기 (사용자 12-06): 폰에 붙은 입력 장치 목록, 고른 것의 기억, 지금 쓸 장치 셈.
 * <ul>
 * <li>목록: 폰 내장 마이크(여럿이어도 하나로), 블루투스·유선·USB 등 {@code AudioManager.getDevices(GET_DEVICES_INPUTS)} 의 사람용 입력,
 *     맨 끝에 '무음'.</li>
 * <li>기억: 장치 종류와 이름의 열쇠 {@code "<종류>:<이름>"} (안드로이드 장치 id 는 다시 붙을 때마다 바뀐다). 내장은 {@value #BUILTIN},
 *     무음은 {@value #MUTE}. 설정 {@code PocketopSettings.MIC_DEVICE}.</li>
 * <li>고른 장치가 빠져 있으면 폰 내장으로 쓰고 {@link Pick#fallback} (머리줄 {@link #FALLBACK_NOTE}). 다시 붙으면 같은 열쇠로 다시 맞는다.</li>
 * </ul>
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험): 장치는 {@link Dev} 로 받는다. 종류 값은 {@code AudioDeviceInfo.TYPE_*} 와 같다.
 */
public final class MicChoice {
    private MicChoice() { }

    /** 열쇠: 폰 내장 마이크 (기본) */
    public static final String BUILTIN = "builtin";
    /** 열쇠: 무음 (폰 마이크를 열지 않고 0 을 보낸다) */
    public static final String MUTE = "mute";
    /** 고른 장치가 빠져 폰 내장으로 쓸 때 머리줄 글 */
    public static final ShownText FALLBACK_NOTE = ShownText.of(R.string.note_mic);

    // AudioDeviceInfo.TYPE_* 와 같은 값 (상수를 옮겨 적어 안드로이드 없이 시험한다)
    public static final int WIRED_HEADSET = 3, LINE_ANALOG = 5, LINE_DIGITAL = 6, BLUETOOTH_SCO = 7, USB_DEVICE = 11, USB_ACCESSORY = 12,
            DOCK = 13, BUILTIN_MIC = 15, USB_HEADSET = 22, BLE_HEADSET = 26;

    /** 입력 장치 하나 ({@code AudioDeviceInfo} 의 id·종류·이름) */
    public static final class Dev {
        public final int id, type;
        public final String name;
        /**
         * 장치 하나.
         *
         * @param id   {@code AudioDeviceInfo.getId}
         * @param type {@code AudioDeviceInfo.TYPE_*}
         * @param name 제품 이름 (null 이면 빈 글)
         */
        public Dev(int id, int type, String name) { this.id = id; this.type = type; this.name = name == null ? "" : name; }
    }

    /** 목록 한 줄: 고를 열쇠와 보일 이름. 장치가 없는 줄(무음)은 dev 가 null */
    public static final class Entry {
        public final String key, label;
        public final Dev dev;
        Entry(String key, String label, Dev dev) { this.key = key; this.label = label; this.dev = dev; }
    }

    /** 지금 쓸 것: 무음, 또는 장치(null = 내장 마이크가 목록에 없음, 안드로이드 기본). fallback = 고른 장치가 없어 내장으로 */
    public static final class Pick {
        public final boolean mute, fallback;
        public final Entry entry;
        Pick(boolean mute, boolean fallback, Entry entry) { this.mute = mute; this.fallback = fallback; this.entry = entry; }
        /**
         * 지금 쓸 장치.
         *
         * @return 장치, 무음이거나 내장 마이크가 목록에 없으면 null
         */
        public Dev dev() { return entry == null ? null : entry.dev; }
        /**
         * 블루투스라 통신 장치(SCO)를 잡아야 하나
         *
         * @return 블루투스 SCO·LE 헤드셋이면 참
         */
        public boolean bluetooth() { return entry != null && entry.dev != null && MicChoice.bluetooth(entry.dev.type); }
    }

    /** 사람이 고를 입력 장치인가 (전화 회선·내부 되먹임·튜너 등은 뺀다) */
    static boolean usable(int type) {
        switch (type) {
            case BUILTIN_MIC: case BLUETOOTH_SCO: case BLE_HEADSET: case WIRED_HEADSET: case USB_DEVICE: case USB_HEADSET:
            case USB_ACCESSORY: case LINE_ANALOG: case LINE_DIGITAL: case DOCK:
                return true;
            default: return false;
        }
    }

    /**
     * 그 종류가 블루투스 입력인지 본다.
     *
     * @param type {@code AudioDeviceInfo.TYPE_*}
     * @return SCO·LE 헤드셋이면 참
     */
    public static boolean bluetooth(int type) { return type == BLUETOOTH_SCO || type == BLE_HEADSET; }

    /**
     * 장치의 열쇠 (내장은 몇 개든 {@value #BUILTIN})
     *
     * @param d 장치
     * @return 설정 {@code micDevice} 에 저장하는 열쇠 ("종류:이름" 또는 내장)
     */
    public static String key(Dev d) { return d.type == BUILTIN_MIC ? BUILTIN : d.type + ":" + d.name; }

    /**
     * 열쇠의 보일 이름 (장치가 없어도: 고른 것이 빠졌을 때 부제)
     *
     * @param key 열쇠 (null·빈 글이면 내장)
     * @return 보일 이름 (지금 앱 언어)
     */
    public static String label(String key) {
        if (key == null || key.isEmpty() || key.equals(BUILTIN)) return Texts.get(R.string.mic_phone);
        if (key.equals(MUTE)) return Texts.get(R.string.mic_mute);
        int c = key.indexOf(':');
        int type;
        try { type = Integer.parseInt(c < 0 ? key : key.substring(0, c)); } catch (NumberFormatException e) { return key; }
        return label(type, c < 0 ? "" : key.substring(c + 1));
    }

    private static String label(int type, String name) {
        boolean opaque = name.isEmpty() || name.matches("[0-9]+");
        String tail = opaque ? "" : " · " + name;
        switch (type) {
            case BUILTIN_MIC: return Texts.get(R.string.mic_phone);
            case BLUETOOTH_SCO: return Texts.get(R.string.mic_bluetooth) + tail;
            case BLE_HEADSET: return Texts.get(R.string.mic_bluetooth_le) + tail;
            case WIRED_HEADSET: return Texts.get(R.string.mic_wired);
            case USB_DEVICE: case USB_HEADSET: case USB_ACCESSORY: return Texts.get(R.string.mic_usb) + tail;
            case LINE_ANALOG: case LINE_DIGITAL: return Texts.get(R.string.mic_line) + tail;
            case DOCK: return Texts.get(R.string.mic_dock);
            default: return opaque ? Texts.get(R.string.mic_other, type) : name;
        }
    }

    /**
     * 고를 목록: 내장 마이크가 먼저, 그다음 붙은 순서, 같은 열쇠는 한 번, 맨 끝 '무음'
     *
     * @param devs 지금 붙은 입력 장치들
     * @return 고를 목록
     */
    public static List<Entry> list(List<Dev> devs) {
        List<Entry> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Dev d : devs) if (d.type == BUILTIN_MIC && seen.add(BUILTIN)) out.add(new Entry(BUILTIN, label(BUILTIN), d));
        for (Dev d : devs) {
            if (!usable(d.type) || d.type == BUILTIN_MIC) continue;
            String k = key(d);
            if (seen.add(k)) out.add(new Entry(k, label(d.type, d.name), d));
        }
        out.add(new Entry(MUTE, label(MUTE), null));
        return out;
    }

    /**
     * 고른 열쇠(null·빈 글 = 기본 내장)로 지금 쓸 것. 고른 장치가 목록에 없으면 내장으로 대신한다
     *
     * @param choice 설정에 저장된 열쇠
     * @param list   {@link #list} 의 목록
     * @return 지금 쓸 것
     */
    public static Pick resolve(String choice, List<Entry> list) {
        if (MUTE.equals(choice)) return new Pick(true, false, find(list, MUTE));
        String want = choice == null || choice.isEmpty() ? BUILTIN : choice;
        Entry e = find(list, want);
        if (e != null) return new Pick(false, false, e);
        return new Pick(false, !want.equals(BUILTIN), find(list, BUILTIN));
    }

    /**
     * 로그·{@code debug mic} 의 장치 글: AudioRecord 가 실제로 붙은 장치({@code getRoutedDevice}), 아직 모르면 요청한 장치에 "(요청)",
     * 둘 다 없으면 "기본". 종류 숫자는 {@code AudioDeviceInfo.TYPE_*}.
     * 이어폰 이름에는 주인의 이름이 든다: 로그에 남는 글이라 두른다
     *
     * @param routed    AudioRecord 가 실제로 붙은 장치, 모르면 null
     * @param requested 요청한 장치, 없으면 null
     * @return 장치 글 (이름은 두른 것)
     */
    @NotShown("로그와 디버그 답")
    public static String routed(Dev routed, Dev requested) {
        if (routed != null) return routed.type + ":" + Masked.of(routed.name);
        if (requested != null) return requested.type + ":" + Masked.of(requested.name) + "(요청)";
        return "기본";
    }

    private static Entry find(List<Entry> list, String key) {
        for (Entry e : list) if (e.key.equals(key)) return e;
        return null;
    }
}
