package io.github.gjaku1031.pocketop.shellinput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 어느 입력 장치를 열지 (ADR-0037 결정 3): 바깥 키보드와 마우스만. 폰 몸체의 장치와, 목록에서 신원을 다 읽지 못한 장치는 열지 않는다.
 * 본보기는 실제 폰의 {@code dumpsys input} 에서 모양만 가져왔다: 장치 이름·주소·고유 ID 는 지어낸 값이다.
 */
class ExternalDevicesTest {
    /** 안드로이드 17 (S24 울트라)의 모양. KeyBitmask 줄은 삼성이 더한 것이다 */
    private static final String ANDROID_17 = """
            INPUT MANAGER (dumpsys input)

            Event Hub State:
              BuiltInKeyboardId: -2
              Devices:
                19: Lab Mouse
                  Classes: CURSOR | EXTERNAL
                  Path: /dev/input/event12
                  Enabled: true
                  Descriptor: 0123456789abcdef0123456789abcdef01234567
                  Location: 00:00:00:00:00:00
                  ControllerNumber: 0
                  UniqueId: 00:00:00:00:00:00
                  Identifier: bus=0x0005, vendor=0x1234, product=0x0001, version=0x0111, bluetoothAddress=00:00:00:00:00:00
                  KeyBitmask: 272 273 274 275 276 277 278\s
                  KeyLayoutFile:\s
                  KeyCharacterMapFile:\s
                  Overlay KeyCharacterMapFile:\s
                  LanguageTag:\s
                  LayoutType:\s
                  ConfigurationFile: <none>
                  VideoDevice: <none>
                  SysfsDevicePath: /sys/devices/virtual/misc/uhid/0005:1234:0001.0011
                  KeyState (pressed): <none>
                16: Lab Keyboard: Pro 2
                  Classes: KEYBOARD | ALPHAKEY | DPAD | JOYSTICK | EXTERNAL
                  Path: /dev/input/event13
                  Enabled: true
                  Descriptor: 89abcdef0123456789abcdef0123456789abcdef
                  Location: 00:00:00:00:00:00
                  ControllerNumber: 0
                  UniqueId: 00:00:00:00:00:00
                  Identifier: bus=0x0005, vendor=0x1234, product=0x0002, version=0x0111, bluetoothAddress=00:00:00:00:00:00
                  KeyBitmask:   1   2   3   4   5   6   7   8   9  10  11  12  13  14  15  16  17  18  19  20\s
                               41  42  43  44  45  46  47  48  49  50  51  52  53  54  55  56  57  58  59  60\s
                              125 126 127 128 129 130 131 132 133 134 135 136 137 138 139 140 142 143 144 150\s
                  KeyLayoutFile: /system/usr/keylayout/Generic.kl
                  KeyCharacterMapFile: /system/usr/keychars/Generic.kcm
                  Overlay KeyCharacterMapFile: com.android.inputdevices/com.android.inputdevices.InputDeviceReceiver/keyboard_layout_english_us
                  LanguageTag:\s
                  LayoutType:\s
                  ConfigurationFile: <none>
                  VideoDevice: <none>
                  SysfsDevicePath: /sys/devices/virtual/misc/uhid/0005:1234:0002.000C
                  KeyState (pressed): KEY_LEFTSHIFT, KEY_A
                  AbsState: ABS_VOLUME=0
                -1: Virtual
                  Classes: KEYBOARD | ALPHAKEY | DPAD | VIRTUAL
                  Path: <virtual>
                  Enabled: true
                  Descriptor: fedcba9876543210fedcba9876543210fedcba98
                  Location:\s
                  ControllerNumber: 0
                  UniqueId: <virtual>
                  Identifier: bus=0x0000, vendor=0x0000, product=0x0000, version=0x0000, bluetoothAddress=<not set>
                  KeyBitmask:\s
                  KeyLayoutFile: /system/usr/keylayout/Generic_internal.kl
                  KeyCharacterMapFile: /system/usr/keychars/Virtual.kcm
                  Overlay KeyCharacterMapFile:\s
                  ConfigurationFile: <none>
                  VideoDevice: <none>
                  SysfsDevicePath: <none>
                5: sec_touchpad
                  Classes: KEYBOARD | TOUCH | TOUCH_MT | TOUCHPAD
                  Path: /dev/input/event7
                  Enabled: false
                  Identifier: bus=0x0018, vendor=0x0000, product=0x0000, version=0x0000, bluetoothAddress=<not set>
                  KeyState (pressed): <none>
                  AbsState: ABS_MT_SLOT=0, ABS_MT_POSITION_X=0
                1: sec_e-pen
                  Classes: KEYBOARD | TOUCH | SWITCH | EXTERNAL_STYLUS
                  Path: /dev/input/event11
                  Enabled: true
                  Identifier: bus=0x0018, vendor=0x0000, product=0x0000, version=0x0000, bluetoothAddress=<not set>
                12: gpio-keys
                  Classes: KEYBOARD
                  Path: /dev/input/event0
                  Enabled: true
                  Location: gpio-keys/input0
                  Identifier: bus=0x0019, vendor=0x0001, product=0x0001, version=0x0100, bluetoothAddress=<not set>
                  KeyBitmask: 115\s
                  KeyState (pressed): <none>
                10: pmic_pwrkey
                  Classes: KEYBOARD
                  Path: /dev/input/event2
                  Enabled: true
                  Identifier: bus=0x0000, vendor=0x0000, product=0x0000, version=0x0000, bluetoothAddress=<not set>
              Unattached video devices:
                <none>

            Input Reader State (Nums of device: 10):
              Device 99: Not A Device
                  Classes: KEYBOARD | ALPHAKEY | EXTERNAL
                  Path: /dev/input/event3
                  Identifier: bus=0x0003, vendor=0x0000, product=0x0000, version=0x0000
                99: Not A Device Either
                  Classes: KEYBOARD | ALPHAKEY | EXTERNAL
                  Path: /dev/input/event4
                  Identifier: bus=0x0003, vendor=0x0000, product=0x0000, version=0x0000
            """;

