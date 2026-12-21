package io.github.gjaku1031.pocketop.connectrace;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 모니터를 꽂을 때 화면보다 먼저 움직이는 신호. <b>삼성 폰 전용</b>이다: 삼성 커널의 usb_notify·dp_sec 드라이버가 내는
 * sysfs 두 파일이고, 다른 폰에는 없다 (없으면 {@link #look} 이 null → {@link RaceLoop} 가 늘 빠르게 묻는다).
 * <ul>
 * <li>{@value #OTG_SPEED}: USB 에 붙은 기기의 속도. 아무것도 없으면 {@code UNKNOWN}. 키보드·허브만 꽂아도 {@code HIGH} 가 된다.</li>
 * <li>{@value #MONITOR_INFO}: DP 로 붙은 모니터의 제조사·제품 (예: {@code DEL,0x77f1,…}). 없으면 빈 값.</li>
 * </ul>
 * 12-05 실기 (SM-S928N, 허브가 든 DELL S2725DC 를 다시 꽂음, HWC 가 화면을 만든 때 = 0): otg_speed 가 −832ms 에 HIGH,
 * −279ms 에 다시 UNKNOWN(허브 재설정), monitor_info 가 −252ms 에 채워짐, +1062ms 에 otg_speed 가 다시 HIGH.
 * <p>
 * 셸 uid 가 읽을 수 있는 것을 골랐다: 커널 typec 클래스({@code /sys/class/typec})는 이 폰의 셸에 권한 거부다 (같은 실기).
 * DRM connector 의 {@code status} 는 읽지 않는다: 읽으면 드라이버가 detect 를 돌린다.
 * 한 번 못 읽은 파일은 다시 읽지 않는다 (권한 거부가 50ms 마다 로그에 쌓이지 않게).
 */
@NotShown("셸 프로세스의 로그와 디버그 인텐트의 답")
final class SamsungPlugHint implements RaceLoop.Hint {
    static final String OTG_SPEED = "/sys/class/usb_notify/usb_control/otg_speed", MONITOR_INFO = "/sys/class/dp_sec/monitor_info";
    /** otg_speed 가 "붙은 것 없음" 일 때의 값 */
    static final String NO_DEVICE = "UNKNOWN";

    private File otg, monitor;

    SamsungPlugHint() { this(new File(OTG_SPEED), new File(MONITOR_INFO)); }
    SamsungPlugHint(File otg, File monitor) {
        this.otg = otg;
        this.monitor = monitor;
    }

    @Override public Seen look() {
        String o = otg == null ? null : read(otg), m = monitor == null ? null : read(monitor);
        if (o == null) otg = null;
        if (m == null) monitor = null;
        return of(o, m);
    }

    /** 두 값(앞뒤 공백을 뗀 것, 못 읽었으면 null)으로. 둘 다 못 읽었으면 null */
    static Seen of(String otg, String monitor) {
        if (otg == null && monitor == null) return null;
        boolean has = monitor != null && !monitor.isEmpty();
        // 모니터 값(제품·일련번호가 든다)은 견주기만 하고 로그에는 있고 없음만 적는다
        String text = "otg_speed " + (otg == null ? "못 읽음" : otg.isEmpty() ? "빈 값" : otg)
                + " · monitor_info " + (monitor == null ? "못 읽음" : has ? "있음" : "빈 값");
        return new Seen(has, otg + "\n" + monitor, text, has ? monitor : null);
    }

    private static String read(File f) {
        try {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
