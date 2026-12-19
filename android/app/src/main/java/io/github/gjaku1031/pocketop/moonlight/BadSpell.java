package io.github.gjaku1031.pocketop.moonlight;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/**
 * 스트림이 나빠진 10초를 알아보고 망·PC·디코더·표시 가운데 무엇이 나빴는지 가른다 (#65). 기록에만 쓴다.
 * <p>
 * 문턱은 120Hz·60Hz 스트림 26시간의 10초 줄 9천여 개에서 정했다 (12-06 ~ 12-12). 120Hz 에서 프레임이 다 온 10초의 99% 는
 * PC 간격 긴 것 27, 버림 9, 빈 박자 14, 한 장이 디코더에 머문 시간 19ms 아래다.
 * <ul>
 * <li>화면이 멈춰 있으면 PC 가 드물게 보내 간격과 버림이 늘 많다. 프레임이 {@value #FULL_PERCENT}% 넘게 온 10초만 본다 (손실과 디코더는 늘 본다).
 * <li>받음 간격은 좋을 때도 흔들린다. 화면에 탈이 난 때(버림·빈 박자)에만 까닭으로 본다.
 * <li>화면에 난 탈의 절반을 앞 단계의 수로 풀 수 있으면 그 단계의 탓이다 ({@link #explains}). "표시" 는 앞이 모두 괜찮을 때만이다: 문턱에
 *     조금 못 미친 PC·망을 표시 탓으로 적던 것이 그 기록의 표시 59개 가운데 58개였다 (F-105).
 * </ul>
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
@NotShown("로그에만 나가는 글")
final class BadSpell {
    private BadSpell() { }

    enum Cause {
        NET("망", "net"), PC("PC", "pc"), DECODER("디코더", "decoder"), DISPLAY("표시", "display"),
        /** 스트림이 저절로 끊겼다 (10초 줄이 아니라 끊긴 때에) */
        DROPPED("끊김", "dropped");

        final String label, file;
        Cause(String label, String file) { this.label = label; this.file = file; }
    }

    static final int FULL_PERCENT = 80;
    /** 한 장이 디코더에 이만큼 머물면 디코더 탓이다 (ms). 99.9% 가 40 아래다 */
    static final int DECODER_MS = 40;
    /**
     * 디코더의 자리를 기다린 시간이 10초 가운데 이만큼이면 디코더가 스트림을 따라가지 못하는 것이다 (ms). 그때는 패킷을 받지 못해 온
     * 프레임이 줄어 {@link #FULL_PERCENT} 로는 보이지 않는다. 잰 값이 아니라 정한 값이다: 120fps 에서 한 장에 0.8ms
     */
    static final int STALLED_MS = 1_000;

    /** 10초의 수들 */
    static final class Ten {
        /** 스트림에 요청한 fps */
        int fps;
        FrameTrace.Summary flow;
        /** 자체 페이서를 쓰지 않으면 null */
        FramePacer.Stats paced;
        /** 잃은 프레임 수와, 이어서 잃은 것을 하나로 친 횟수 */
        long lost, losses;
        /** 디코더가 입력만 받고 출력을 멈춰 키프레임을 요청한 횟수 ({@link DecoderStall}) */
        long stallRequests;
    }

    /** 나빴던 것과 그 근거. 괜찮은 10초면 빈 것 */
    static Map<Cause, String> causes(Ten t) {
        Map<Cause, String> out = new EnumMap<>(Cause.class);
        boolean full = t.flow.frames * 100L >= t.fps * 10L * FULL_PERCENT;
        int tenth = Math.max(1, t.fps / 10);   // 0.1초 치의 장 수: 120fps 에서 12
        int dropped = t.paced == null ? 0 : t.paced.dropped;
        long empty = t.paced == null ? 0 : t.paced.emptyBeats;
        long trouble = Math.max(dropped, empty);
        boolean seen = full && trouble >= tenth;
        FrameTrace.Summary f = t.flow;

        if (t.losses >= 2 || t.lost >= Math.max(1, t.fps / 15) || f.netHoles >= 2
                || seen && (t.losses > 0 || f.netLate >= tenth || explains(Math.max(f.netLate, f.netBunched), trouble)))
            out.put(Cause.NET, String.format(Locale.US, "손실 %d번 %d장, 늦게 온 것 %d, 몰려 온 것 %d, 0.15초 넘게 빈 자리 %d", t.losses, t.lost, f.netLate, f.netBunched, f.netHoles));
        if (full && f.pcSkipped >= Math.max(1, t.fps / 6) || seen && explains(f.pcSkipped + f.pcLate, trouble))
            out.put(Cause.PC, String.format(Locale.US, "PC 가 건너뛴 것 %d, 늦게 보낸 것 %d, 한 장에 많게는 %.0fms", f.pcSkipped, f.pcLate, f.hostMaxMs));
        if (t.stallRequests > 0 || f.heldMaxMs >= DECODER_MS || f.stallMaxMs >= DECODER_MS || f.stallSumMs >= STALLED_MS || seen && explains(f.decoderLate, trouble))
            out.put(Cause.DECODER, String.format(Locale.US, "한 장이 %.0fms 머묾, 자리를 기다린 것 많게는 %.0fms · 모두 %.0fms", f.heldMaxMs, f.stallMaxMs, f.stallSumMs)
                    + (t.stallRequests == 0 ? "" : ", 출력이 멈춰 키프레임 요청 " + t.stallRequests + "번"));
        boolean slow = t.paced != null && t.paced.slow >= tenth;
        // 앞의 셋은 괜찮은데 화면에만 탈이 났다 (slow 면 페이서가 있다)
        if (slow || seen && out.isEmpty())
            out.put(Cause.DISPLAY, String.format(Locale.US, "버림 %d, 빈 박자 %d, 박자 느림 %d", dropped, empty, t.paced.slow));
        return out;
    }

    /** 앞 단계의 odd 번이 화면에 난 탈의 절반은 된다 */
    private static boolean explains(int odd, long trouble) { return odd * 2L >= trouble; }

    static String text(Map<Cause, String> causes) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Cause, String> e : causes.entrySet())
            sb.append(sb.length() == 0 ? "" : " · ").append(e.getKey().label).append(" (").append(e.getValue()).append(")");
        return sb.toString();
    }

    /** 나빠진 때마다 프레임 기록을 한 번만 남긴다: 40분 내내 나쁘면 10초마다의 파일이 앞의 다른 때를 밀어낸다. 연결마다 하나 (통계 스레드) */
    static final class Watch {
        /** 같은 까닭이 이만큼 쉬었다 다시 오면 새로 나빠진 것으로 본다 */
        static final long APART_MS = 5 * 60_000;
        private final Map<Cause, Long> last = new EnumMap<>(Cause.class);

        /** 프레임 기록을 남길 까닭 (파일 이름에 쓴다). 이어지는 것이면 null */
        Cause fresh(long nowMs, Map<Cause, String> causes) {
            Cause found = null;
            for (Cause c : causes.keySet()) {
                Long was = last.put(c, nowMs);
                if (found == null && (was == null || nowMs - was > APART_MS)) found = c;
            }
            return found;
        }
    }

    // ================= 그때의 와이파이 =================
    /** 와이파이의 세기·속도·채널 한 토막. 이름(SSID)과 공유기 주소(BSSID)는 넣지 않는다 */
    static String wifi(int rssi, int txMbps, int rxMbps, int mhz) {
        return mhz <= 0 ? "와이파이 없음" : "와이파이 " + rssi + "dBm, 보냄 " + txMbps + "·받음 " + rxMbps + "Mbps, " + mhz + "MHz(채널 " + channel(mhz) + ")";
    }

    static int channel(int mhz) {
        if (mhz == 2484) return 14;
        if (mhz < 2484) return (mhz - 2407) / 5;
        return mhz < 5950 ? (mhz - 5000) / 5 : (mhz - 5950) / 5;
    }
}