    private static final Set<String> ALL = Set.of("event0", "event1", "event2", "event3", "event4", "event5", "event6", "event7", "event8", "event9",
            "event10", "event11", "event12", "event13", "event14");

    private static String list(String... devices) {
        return "Event Hub State:\n  BuiltInKeyboardId: -2\n  Devices:\n" + String.join("", devices) + "  Unattached video devices:\n    <none>\n";
    }

    private static String device(String name, String classes, String path, String identifier) {
        return "    7: " + name + "\n" + (classes == null ? "" : "      Classes: " + classes + "\n") + (path == null ? "" : "      Path: " + path + "\n")
                + "      Enabled: true\n" + (identifier == null ? "" : "      Identifier: " + identifier + "\n");
    }

    private static List<String> nodes(List<ExternalDevices.Identity> ids) {
        List<String> out = new ArrayList<>();
        for (ExternalDevices.Identity id : ids) out.add(id.node());
        return out;
    }

    private static boolean wanted(String classes, String bus) {
        ExternalDevices.Scan scan = ExternalDevices.scan(list(device("Some Device", classes, "/dev/input/event5", "bus=0x" + bus + ", vendor=0x0001")), ALL);
        assertTrue(scan.readable());
        return !scan.wanted().isEmpty();
    }

    @Test void 실제_목록에서_바깥_키보드와_마우스만_고른다() {
        ExternalDevices.Scan scan = ExternalDevices.scan(ANDROID_17, ALL);
        assertTrue(scan.readable());
        assertEquals(List.of("event12", "event13"), nodes(scan.wanted()));
        ExternalDevices.Identity mouse = scan.wanted().get(0), keyboard = scan.wanted().get(1);
        assertEquals(new ExternalDevices.Identity("event12", ExternalDevices.BUS_BLUETOOTH, "Lab Mouse", false, true, true, "0123456789abcdef0123456789abcdef01234567"), mouse);
        assertEquals(InputWire.MOUSE, mouse.kind());
        assertEquals("Lab Keyboard: Pro 2", keyboard.name(), "이름에 쌍점이 있어도");
        assertTrue(keyboard.keyboard() && !keyboard.mouse());
        assertEquals(InputWire.KEYBOARD, keyboard.kind());
        assertEquals("89abcdef0123456789abcdef0123456789abcdef", keyboard.descriptor());
    }

