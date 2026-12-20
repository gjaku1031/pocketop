package io.github.gjaku1031.pocketop.pacesetter;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * 모니터가 실제로 도는 주사율 (F-39). 연결 순간 경주(ADR-0030)로 SurfaceFlinger 가 모니터를 120Hz 로 읽어도
 * DisplayManager 는 연결 순간의 60Hz 모드를 그대로 말한다 ({@code Display.Mode} 60, 그 모드의 alternativeRefreshRates 120·144,
 * {@code Display.getRefreshRate()} 60.000004). 그래서 앱이 믿는 값은 기준 화면이 모니터일 때 잰 박자({@link BeatMeter})다:
 * <ul>
 * <li>그 박자가 모드의 주사율과 1% 안이면 그 박자가 모니터의 것이다 (대체 주사율을 받기 전부터 하던 검사).
 * <li>대체 주사율(같은 해상도에서 옮겨 갈 수 있는 주사율)은 경주가 이번 연결을 그 주사율에 걸었다고 확인될 때만 받는다: 기준 화면을
 * 걸면서 SurfaceFlinger 에서 읽은 모니터의 지금 모드(sfHz, {@code MonitorPacesetter#sfHz})가 그 대체 주사율과 1% 안일 때.
 * 확인이 없으면 대체 주사율의 박자는 다른 화면(120Hz 폰)의 것일 수 있어 받지 않는다.
 * </ul>
 * 어느 것과도 맞지 않으면 다른 화면(폰)의 박자이거나 잘못 잰 것이라 쓰지 않는다.
 * <p>
 * 안드로이드 클래스를 쓰지 않는다 (단위 테스트).
 */
public final class MonitorRate {
    /** 박자가 이름 주사율에서 이만큼(1/N = 1%) 안이면 그 주사율의 박자다. 모니터의 실제 주사율은 이름에서 0.1% 안이다 (59.951) */
    static final int TOLERANCE_PART = 100;
    /** 모드의 주사율을 모를 때 (문라이트의 기본 요청 주사율과 같다) */
    static final int DEFAULT_HZ = 60;

    private MonitorRate() { }

    /**
     * 잰 박자(ns)가 맞는 이름 주사율: modeHz 와, SurfaceFlinger 가 확인한 대체 주사율 가운데 박자에서 1% 안인 것 (여럿이면 가장 가까운 것).
     * 없거나 박자를 모르면(0) 0. modeHz 를 모르면(0) {@value #DEFAULT_HZ} 로 본다
     * @param beatNs        잰 박자 길이 (ns, 모르면 0)
     * @param modeHz        DisplayManager 가 말하는 모드의 주사율 (Hz, 모르면 0)
     * @param alternativeHz 그 모드의 대체 주사율 (Hz, null 이면 없음)
     * @param sfHz 기준 화면을 걸 때 SurfaceFlinger 에서 읽은 모니터의 지금 모드 주사율 (모르면 0: 대체 주사율을 받지 않는다)
     * @return 맞는 이름 주사율 (Hz). 없으면 0
     */
    public static float nominalHz(long beatNs, float modeHz, float[] alternativeHz, double sfHz) {
        if (beatNs <= 0) return 0;
        double hz = 1e9 / beatNs;
        float best = 0;
        double bestOff = Double.MAX_VALUE;
        int n = alternativeHz == null ? 0 : alternativeHz.length;
        for (int i = -1; i < n; i++) {
            float rate = i < 0 ? (modeHz > 0 ? modeHz : DEFAULT_HZ) : alternativeHz[i];
            if (rate <= 0) continue;
            if (i >= 0 && !(sfHz > 0 && Math.abs(sfHz - rate) <= rate / TOLERANCE_PART)) continue;
            double off = Math.abs(hz - rate);
            if (off <= rate / TOLERANCE_PART && off < bestOff) {
                best = rate;
                bestOff = off;
            }
        }
        return best;
    }

    /**
     * 모니터가 도는 주사율: 박자가 모드나 확인된 대체 주사율과 맞으면 박자의 것, 아니면 modeHz.
     *
     * @param beatNs        잰 박자 길이 (ns, 모르면 0)
     * @param modeHz        모드의 주사율 (Hz, 모르면 0)
     * @param alternativeHz 그 모드의 대체 주사율 (Hz, null 이면 없음)
     * @param sfHz          걸 때 SurfaceFlinger 에서 읽은 모드 주사율 (Hz, 모르면 0)
     * @return Hz (모르면 0)
     */
    public static double actualHz(long beatNs, float modeHz, float[] alternativeHz, double sfHz) {
        return nominalHz(beatNs, modeHz, alternativeHz, sfHz) > 0 ? 1e9 / beatNs : Math.max(0, modeHz);
    }

    /**
     * 걸 수 있는 주사율: 지금 해상도(curW x curH)인 모드의 주사율과 그 모드의 대체 주사율({@code Display.Mode.getAlternativeRefreshRates})을
     * 정수 Hz 로 반올림해 겹침 없이 오름차순. w·h·hz·alt 는 같은 번호끼리 모드 하나 (alt 의 칸은 null 이어도 된다)
     *
     * @param curW 지금 모드의 가로 px
     * @param curH 지금 모드의 세로 px
     * @param w    모드마다의 가로 px
     * @param h    모드마다의 세로 px
     * @param hz   모드마다의 주사율 (Hz)
     * @param alt  모드마다의 대체 주사율 (Hz, 칸이 null 이면 없음)
     * @return 정수 Hz, 오름차순
     */
    public static List<Integer> rates(int curW, int curH, int[] w, int[] h, float[] hz, float[][] alt) {
        TreeSet<Integer> out = new TreeSet<>();
        for (int i = 0; i < hz.length; i++) {
            if (w[i] != curW || h[i] != curH) continue;
            if (hz[i] > 0) out.add(Math.round(hz[i]));
            if (alt != null && i < alt.length && alt[i] != null) for (float a : alt[i]) if (a > 0) out.add(Math.round(a));
        }
        return new ArrayList<>(out);
    }
}
