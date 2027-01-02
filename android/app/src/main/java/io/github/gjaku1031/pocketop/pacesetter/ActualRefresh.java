package io.github.gjaku1031.pocketop.pacesetter;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

/**
 * 모니터의 도는 주사율 (GLOSSARY "도는 주사율", F-39, UPSTREAM.md U-64): 메인 프로세스에 하나. 들어오는 셋을 쥐고 값과 바뀜 소식을 낸다.
 * <ul>
 * <li>기준 화면 ({@link #pacesetter}): 모니터로 걸렸는지와, 걸 때 SurfaceFlinger 에서 읽은 모니터의 지금 모드 (sfHz).</li>
 * <li>모니터의 모드 ({@link #display}): DisplayManager 가 말하는 모드의 주사율·대체 주사율·앱에 보이는 주사율.
 *     경주로 120Hz 에 붙은 모니터도 60 모드로 말한다 (F-39): 이것만으로는 모른다.</li>
 * <li>박자 ({@link #beat}): 기준 화면이 모니터일 때 Choreographer 에서 잰 박자 길이 ({@link BeatMeter}). 재기는 {@link Beats} 가 한다.</li>
 * </ul>
 * 값은 {@link #hz} ({@link MonitorRate#actualHz}). 듣는 쪽은 문라이트 스트림(요청 주사율·다시 띄우기), 모니터 화면(게스트 KWin 에 알리는
 * 주사율), 마우스 지연 기록이다. 모두 이것만 본다: 앞에는 문라이트 엔진·{@code MonitorPresentation}·{@code MonitorPacesetter} 가 나눠 쥐었다.
 * <p>
 * 세대: 이 module 이 보는 기준 화면(모니터인지, 걸 때의 SF 모드)이 바뀔 때마다 재던 박자를 잊고 세대를 하나 올린다. 재기
 * ({@link Beats#measure})는 그때의 세대를 받아 박자마다 함께 넘긴다: 세대가 다른 박자는 앞 기준 화면을 재던 늦은 소식이라 버린다.
 * 그래서 상태가 "모니터" 로 바뀐 순간부터 앞 기준 화면(폰)의 박자는 값에 섞이지 않는다. 거는 중(WORKING)은 바뀜으로 치지 않는다
 * (모니터 module 이 앞 판단을 쥔다, {@link Monitor#pacesetter}).
 * <p>
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험). 운영 adapter 는 {@link ActualRefreshFeed}.
 * 들어오는 것과 소식은 메인 스레드다. 박자만 아무 스레드에서 온다 (디코더의 박자 스레드). 상태는 잠그고 바꾼다.
 */
@NotShown("디버그 인텐트의 답과 로그")
public final class ActualRefresh {
    /** 박자 재기. 운영은 메인 스레드 Choreographer 의 박자 소식 몇십 번 (안드로이드 13 부터) */
    public interface Beats {
        /**
         * 이 기기에서 잴 수 있는지 (안드로이드 13 아래는 못 잰다: 적어 둔 주사율이나 모드의 것으로).
         *
         * @return 잴 수 있으면 true
         */
        boolean canMeasure();
        /**
         * 지금 기준 화면의 박자를 잰다 (메인 스레드). 받은 박자마다 {@link #beat(int, long)} 에 그 세대로, 다 받으면 {@link #measured(int)}.
         * 이미 재는 중이면 남은 수를 처음으로 돌린다
         *
         * @param generation 지금 세대 (박자마다 함께 돌려준다)
         */
        void measure(int generation);
    }

    private final Beats beats;
    /** 기준 화면이 아직 모니터가 아니지만 곧 걸릴 수 있다 (운영: {@link MonitorPacesetter#applying}) */
    private final BooleanSupplier pacesetterComing;
    private final BeatMeter meter = new BeatMeter();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    private boolean onMonitor;
    private double sfHz;
    private float modeHz, shownHz;
    private float[] alternativeHz = new float[0];
    /** 기준 화면이 바뀔 때마다 올린다. 앞 세대의 박자 소식은 버린다 */
    private int generation;
    /** 재는 중인 세대. 재는 중이 아니면 -1 */
    private int measuring = -1;

    /**
     * 만든다. 운영은 {@link ActualRefreshFeed} 가 프로세스에 하나 만든다.
     *
     * @param beats            박자 재기
     * @param pacesetterComing 기준 화면이 곧 모니터로 걸릴 수 있는지 (메인 스레드에서 묻는다)
     */
    public ActualRefresh(Beats beats, BooleanSupplier pacesetterComing) {
        this.beats = beats;
        this.pacesetterComing = pacesetterComing;
    }