    @Test void 이름표_줄이_없거나_모양이_다르면_빈_글로_두고_장치는_그대로_연다() {
        String good = device("Lab Keyboard", "KEYBOARD | ALPHAKEY | EXTERNAL", "/dev/input/event5", "bus=0x0003, vendor=0x0001");
        assertEquals("", ExternalDevices.scan(list(good), ALL).wanted().get(0).descriptor(), "줄이 없음");
        assertEquals("", ExternalDevices.scan(list(good + "      Descriptor: <none>\n"), ALL).wanted().get(0).descriptor(), "16진수가 아님");
        assertEquals("", ExternalDevices.scan(list(good + "      Descriptor: " + "a".repeat(InputWire.MAX_DESCRIPTOR + 1) + "\n"), ALL).wanted().get(0).descriptor());
        assertEquals("00ff00ff", ExternalDevices.scan(list(good + "      Descriptor: 00ff00ff\n"), ALL).wanted().get(0).descriptor());
        assertEquals(0, ExternalDevices.scan(list(good + "      Descriptor: 00ff00ff\n      Descriptor: 11ff00ff\n"), ALL).wanted().size(), "한 장치에 이름표가 둘");
    }

    @Test void 목록의_장치를_모두_읽되_경로가_없는_것은_뺀다() {
        assertEquals(List.of("event12", "event13", "event7", "event11", "event0", "event2"), nodes(ExternalDevices.parse(ANDROID_17)),
                "가상 장치와, 장치 목록이 끝난 뒤의 글은 읽지 않는다");
    }

    @Test void 폰_몸체의_장치는_무엇이든_열지_않는다() {
        for (ExternalDevices.Identity id : ExternalDevices.parse(ANDROID_17)) {
            if (!id.node().equals("event12") && !id.node().equals("event13")) assertFalse(id.wanted(), id.name());
        }
        assertFalse(wanted("KEYBOARD | ALPHAKEY | EXTERNAL", "0019"), "글자판을 다 가졌어도 폰 안의 버스면 열지 않는다");
        assertFalse(wanted("KEYBOARD | ALPHAKEY | EXTERNAL", "0018"));
        assertFalse(wanted("KEYBOARD | ALPHAKEY | CURSOR | EXTERNAL", "0006"), "uinput 으로 만든 가상 장치 (BUS_VIRTUAL)");
        assertFalse(wanted("KEYBOARD | ALPHAKEY", "0003"), "USB 버스라도 안드로이드가 바깥 장치로 보지 않으면 열지 않는다");
        assertFalse(wanted("KEYBOARD | ALPHAKEY | EXTERNAL_STYLUS", "0005"), "EXTERNAL_STYLUS 는 EXTERNAL 이 아니다");
    }

    @Test void 바깥_장치라도_키보드나_마우스가_아니면_열지_않는다() {
        assertTrue(wanted("KEYBOARD | ALPHAKEY | EXTERNAL", "0003"));
        assertTrue(wanted("CURSOR | EXTERNAL", "0005"));
        assertTrue(wanted("KEYBOARD|ALPHAKEY|CURSOR|EXTERNAL", "0003"), "터치패드 달린 키보드");
        assertFalse(wanted("KEYBOARD | EXTERNAL", "0003"), "볼륨·미디어 키만 있는 장치: 폰으로 간다");
        assertFalse(wanted("KEYBOARD | GAMEPAD | JOYSTICK | EXTERNAL", "0005"), "게임패드");
        assertFalse(wanted("TOUCH | TOUCH_MT | EXTERNAL", "0003"), "바깥 터치 화면");
        assertFalse(wanted("0x0", "0003"));
    }

    @Test void 안드로이드_11_은_종류를_16진수로_찍는다() {
        assertTrue(wanted("0x80000003", "0003"), "KEYBOARD | ALPHAKEY | EXTERNAL");
        assertTrue(wanted("0x80000008", "0005"), "CURSOR | EXTERNAL");
        assertFalse(wanted("0x00000003", "0003"), "EXTERNAL 이 없다");
        assertFalse(wanted("0x80000001", "0003"), "글자판이 없다");
    }

