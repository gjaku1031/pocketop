package io.github.gjaku1031.pocketop.shellinput;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/**
 * 어느 입력 장치를 열지 (ADR-0035 결정 3): <b>바깥(USB·블루투스) 키보드와 마우스만.</b>
 * 폰 몸체의 장치(전원·볼륨·터치·펜·센서)는 버스가 달라 이름이 무엇이든 열지 않는다: 독점한 채 멈춰도 전원·볼륨·터치로 폰을 쓸 수 있다.
 * <p>
 * 무엇인지는 장치를 열지 않고 sysfs({@code /sys/class/input/eventN/device})에서 읽는다. 읽지 못하는 장치는 모르는 것으로 두고 열지 않는다
 * (S24 울트라에서 폰 몸체 장치의 sysfs 는 셸에 막혀 있다). 안드로이드 클래스를 쓰지 않는다.
 */
final class ExternalDevices {
    /** linux/input.h 의 버스 번호 */
    static final int BUS_USB = 0x03, BUS_BLUETOOTH = 0x05;
    /** linux/input-event-codes.h: 글자판이 있는지 볼 키 셋과 마우스 왼쪽 버튼, 이동 축 */
    private static final int KEY_ENTER = 28, KEY_A = 30, KEY_Z = 44, BTN_LEFT = 0x110, REL_X = 0, REL_Y = 1;

    private ExternalDevices() { }

    /** 장치 하나의 신원. node 는 {@code event12} 같은 이름이다 */
    record Identity(String node, int bus, String name, boolean keyboard, boolean mouse) {
        /** 열 것인가: 바깥 버스의 키보드나 마우스 */
        boolean wanted() { return (bus == BUS_USB || bus == BUS_BLUETOOTH) && (keyboard || mouse); }
        int kind() { return (keyboard ? InputWire.KEYBOARD : 0) | (mouse ? InputWire.MOUSE : 0); }
    }

    /** sysfs 의 글 넷으로 신원을 만든다. 버스가 16진수가 아니면 null */
    static Identity identity(String node, String bustype, String name, String keyCaps, String relCaps) {
        int bus;
        try { bus = Integer.parseInt(bustype.trim(), 16); } catch (NumberFormatException e) { return null; }
        BitSet keys = caps(keyCaps), rels = caps(relCaps);
        boolean keyboard = keys.get(KEY_A) && keys.get(KEY_Z) && keys.get(KEY_ENTER);
        boolean mouse = rels.get(REL_X) && rels.get(REL_Y) && keys.get(BTN_LEFT);
        return new Identity(node, bus, name.trim(), keyboard, mouse);
    }

    /**
     * sysfs 의 capabilities 글 (공백으로 나뉜 16진수 낱말, 높은 자리부터, 낱말 하나가 long 하나)을 비트로.
     * 낱말의 너비는 읽는 프로세스의 long 이다 (커널이 32비트 프로세스에는 32비트 낱말로 찍어 준다)
     */
    static BitSet caps(String text) { return caps(text, LONG_BITS); }

    static BitSet caps(String text, int wordBits) {
        BitSet out = new BitSet();
        String[] words = text.trim().split("\\s+");
        for (int w = 0; w < words.length; w++) {
            long v;
            try { v = Long.parseUnsignedLong(words[words.length - 1 - w], 16); } catch (NumberFormatException e) { continue; }
            for (int bit = 0; bit < wordBits; bit++) if ((v >>> bit & 1) != 0) out.set(w * wordBits + bit);
        }
        return out;
    }

    /** 이 프로세스의 long 너비. 커널이 장치 사건의 시각 칸과 sysfs 의 비트 낱말을 이 너비로 준다 (aarch64·x86_64·amd64 는 64) */
    static final int LONG_BITS = System.getProperty("os.arch", "").contains("64") ? 64 : 32;

    /** 열 장치들과 신원을 읽지 못한 장치 수 */
    record Scan(List<Identity> wanted, int unreadable) { }

    /** {@code /sys/class/input} 아래의 event* 를 훑는다. sys 는 시험이 임시 폴더로 바꾼다 */
    static Scan scan(File sys) {
        List<Identity> wanted = new ArrayList<>();
        int unreadable = 0;
        String[] names = sys.list();
        if (names == null) return new Scan(wanted, 0);
        java.util.Arrays.sort(names);
        for (String node : names) {
            if (!node.startsWith("event")) continue;
            File dev = new File(sys, node + "/device");
            try {
                Identity id = identity(node, read(dev, "id/bustype"), read(dev, "name"), read(dev, "capabilities/key"), read(dev, "capabilities/rel"));
                if (id == null) unreadable++;
                else if (id.wanted()) wanted.add(id);
            } catch (IOException | RuntimeException e) {
                unreadable++;
            }
        }
        return new Scan(wanted, unreadable);
    }

    private static String read(File dir, String name) throws IOException {
        return new String(Files.readAllBytes(new File(dir, name).toPath()), StandardCharsets.UTF_8);
    }
}