    // ================= 들어오는 것 (메인 스레드) =================
    /**
     * 기준 화면이 바뀌었을 수 있다. onMonitor 가 바뀌거나 sfHz 가 바뀌면 재던 박자를 잊고(세대를 올리고), 모니터면 다시 잰다.
     * 걸린 뒤에 연결해야 첫 연결부터 모니터 주사율로 요청한다. 모니터인지의 판단(거는 중에는 앞 판단을 쥠)은 모니터 module
     * ({@link Monitor#pacesetter}) 이 한다
     * @param sfHz 걸 때 SurfaceFlinger 에서 읽은 모니터의 지금 모드 주사율 (모르면 0). 모니터가 아니면 보지 않는다
     */
    void pacesetter(boolean onMonitor, double sfHz) {
        double sf = onMonitor ? Math.max(0, sfHz) : 0;
        boolean measure;
        synchronized (this) {
            if (onMonitor == this.onMonitor && sf == this.sfHz) return;
            this.onMonitor = onMonitor;
            this.sfHz = sf;
            generation++;
            meter.reset();
            measuring = -1;
            measure = onMonitor;
        }
        if (measure) startMeasure();
        changed();
    }

    /**
     * 모니터의 모드 (DisplayManager). 모니터가 없으면 (0, null, 0). 기준 화면이 모니터인데 박자를 아직 모르면 잰다
     * (기준 화면이 걸린 뒤에 Pocketop 이 떴으면 바뀜 소식이 오지 않는다), 모드가 바뀌었으면 다시 잰다
     * @param modeHz        {@code Display.Mode.getRefreshRate} (Hz)
     * @param alternativeHz 그 모드의 대체 주사율 (Hz, null 이면 없음)
     * @param shownHz       {@code Display.getRefreshRate} (Hz)
     */
    public void display(float modeHz, float[] alternativeHz, float shownHz) {
        float[] alt = alternativeHz == null ? new float[0] : alternativeHz.clone();
        boolean measure;
        synchronized (this) {
            boolean same = modeHz == this.modeHz && shownHz == this.shownHz && java.util.Arrays.equals(alt, this.alternativeHz);
            if (same && (!onMonitor || meter.periodNs() > 0 || measuring >= 0)) return;
            this.modeHz = modeHz;
            this.shownHz = shownHz;
            this.alternativeHz = alt;
            measure = onMonitor && measuring < 0;
        }
        if (measure) startMeasure();
        changed();
    }

    /**
     * 박자 소식 하나가 말하는 박자 길이 (재기, 아무 스레드). 그 세대가 지났거나 기준 화면이 모니터가 아니면 버린다.
     *
     * @param generation 재기를 시작할 때 받은 세대
     * @param periodNs   박자 길이 (ns)
     */
    public synchronized void beat(int generation, long periodNs) {
        if (generation == this.generation && onMonitor) meter.beat(periodNs);
    }

    /**
     * 박자 소식 하나 (스트림이 붙은 동안 디코더의 박자 스레드가 이어서 넣는다). 기준 화면이 모니터가 아니면 버린다.
     *
     * @param periodNs 박자 길이 (ns)
     */
    public synchronized void beat(long periodNs) {
        if (onMonitor) meter.beat(periodNs);
    }

    /**
     * {@link Beats#measure} 가 다 받았다 (메인 스레드): 소식을 낸다. 지난 세대면 아무 일도 없다.
     *
     * @param generation 재기를 시작할 때 받은 세대
     */
    public void measured(int generation) {
        synchronized (this) {
            if (generation != this.generation || measuring != generation) return;
            measuring = -1;
        }
        changed();
    }

    private void startMeasure() {
        if (!beats.canMeasure()) return;
        int gen;
        synchronized (this) {
            gen = generation;
            measuring = gen;
        }
        beats.measure(gen);
    }

    // ================= 소식 =================
    /**
     * 값이 바뀌었을 수 있을 때 (기준 화면·모드가 바뀜, 박자를 다 잼) 부를 것을 단다.
     *
     * @param r 메인 스레드에서 불린다
     */
    public void listen(Runnable r) { listeners.add(r); }

    /**
     * {@link #listen} 으로 단 것을 뗀다.
     *
     * @param r 단 것과 같은 객체
     */
    public void unlisten(Runnable r) { listeners.remove(r); }

    private void changed() { for (Runnable r : listeners) r.run(); }

    // ================= 값 =================
    /**
     * 모니터가 도는 주사율 (Hz): 잰 박자가 모드나 SurfaceFlinger 가 확인한 대체 주사율과 맞으면 그 박자의 것 (경주로 120Hz 에 붙은
     * 모니터는 119.998), 아니면 모드의 것, 모드도 모르면 앱에 보이는 것. 모니터를 모르면 0
     *
     * @return 주사율 (Hz, 모르면 0)
     */
    public synchronized double hz() { return MonitorRate.actualHz(beatNs(), mode(), alternativeHz, sfHz); }

    /**
     * 박자로 확인된 도는 주사율 (Hz): 잰 박자가 모드나 SF 가 확인한 주사율과 맞을 때만 그 박자의 것, 아니면 0 (모드의 값으로 채우지 않는다).
     * 한 잠금 안에서 본다: 따로 부른 {@link #nominalHz}·{@link #hz} 사이에 박자가 바뀌지 않게
     *
     * @return 주사율 (Hz). 확인되지 않았으면 0
     */
    public synchronized double confirmedHz() { return nominalHz() > 0 ? 1e9 / beatNs() : 0; }

