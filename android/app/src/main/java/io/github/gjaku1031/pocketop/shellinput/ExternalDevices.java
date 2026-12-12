package io.github.gjaku1031.pocketop.shellinput;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 어느 입력 장치를 열지 (ADR-0037 결정 3): <b>바깥(USB·블루투스) 키보드와 마우스만.</b>
 * 폰 몸체의 장치(전원·볼륨·터치·펜·센서)는 이름이 무엇이든 열지 않는다: 독점한 채 멈춰도 전원·볼륨·터치로 폰을 쓸 수 있다.
 * <p>
 * 무엇인지는 장치를 열지 않고 {@code dumpsys input} 의 장치 목록(Event Hub State)에서 읽는다: 안드로이드가 장치마다 적어 둔
 * 경로·종류(Classes)·버스다. sysfs({@code /sys/class/input/eventN/device})는 쓰지 못한다: 블루투스 장치의 것은 셸에 막혀 있다
 * (S24 울트라 안드로이드 17 에서 확인, 12-12). <b>이 글은 정해진 형식이 아니다.</b> 그래서 모양이 조금이라도 다르면 모르는 것으로 둔다:
 * 머리를 못 찾으면 아무 장치도 열지 않고, 장치 하나의 줄이 모자라면 그 장치를 열지 않는다. 열지 않은 장치는 지금처럼 안드로이드로 간다.
 * 안드로이드 클래스를 쓰지 않는다.
 */
final class ExternalDevices {
    /** linux/input.h 의 버스 번호 */
    static final int BUS_USB = 0x03, BUS_BLUETOOTH = 0x05;
    /** 안드로이드 11 은 종류를 16진수로 찍는다 (EventHub.h 의 INPUT_DEVICE_CLASS_*). 12 부터는 이름 */
    private static final long CLASS_ALPHAKEY = 0x2, CLASS_CURSOR = 0x8, CLASS_EXTERNAL = 0x80000000L;
    private static final Pattern DEVICE = Pattern.compile("^(\\s+)-?\\d+: (.*)$");
    private static final Pattern FIELD = Pattern.compile("^(\\s+)([A-Za-z][A-Za-z ()]*): ?(.*)$");
    private static final Pattern NODE = Pattern.compile("/dev/input/(event\\d+)");
    private static final Pattern BUS = Pattern.compile("\\bbus=0x([0-9a-fA-F]{1,8})\\b");
    private static final Pattern DESCRIPTOR = Pattern.compile("[0-9a-f]{8," + InputWire.MAX_DESCRIPTOR + "}");
    private static final int MAX_SECTION = 1 << 20;
    private static final String BUILT_IN_SUFFIX = " (aka device 0 - built-in keyboard)";

    private ExternalDevices() { }

    /**
     * 장치 하나의 신원. node 는 {@code event12} 같은 이름이다.
     * keyboard 는 글자판이 있다는 뜻(ALPHAKEY), mouse 는 이동 축과 버튼이 있다는 뜻(CURSOR), external 은 안드로이드가 바깥 장치로 본다는 뜻이다.
     * descriptor 는 안드로이드가 그 장치에 붙인 이름표다 ({@code InputDevice.getDescriptor} 와 같은 값, 앱이 그 장치의 키보드 배열을 찾는다).
     * 그 줄이 없거나 모양이 다르면 빈 글이고, 장치는 그대로 연다
     */
    record Identity(String node, int bus, String name, boolean keyboard, boolean mouse, boolean external, String descriptor) {
        /** 열 것인가: 바깥 버스에 있고 안드로이드도 바깥 장치로 보는 키보드나 마우스 */
        boolean wanted() { return (bus == BUS_USB || bus == BUS_BLUETOOTH) && external && (keyboard || mouse); }
        int kind() { return (keyboard ? InputWire.KEYBOARD : 0) | (mouse ? InputWire.MOUSE : 0); }
    }

    /** 열 장치들. readable 이 false 면 장치 목록을 읽지 못한 것이다 (아무것도 열지 않는다) */
    record Scan(List<Identity> wanted, boolean readable) { }

    /** {@code dumpsys input} 의 글과 지금 {@code /dev/input} 에 있는 노드로 열 장치를 고른다. 글이 없거나 모양이 다르면 아무것도 없다 */
    static Scan scan(String dump, Set<String> present) {
        List<Identity> all = dump == null ? null : parse(dump);
        if (all == null) return new Scan(List.of(), false);
        List<Identity> wanted = new ArrayList<>();
        for (Identity id : all) if (id.wanted() && present.contains(id.node())) wanted.add(id);
        return new Scan(wanted, true);
    }

