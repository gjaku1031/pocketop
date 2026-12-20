package io.github.gjaku1031.pocketop.moonlight;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;

/**
 * 키 지연 재기 (디버그 {@code debug moon keytime on|off}·{@code debug moon keytime}): 문라이트로 보낸 키 누름마다
 * 사건(키보드에서 신호가 들어온 때, KeyEvent 의 시각) → Pocketop 이 받음 → 문라이트로 내보냄의 시각만 적는다.
 * 키 값은 적지 않는다 (친 글이 남으면 안 된다). 켠 동안 최근 {@value #MAX} 번. 시각은 모두 CLOCK_MONOTONIC (ms 단위의 사건 시각만 1ms 해상도).
 * 내보낸 때의 벽시계(ms)도 적어 tools/debug/key-lag.py 가 PC 에 키가 닿은 시각과 맞춘다.
 */
@NotShown("디버그 인텐트의 답과 로그")
public final class KeyTiming {
    static final int MAX = 512;
    private boolean on;
    private int n;
    private final long[] eventMs = new long[MAX], rxNs = new long[MAX], txNs = new long[MAX], txWallMs = new long[MAX];

    /**
     * 재기를 켜거나 끈다. 켜면 앞에 잰 것을 비운다.
     *
     * @param on 켜면 참
     */
    public synchronized void setOn(boolean on) {
        this.on = on;
        if (on) n = 0;
    }

    /**
     * 재는 중인지.
     *
     * @return 켜졌으면 참
     */
    public synchronized boolean on() { return on; }

    /**
     * 문라이트로 보낸 키 누름 하나. eventMs = KeyEvent.getEventTime() (uptime ms), 나머지는 System.nanoTime() 과 벽시계
     *
     * @param eventMs  KeyEvent 의 사건 시각 (uptime ms)
     * @param rxNs     앱이 받은 때 (System.nanoTime)
     * @param txNs     문라이트로 보낸 때 (System.nanoTime)
     * @param txWallMs 보낸 때의 벽시계 (ms, PC 쪽 기록과 맞춰 보는 데)
     */
    public synchronized void down(long eventMs, long rxNs, long txNs, long txWallMs) {
        if (!on || n >= MAX) return;
        this.eventMs[n] = eventMs; this.rxNs[n] = rxNs; this.txNs[n] = txNs; this.txWallMs[n] = txWallMs;
        n++;
    }

    /**
     * 요약 한 줄: 사건→받음, 받음→보냄 (중앙·최대 ms)
     *
     * @return 한 줄 (꺼졌거나 잰 것이 없으면 그 말)
     */
    public synchronized String report() {
        if (n == 0) return "키 시각: " + (on ? "켜짐, 아직 보낸 키 없음" : "꺼짐 (moon \"keytime on\")");
        double[] a = new double[n], b = new double[n];
        for (int i = 0; i < n; i++) {
            a[i] = rxNs[i] / 1e6 - eventMs[i];
            b[i] = (txNs[i] - rxNs[i]) / 1e6;
        }
        return String.format(Locale.US, "키 시각 %d번 (%s): 사건→받음 중앙 %.1f · 최대 %.1f ms | 받음→보냄 중앙 %.2f · 최대 %.2f ms",
                n, on ? "켜짐" : "꺼짐", median(a), max(a), median(b), max(b));
    }

    /**
     * 사건 uptime ms, 받음·보냄 ns, 보냄 벽시계 ms 를 csv 로
     *
     * @param f 쓸 파일 (덮어쓴다)
     * @throws IOException 쓰지 못했다
     */
    public synchronized void write(File f) throws IOException {
        try (FileWriter w = new FileWriter(f)) {
            w.write("event_ms,rx_ns,tx_ns,tx_wall_ms\n");
            for (int i = 0; i < n; i++) w.write(eventMs[i] + "," + rxNs[i] + "," + txNs[i] + "," + txWallMs[i] + "\n");
        }
    }

    static double median(double[] v) {
        double[] s = v.clone();
        Arrays.sort(s);
        int m = s.length / 2;
        return s.length % 2 == 1 ? s[m] : (s[m - 1] + s[m]) / 2;
    }

    private static double max(double[] v) {
        double m = v[0];
        for (double x : v) m = Math.max(m, x);
        return m;
    }
}