    /**
     * 그 모니터의 주사율로 적어 둘 글("59.951", 문라이트 {@code monitor-fps:} 키). 박자가 확인되지 않았으면 null. 한 잠금 안에서
     * 박자와 이름 주사율을 함께 읽는다 ({@link #measuredFps(long, float)})
     *
     * @return 소수 셋째 자리까지의 글. 확인되지 않았으면 null
     */
    public synchronized String measuredFps() { return measuredFps(beatNs(), nominalHz()); }

    /**
     * 박자 길이(ns)와 그것이 맞는 이름 주사율(0 이면 맞는 것이 없다)을 적을 글로. 박자가 이름 주사율의 길이와 꼭 같아도(2ppm 안) null
     * 이다: 잰 값이 아니다. SurfaceFlinger 는 화면이 쉬거나 프레임이 드물게 올 때(멈춘 화면, 24·30fps 영상) 재던 vsync 를 놓고
     * 모드의 길이(16.6667ms)를 그대로 말한다 — 60fps 로 올 때만 잰 값(16.6804ms)이다. 그 값을 적어 두면 다음 연결이 59.997fps 를
     * 요청해, 스트림이 모니터(59.951Hz)보다 빨라 20초에 한 장을 버린다 (12-01 실기)
     *
     * @param beatNs    잰 박자 길이 (ns, 모르면 0)
     * @param nominalHz 그 박자가 맞는 이름 주사율 (Hz, 없으면 0)
     * @return "59.951" 꼴. 적을 값이 아니면 null
     */
    public static String measuredFps(long beatNs, float nominalHz) {
        if (nominalHz <= 0 || beatNs <= 0) return null;
        double hz = 1e9 / beatNs;
        if (Math.abs(hz - nominalHz) < nominalHz * 2e-6) return null;
        return String.format(Locale.US, "%.3f", hz);
    }

    /**
     * 잰 박자가 맞는 이름 주사율 ({@link MonitorRate#nominalHz}).
     *
     * @return 예: 120. 박자를 모르거나 맞는 것이 없으면 0
     */
    public synchronized float nominalHz() { return MonitorRate.nominalHz(beatNs(), mode(), alternativeHz, sfHz); }

    /**
     * 기준 화면이 모니터일 때 잰 박자 길이.
     *
     * @return ns. 모니터가 아니거나 아직 못 쟀으면 0
     */
    public synchronized long beatNs() { return onMonitor ? meter.periodNs() : 0; }

    /**
     * 기준 화면이 모니터로 걸려 있는지.
     *
     * @return 걸려 있으면 true
     */
    public synchronized boolean onMonitor() { return onMonitor; }

    /**
     * 걸 때 SurfaceFlinger 에서 읽은 모니터의 지금 모드 주사율.
     *
     * @return Hz. 모니터가 아니거나 모르면 0
     */
    public synchronized double sfHz() { return sfHz; }

    /**
     * DisplayManager 가 말하는 모드의 주사율.
     *
     * @return Hz (모르면 앱에 보이는 주사율, 그것도 모르면 0)
     */
    public synchronized float modeHz() { return mode(); }

    private float mode() { return modeHz > 0 ? modeHz : Math.max(0, shownHz); }

    /**
     * 박자를 모르는데 곧 잰다: 기준 화면이 모니터면 재는 중일 때, 아니면 곧 걸릴 때 (Pocketop 이 막 떴을 때 2~3초).
     * 그동안 문라이트는 첫 연결을 미룬다.
     *
     * @return 곧 잴 것이면 true. 잴 길이 없으면(안드로이드 13 아래·기준 화면 끔·걸지 못함) false
     */
    public boolean coming() {
        if (!beats.canMeasure()) return false;
        synchronized (this) {
            if (onMonitor) return meter.periodNs() == 0 && measuring >= 0;
        }
        return pacesetterComing.getAsBoolean();
    }

    /**
     * 사람이 읽는 한 줄 (디버그 인텐트의 답과 로그).
     *
     * @return 예: "지금 박자 … | 모드 60.00Hz (대체 120·144, SF 모드 120Hz) → 도는 주사율 119.998Hz"
     */
    public synchronized String describe() {
        long beat = beatNs();
        StringBuilder b = new StringBuilder("지금 박자 ");
        b.append(beat > 0 ? String.format(Locale.US, "%.4f ms (%.4f Hz)", beat / 1e6, 1e9 / beat)
                : onMonitor ? "모름 (아직 못 쟀어요)" : "모름 (기준 화면이 모니터가 아니에요)");
        b.append(String.format(Locale.US, " | 모드 %.2fHz", mode()));
        if (alternativeHz.length > 0) {
            b.append(" (대체 ");
            for (int i = 0; i < alternativeHz.length; i++) b.append(i > 0 ? "·" : "").append(Math.round(alternativeHz[i]));
            b.append(sfHz > 0 ? String.format(Locale.US, ", SF 모드 %.0fHz", sfHz) : ", SF 모드 모름 — 대체 주사율은 받지 않음");
            b.append(")");
        }
        return b.append(String.format(Locale.US, " → 도는 주사율 %.3fHz", hz())).toString();
    }

    @Override public String toString() { return describe(); }
}