    /**
     * 장치 목록에서 {@code /dev/input/eventN} 을 가진 장치들. 머리({@code Event Hub State:}·{@code Devices:})가 없으면 null.
     * 경로·종류·버스 가운데 하나라도 못 읽은 장치와, 같은 경로가 두 번 나온 장치는 뺀다
     * <pre>
     * Event Hub State:
     *   BuiltInKeyboardId: -2
     *   Devices:
     *     16: Some Keyboard
     *       Classes: KEYBOARD | ALPHAKEY | DPAD | EXTERNAL
     *       Path: /dev/input/event13
     *       Descriptor: 0123456789abcdef0123456789abcdef01234567
     *       Identifier: bus=0x0005, vendor=0x1234, product=0x5678, version=0x0111, bluetoothAddress=…
     *       …
     *   Unattached video devices:
     * </pre>
     */
    static List<Identity> parse(String text) {
        String[] lines = text.split("\n");
        int at = 0;
        while (at < lines.length && !lines[at].trim().equals("Event Hub State:")) at++;
        if (at == lines.length) return null;
        boolean inDevices = false;
        Map<String, Identity> byNode = new LinkedHashMap<>();
        Set<String> twice = new HashSet<>();
        Block block = null;
        for (at++; at <= lines.length; at++) {
            String line = at < lines.length ? lines[at] : "end";
            boolean sectionEnd = !line.isEmpty() && !Character.isWhitespace(line.charAt(0));
            Matcher device = DEVICE.matcher(line);
            // 장치 하나는 다음 장치의 머리, 덜 들여 쓴 줄, 목록의 끝에서 끝난다
            boolean blockEnd = block != null && (sectionEnd || device.matches() && device.group(1).length() <= block.indent
                    || !line.trim().isEmpty() && indent(line) < block.indent);
            if (blockEnd) {
                Identity id = block.identity();
                if (id != null && byNode.put(id.node(), id) != null) twice.add(id.node());
                block = null;
            }
            if (sectionEnd) break;
            if (!inDevices) {
                inDevices = line.trim().equals("Devices:");
                continue;
            }
            if (block == null) {
                if (device.matches()) block = new Block(device.group(1).length(), device.group(2));
                continue;
            }
            Matcher field = FIELD.matcher(line);
            if (field.matches() && field.group(1).length() > block.indent) block.field(field.group(2), field.group(3));
        }
        if (!inDevices) return null;
        byNode.keySet().removeAll(twice);
        return new ArrayList<>(byNode.values());
    }

    /**
     * {@code dumpsys input} 의 출력에서 장치 목록 부분만 읽는다: 그 앞은 버리고, 목록이 끝나면 더 읽지 않는다
     * (뒤에는 최근에 누른 키의 기록이 있다. 읽을 까닭이 없다). 머리가 없으면 null
     */
    static String section(BufferedReader in) throws IOException {
        StringBuilder out = new StringBuilder();
        boolean inside = false;
        String line;
        while ((line = in.readLine()) != null && out.length() < MAX_SECTION) {
            if (!inside) {
                inside = line.trim().equals("Event Hub State:");
                if (!inside) continue;
            } else if (!line.isEmpty() && !Character.isWhitespace(line.charAt(0))) {
                break;
            }
            out.append(line).append('\n');
        }
        return inside ? out.toString() : null;
    }

    private static int indent(String line) {
        int n = 0;
        while (n < line.length() && line.charAt(n) == ' ') n++;
        return n;
    }

    /** 읽는 중인 장치 하나 */
    private static final class Block {
        final int indent;
        final String name;
        String classes, path, identifier, descriptor;
        /** 같은 줄이 두 번 나오면 무엇이 맞는지 모른다 */
        boolean broken;

        Block(int indent, String name) {
            this.indent = indent;
            this.name = name.endsWith(BUILT_IN_SUFFIX) ? name.substring(0, name.length() - BUILT_IN_SUFFIX.length()) : name;
        }

        void field(String key, String value) {
            switch (key) {
                case "Classes": broken |= classes != null; classes = value.trim(); break;
                case "Path": broken |= path != null; path = value.trim(); break;
                case "Identifier": broken |= identifier != null; identifier = value; break;
                case "Descriptor": broken |= descriptor != null; descriptor = value.trim(); break;
                default: break;
            }
        }

        Identity identity() {
            if (broken || classes == null || path == null || identifier == null) return null;
            Matcher node = NODE.matcher(path), bus = BUS.matcher(identifier);
            if (!node.matches() || !bus.find()) return null;
            boolean keyboard, mouse, external;
            if (classes.matches("0x[0-9a-fA-F]{1,8}")) {
                long bits = Long.parseLong(classes.substring(2), 16);
                keyboard = (bits & CLASS_ALPHAKEY) != 0;
                mouse = (bits & CLASS_CURSOR) != 0;
                external = (bits & CLASS_EXTERNAL) != 0;
            } else {
                // "EXTERNAL_STYLUS" 가 "EXTERNAL" 로 읽히지 않게 낱말로 견준다
                List<String> names = List.of(classes.split("\\s*\\|\\s*"));
                keyboard = names.contains("ALPHAKEY");
                mouse = names.contains("CURSOR");
                external = names.contains("EXTERNAL");
            }
            String tag = descriptor != null && DESCRIPTOR.matcher(descriptor).matches() ? descriptor : "";
            return new Identity(node.group(1), (int) Long.parseLong(bus.group(1), 16), name, keyboard, mouse, external, tag);
        }
    }
}
