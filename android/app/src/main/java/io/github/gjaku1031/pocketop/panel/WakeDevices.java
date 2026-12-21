package io.github.gjaku1031.pocketop.panel;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 지킴이가 읽을 입력 장치를 {@code getevent -pi} 의 글에서 고른다: 폰의 터치 화면과, 전원·볼륨 키가 있는 장치.
 * 외부에서 꽂은 것(USB·블루투스)의 터치는 뺀다: 모니터 쪽 터치패드를 두 번 두드렸다고 폰이 켜지지 않게.
 */
@NotShown("getevent 의 글")
final class WakeDevices {
    private WakeDevices() { }

    /**
     * 고른 장치.
     *
     * @param path  {@code /dev/input/eventN}
     * @param touch 폰의 터치 화면
     * @param keys  전원·볼륨·깨우기 키가 있다
     */
    record Device(String path, boolean touch, boolean keys) { }

    private static final Pattern ADD = Pattern.compile("add device \\d+: (/dev/input/event\\d+)");
    private static final Pattern BUS = Pattern.compile("bus:\\s+([0-9a-f]{4})");
    private static final Pattern KIND = Pattern.compile("[A-Z]+\\s+\\(([0-9a-f]{4})\\):(.*)");
    private static final Pattern CODE = Pattern.compile("(?<![0-9a-f])([0-9a-f]{4})(?![0-9a-f])");
    /** linux/input.h 의 BUS_USB·BUS_BLUETOOTH */
    private static final int USB = 3, BLUETOOTH = 5;

    /**
     * 읽을 장치를 고른다.
     *
     * @param getevent {@code getevent -pi} 의 글
     * @return 고른 장치들, 없으면 빈 목록
     */
    static List<Device> pick(String getevent) {
        List<Device> out = new ArrayList<>();
        String path = null;
        int bus = 0, kind = -1;
        boolean finger = false, direct = false, keys = false;
        for (String raw : (getevent + "\nadd device 0: /dev/input/event0").split("\n")) {
            String l = raw.trim();
            Matcher add = ADD.matcher(l);
            if (add.matches()) {
                boolean touch = finger && direct && bus != USB && bus != BLUETOOTH;
                if (path != null && (touch || keys)) out.add(new Device(path, touch, keys));
                path = add.group(1);
                bus = 0;
                kind = -1;
                finger = direct = keys = false;
                continue;
            }
            Matcher b = BUS.matcher(l);
            if (b.matches()) bus = Integer.parseInt(b.group(1), 16);
            if (l.equals("INPUT_PROP_DIRECT")) direct = true;
            Matcher k = KIND.matcher(l);
            String codes = l;
            if (k.matches()) {
                kind = Integer.parseInt(k.group(1), 16);
                codes = k.group(2);
            } else if (!l.isEmpty() && !CODE.matcher(l).lookingAt()) {
                kind = -1;   // 다른 칸 (이름, 속성)
            }
            if (kind != WakeKeys.EV_KEY && kind != WakeKeys.EV_ABS) continue;
            Matcher c = CODE.matcher(codes);
            while (c.find()) {
                int code = Integer.parseInt(c.group(1), 16);
                if (kind == WakeKeys.EV_ABS) {
                    finger |= code == WakeKeys.ABS_MT_TRACKING_ID;
                    break;   // 뒤는 범위의 수다
                }
                keys |= code == WakeKeys.KEY_POWER || code == WakeKeys.KEY_VOLUMEUP || code == WakeKeys.KEY_VOLUMEDOWN;
            }
        }
        return out;
    }
}