    @Test void 목록의_모양이_다르면_아무_장치도_열지_않는다() {
        assertFalse(ExternalDevices.scan(null, ALL).readable(), "dumpsys 를 돌리지 못함");
        assertFalse(ExternalDevices.scan("", ALL).readable());
        assertFalse(ExternalDevices.scan("Can't find service: input\n", ALL).readable());
        ExternalDevices.Scan noDevices = ExternalDevices.scan("Event Hub State:\n  BuiltInKeyboardId: -2\n"
                + device("Lab Keyboard", "KEYBOARD | ALPHAKEY | EXTERNAL", "/dev/input/event5", "bus=0x0003"), ALL);
        assertFalse(noDevices.readable(), "Devices: 머리가 없다");
        assertTrue(noDevices.wanted().isEmpty());
        assertNull(ExternalDevices.parse(ANDROID_17.replace("Event Hub State:", "EventHub:")));
        assertTrue(ExternalDevices.scan(list(), ALL).readable(), "장치가 없는 것은 읽은 것이다");
    }

    @Test void 줄이_모자라거나_겹친_장치는_열지_않는다() {
        String good = device("Lab Keyboard", "KEYBOARD | ALPHAKEY | EXTERNAL", "/dev/input/event5", "bus=0x0003, vendor=0x0001");
        assertEquals(1, ExternalDevices.scan(list(good), ALL).wanted().size());
        assertEquals(0, ExternalDevices.scan(list(device("K", null, "/dev/input/event5", "bus=0x0003")), ALL).wanted().size(), "Classes 없음");
        assertEquals(0, ExternalDevices.scan(list(device("K", "KEYBOARD | ALPHAKEY | EXTERNAL", null, "bus=0x0003")), ALL).wanted().size(), "Path 없음");
        assertEquals(0, ExternalDevices.scan(list(device("K", "KEYBOARD | ALPHAKEY | EXTERNAL", "/dev/input/event5", null)), ALL).wanted().size(), "Identifier 없음");
        assertEquals(0, ExternalDevices.scan(list(device("K", "KEYBOARD | ALPHAKEY | EXTERNAL", "/dev/input/event5", "vendor=0x0003")), ALL).wanted().size(), "bus 없음");
        assertEquals(0, ExternalDevices.scan(list(device("K", "KEYBOARD | ALPHAKEY | EXTERNAL", "/dev/input/event5 (deleted)", "bus=0x0003")), ALL).wanted().size());
        assertEquals(0, ExternalDevices.scan(list(device("K", "KEYBOARD | ALPHAKEY | EXTERNAL", "/dev/hidraw0", "bus=0x0003")), ALL).wanted().size());
        assertEquals(0, ExternalDevices.scan(list(good + "      Path: /dev/input/event6\n"), ALL).wanted().size(), "한 장치에 경로가 둘");
        assertEquals(0, ExternalDevices.scan(list(good, good), ALL).wanted().size(), "두 장치가 같은 경로");
        assertEquals(List.of("event6"), nodes(ExternalDevices.scan(list(good, good, good.replace("event5", "event6")), ALL).wanted()), "나머지는 그대로");
    }

    @Test void 지금_없는_노드는_열지_않는다() {
        assertEquals(List.of("event12"), nodes(ExternalDevices.scan(ANDROID_17, Set.of("event0", "event12")).wanted()));
        assertTrue(ExternalDevices.scan(ANDROID_17, Set.of()).wanted().isEmpty());
    }

    @Test void 출력에서_장치_목록만_읽고_그_뒤는_읽지_않는다() throws IOException {
        BufferedReader in = new BufferedReader(new StringReader(ANDROID_17 + "RecentQueue: length=1\n  KeyEvent(keyCode=A)\n"));
        String section = ExternalDevices.section(in);
        assertTrue(section.startsWith("Event Hub State:\n  BuiltInKeyboardId: -2\n"));
        assertTrue(section.endsWith("  Unattached video devices:\n    <none>\n\n"), "다음 머리 줄에서 멈춘다");
        assertEquals("  Device 99: Not A Device", in.readLine(), "멈춘 줄의 다음부터는 읽지 않았다");
        assertEquals(ExternalDevices.parse(ANDROID_17), ExternalDevices.parse(section));
        assertNull(ExternalDevices.section(new BufferedReader(new StringReader("Can't find service: input\n"))));
    }

    @Test void 내장_키보드라고_적힌_이름에서_꼬리를_뗀다() {
        String text = list("    3: Some Keys (aka device 0 - built-in keyboard)\n      Classes: KEYBOARD | ALPHAKEY\n      Path: /dev/input/event5\n"
                + "      Identifier: bus=0x0019, vendor=0x0001\n");
        assertEquals("Some Keys", ExternalDevices.parse(text).get(0).name());
    }
}
