package io.github.gjaku1031.pocketop.shellinput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.BitSet;

/** 어느 입력 장치를 열지 (ADR-0035 결정 3): 바깥 키보드와 마우스만, 폰 몸체의 장치는 무엇이든 열지 않는다 */
class ExternalDevicesTest {
    /** 실제 장치의 sysfs 글 (64비트 커널) */
    private static final String KEYBOARD_KEYS = "1000000000007 ff9f207ac14057ff febeffdfffefffff fffffffffffffffe";
    private static final String MOUSE_KEYS = "1f0000 0 0 0 0", MOUSE_REL = "103";
    /** 전원·볼륨 키 (KEY_VOLUMEDOWN 114, KEY_VOLUMEUP 115, KEY_POWER 116) */
    private static final String BODY_KEYS = "1c000000000000 0";

    private static ExternalDevices.Identity id(String bus, String keys, String rel) {
        return ExternalDevices.identity("event5", bus + "\n", "Some Device\n", keys + "\n", rel + "\n");
    }

    @Test void 바깥_키보드와_마우스는_연다() {
        ExternalDevices.Identity usb = id("0003", KEYBOARD_KEYS, "0");
        assertTrue(usb.wanted() && usb.keyboard() && !usb.mouse());
        assertEquals("Some Device", usb.name());
        assertEquals(InputWire.KEYBOARD, usb.kind());
        ExternalDevices.Identity bt = id("0005", MOUSE_KEYS, MOUSE_REL);
        assertTrue(bt.wanted() && bt.mouse() && !bt.keyboard());
        assertEquals(InputWire.MOUSE, bt.kind());
        ExternalDevices.Identity both = id("0005", "1f0000 0 0 0 " + "fffffffffffffffe", MOUSE_REL);
        assertEquals(InputWire.KEYBOARD | InputWire.MOUSE, both.kind(), "터치패드 달린 키보드");
    }

    @Test void 폰_몸체의_장치는_무엇이든_열지_않는다() {
        assertFalse(id("0019", BODY_KEYS, "0").wanted(), "전원·볼륨 (BUS_HOST)");
        assertFalse(id("0018", "0", "0").wanted(), "터치 (BUS_I2C)");
        assertFalse(id("0000", "0", "0").wanted(), "센서");
        assertFalse(id("0019", KEYBOARD_KEYS, "0").wanted(), "글자판을 다 가졌어도 폰 안의 버스면 열지 않는다");
        assertFalse(id("0006", KEYBOARD_KEYS, MOUSE_REL).wanted(), "uinput 으로 만든 가상 장치 (BUS_VIRTUAL)");
    }

    @Test void 바깥_장치라도_키보드나_마우스가_아니면_열지_않는다() {
        assertFalse(id("0003", BODY_KEYS, "0").wanted(), "볼륨 키만 있는 USB 헤드셋");
        assertFalse(id("0005", "0", "0").wanted());
        assertFalse(id("0003", "0", MOUSE_REL).wanted(), "버튼 없는 이동 축");
        assertFalse(id("0003", "30000 0 0 0 0 0", "0").wanted(), "게임패드의 버튼");
    }

    @Test void 버스를_읽지_못하면_모르는_장치다() {
        assertNull(id("", KEYBOARD_KEYS, "0"));
        assertNull(id("usb", KEYBOARD_KEYS, "0"));
    }

    @Test void 비트_낱말은_높은_자리부터다() {
        BitSet wide = ExternalDevices.caps("1 0 8000000000000001", 64);
        assertTrue(wide.get(0) && wide.get(63) && wide.get(128));
        assertEquals(3, wide.cardinality());
        BitSet narrow = ExternalDevices.caps("1 0 80000001", 32);
        assertTrue(narrow.get(0) && narrow.get(31) && narrow.get(64));
        assertEquals(3, narrow.cardinality());
        assertTrue(ExternalDevices.caps("", 64).isEmpty());
        assertTrue(ExternalDevices.caps("0\n", 64).isEmpty());
    }

    private static void device(File sys, String node, String bus, String name, String keys, String rel) throws IOException {
        File dev = new File(sys, node + "/device");
        Files.createDirectories(new File(dev, "id").toPath());
        Files.createDirectories(new File(dev, "capabilities").toPath());
        if (bus != null) Files.write(new File(dev, "id/bustype").toPath(), (bus + "\n").getBytes(StandardCharsets.UTF_8));
        Files.write(new File(dev, "name").toPath(), (name + "\n").getBytes(StandardCharsets.UTF_8));
        Files.write(new File(dev, "capabilities/key").toPath(), (keys + "\n").getBytes(StandardCharsets.UTF_8));
        Files.write(new File(dev, "capabilities/rel").toPath(), (rel + "\n").getBytes(StandardCharsets.UTF_8));
    }

    @Test void 훑으면_바깥_장치만_나오고_못_읽은_장치를_센다(@TempDir File sys) throws IOException {
        device(sys, "event0", "0019", "gpio_keys", BODY_KEYS, "0");
        device(sys, "event3", "0018", "sec_touchscreen", "0", "0");
        device(sys, "event7", "0003", "Lab Keyboard", KEYBOARD_KEYS, "0");
        device(sys, "event8", "0005", "Lab Mouse", MOUSE_KEYS, MOUSE_REL);
        device(sys, "event9", null, "Hidden", KEYBOARD_KEYS, "0");
        Files.createDirectories(new File(sys, "event10").toPath());
        Files.createDirectories(new File(sys, "mouse0/device").toPath());
        Files.createDirectories(new File(sys, "input5").toPath());
        ExternalDevices.Scan scan = ExternalDevices.scan(sys);
        assertEquals(2, scan.wanted().size());
        assertEquals("event7", scan.wanted().get(0).node());
        assertEquals("Lab Keyboard", scan.wanted().get(0).name());
        assertEquals("event8", scan.wanted().get(1).node());
        assertEquals(2, scan.unreadable(), "event9 와 event10: 신원을 모르면 열지 않는다");
    }

    @Test void 폴더가_없으면_아무것도_없다() {
        ExternalDevices.Scan scan = ExternalDevices.scan(new File("/nonexistent/input"));
        assertTrue(scan.wanted().isEmpty());
        assertEquals(0, scan.unreadable());
    }
}
