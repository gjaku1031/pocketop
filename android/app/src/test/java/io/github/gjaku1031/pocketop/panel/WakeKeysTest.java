package io.github.gjaku1031.pocketop.panel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

/** 입력 사건에서 "켜라" 를 찾는 잣대와 읽을 장치 고르기 */
class WakeKeysTest {
    private final WakeKeys keys = new WakeKeys();

    private PanelGuard.Why touch(int v, long at) { return keys.on(WakeKeys.EV_KEY, WakeKeys.BTN_TOUCH, v, at, true); }
    private PanelGuard.Why key(int code, int v) { return keys.on(WakeKeys.EV_KEY, code, v, 10, false); }

    @Test void 두_번_두드림() {
        keys.arm(0);
        assertNull(touch(1, 1_000));
        assertNull(touch(0, 1_080));
        assertNull(touch(1, 1_250));
        assertEquals(PanelGuard.Why.DOUBLE_TAP, touch(0, 1_330));
    }

    @Test void 느리거나_길거나_끈_직후면_세지_않는다() {
        keys.arm(0);
        touch(1, 100);
        assertNull(touch(0, 200), "끄려고 누른 손가락");
        touch(1, 1_000);
        touch(0, 1_050);
        touch(1, 2_000);
        assertNull(touch(0, 2_050), "사이가 길다");
        touch(1, 2_100);
        assertNull(touch(0, 3_000), "길게 눌렀다");
        touch(1, 3_100);
        assertNull(touch(0, 3_150), "길게 누른 것은 첫 두드림이 아니다");
    }

    @Test void 손가락_번호만_내는_터치도_센다() {
        keys.arm(0);
        PanelGuard.Why last = null;
        int[] ids = {5, -1, 6, -1};
        for (int i = 0; i < ids.length; i++) last = keys.on(WakeKeys.EV_ABS, WakeKeys.ABS_MT_TRACKING_ID, ids[i], 1_000 + 80L * i, true);
        assertEquals(PanelGuard.Why.DOUBLE_TAP, last);
    }

    @Test void 볼륨은_둘이_같이_눌려야() {
        assertNull(key(WakeKeys.KEY_VOLUMEUP, 1));
        assertNull(key(WakeKeys.KEY_VOLUMEUP, 0));
        assertNull(key(WakeKeys.KEY_VOLUMEDOWN, 1));
        assertEquals(PanelGuard.Why.VOLUME_BOTH, key(WakeKeys.KEY_VOLUMEUP, 1));
    }

    @Test void 전원과_깨우기_키는_눌리는_순간_바로() {
        assertEquals(PanelGuard.Why.POWER_KEY, key(WakeKeys.KEY_POWER, 1));
        assertNull(key(WakeKeys.KEY_POWER, 0));
        assertEquals(PanelGuard.Why.WAKE_KEY, key(WakeKeys.KEY_WAKEUP, 1));
        assertEquals(PanelGuard.Why.WAKE_KEY, keys.on(WakeKeys.EV_KEY, WakeKeys.KEY_POWER, 1, 10, true), "터치 칩이 내는 전원 키");
        assertNull(keys.on(WakeKeys.EV_KEY, WakeKeys.BTN_TOUCH, 1, 10, false), "마우스 버튼은 두드림이 아니다");
    }

    private static final String GETEVENT = String.join("\n",
            "add device 1: /dev/input/event3",
            "  bus:      0018",
            "  vendor    0000",
            "  name:     \"touchscreen\"",
            "  events:",
            "    KEY (0001): 008f  014a ",
            "    ABS (0003): 0000  : value 0, min 0, max 1439, fuzz 0, flat 0, resolution 0",
            "                0035  : value 0, min 0, max 1439, fuzz 0, flat 0, resolution 0",
            "                0039  : value 0, min 0, max 65535, fuzz 0, flat 0, resolution 0",
            "  input props:",
            "    INPUT_PROP_DIRECT",
            "add device 2: /dev/input/event0",
            "  bus:      0019",
            "  events:",
            "    KEY (0001): 0072  0074* ",
            "  input props:",
            "    <none>",
            "add device 3: /dev/input/event7",
            "  bus:      0003",
            "  name:     \"example monitor touch\"",
            "  events:",
            "    KEY (0001): 014a ",
            "    ABS (0003): 0039  : value 0, min 0, max 9",
            "  input props:",
            "    INPUT_PROP_DIRECT",
            "add device 4: /dev/input/event8",
            "  bus:      0003",
            "  events:",
            "    KEY (0001): 0001  0002  0003  0004  0005  0006  0007  0008 ",
            "                0066  0067  0073  0077 ",
            "    REL (0002): 0000  0001 ",
            "could not get driver version for /dev/input/mouse0, Not a typewriter");

    @Test void 폰의_터치와_버튼_장치만_고른다() {
        assertEquals(List.of(
                new WakeDevices.Device("/dev/input/event3", true, false),
                new WakeDevices.Device("/dev/input/event0", false, true),
                new WakeDevices.Device("/dev/input/event8", false, true)), WakeDevices.pick(GETEVENT));
        assertEquals(List.of(), WakeDevices.pick(""));
    }

    private static final String DUMP = String.join("\n",
            "Display 4630946650788219010",
            "    connectionType=Internal",
            "    powerMode=ON",
            "Display 4621520188814754049",
            "    connectionType=External",
            "    powerMode=ON");

    @Test void 패널의_전원은_내장_화면_것만_읽는다() {
        assertEquals(PanelDump.Mode.ON, PanelDump.internal(DUMP));
        assertEquals(PanelDump.Mode.OFF, PanelDump.internal(DUMP.replaceFirst("powerMode=ON", "powerMode=OFF")));
        assertNull(PanelDump.internal(DUMP.substring(DUMP.indexOf("Display 46215"))), "모니터뿐");
        assertNull(PanelDump.internal(DUMP.replaceFirst("powerMode=ON", "x")), "줄이 없는 판");
        assertNull(PanelDump.internal(""));
        assertEquals(PanelDump.Mode.OFF, PanelDump.internal("Display 11 (internal, primary, \"Built-in\")\n   powerMode=OFF\nDisplay 12 (external, \"x\")\n   powerMode=ON"));
        assertEquals(PanelDump.Mode.ON, PanelDump.internal("Display 11\nconnectionType=Internal\npowerMode=OFF\n" + DUMP), "접는 폰의 안 쓰는 패널");
    }
}
