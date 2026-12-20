package io.github.gjaku1031.pocketop.pacesetter;

import android.content.Context;
import android.util.Log;
import android.view.Choreographer;
import android.view.Display;

import androidx.annotation.RequiresApi;

import io.github.gjaku1031.pocketop.capability.Api;

import com.limelight.binding.video.MediaCodecDecoderRenderer;

/**
 * 도는 주사율({@link ActualRefresh})에 안드로이드의 것을 넣는 adapter. 메인 프로세스에 하나이고 {@code PocketopApp} 이 쥔다 ({@link #of}).
 * <ul>
 * <li>기준 화면·모니터의 모드: 모니터 module({@link Monitor}) 의 구독자. 기준 화면이 모니터인지와 그때 읽은 SF 모드,
 *     모니터(Presentation 화면)의 붙음·바뀜·떨어짐. Activity 가 없어도 듣는다.</li>
 * <li>박자: 메인 스레드 Choreographer 의 박자 소식 {@value #BEAT_BURST}번 (안드로이드 13 부터).</li>
 * </ul>
 * 값이 바뀔 때마다 로그 한 줄 (태그 {@value #TAG}). {@code :wayland} 프로세스에서는 만들지 않는다 (게스트에는 메인이 바인더로 넘긴다).
 */
public final class ActualRefreshFeed {
    public static final String TAG = "PocketopRefresh";
    /** 박자를 재려고 받는 박자 소식 수 (60Hz 로 1초. 답은 {@link BeatMeter#MIN_BEATS} 번부터) */
    static final int BEAT_BURST = 60;

    /**
     * 프로세스에 하나인 것. 처음 부를 때 만든다 ({@link MonitorParts}). 메인 스레드에서.
     *
     * @param c 아무 Context
     * @return 도는 주사율
     */
    public static ActualRefresh of(Context c) { return MonitorParts.actualRefresh(c); }

    private final MonitorFeed monitor;
    private final ActualRefresh rate;
    /** 지금 도는 박자 소식 받기 (없으면 null, 메인 스레드) */
    private Burst burst;
    private String logged = "";

    /**
     * 만들고 지금 모니터 상태부터 읽는다. {@link MonitorParts} 가 메인 스레드에서 하나 만든다.
     *
     * @param app        앱 Context (지금은 쓰지 않는다)
     * @param pacesetter 기준 화면 일꾼 (곧 걸릴지 묻는다)
     * @param monitor    모니터 module 의 운영 adapter (바뀌면 듣는다)
     */
    public ActualRefreshFeed(Context app, MonitorPacesetter pacesetter, MonitorFeed monitor) {
        this.monitor = monitor;
        this.rate = new ActualRefresh(new ChoreographerBeats(), pacesetter::applying);
        rate.listen(this::log);
        // 지금 상태부터: 모니터 module 은 바뀔 때만 알린다 (이미 모니터로 걸려 있으면 지금 잰다)
        readMonitor();
        monitor.monitor().listen(this::readMonitor);
    }

    /**
     * 쥔 도는 주사율.
     *
     * @return 늘 같은 것
     */
    public ActualRefresh rate() { return rate; }

    /**
     * 모니터의 모드, 그다음 기준 화면 (모니터를 빼면 모드가 먼저 비고 기준 화면이 뒤따른다). 같은 값이면 ActualRefresh 가 거른다.
     * 기준 화면은 바로 넘긴다 (구독은 메인 스레드): 미루면 그 사이 연결이 앞 기준 화면의 박자를 모니터 것으로 쓴다
     */
    private void readMonitor() {
        readDisplay();
        Monitor m = monitor.monitor();
        rate.pacesetter(m.onPacesetter(), m.sfHz());
    }

    /** 모니터(첫 Presentation 화면)의 모드. 없으면 모름 */
    private void readDisplay() {
        Display d = monitor.display();
        Display.Mode m = d == null ? null : d.getMode();
        if (m == null) { rate.display(0f, null, 0f); return; }
        rate.display(m.getRefreshRate(), Api.android12() ? m.getAlternativeRefreshRates() : null, d.getRefreshRate());
    }

    private void log() {
        String now = rate.describe();
        // 박자가 쟀을 때마다 끝자리가 오가는 것까지 남기지 않는다: 도는 주사율의 mHz 와 기준 화면만 견준다
        String key = String.format(java.util.Locale.US, "%b %.0f %.3f", rate.onMonitor(), rate.sfHz(), rate.hz());
        if (key.equals(logged)) return;
        logged = key;
        Log.i(TAG, now);
    }

    /** 메인 스레드 Choreographer 로 박자를 잰다 */
    private final class ChoreographerBeats implements ActualRefresh.Beats {
        // 박자 소식(프레임 타임라인)은 안드로이드 13 부터다. 그 아래에서는 재지 못해 적어 둔 주사율이나 모드의 것으로 요청한다
        @Override public boolean canMeasure() { return Api.android13(); }

        @Override public void measure(int generation) {
            if (!Api.android13()) return;
            if (burst != null) {
                // 재는 중이면 남은 수를 처음으로 돌린다: 기준 화면이 바뀌어 잊은 뒤에도 MIN_BEATS 번은 받아야 답이 나온다
                burst.generation = generation;
                burst.left = BEAT_BURST;
                return;
            }
            burst = new Burst(generation);
            Choreographer.getInstance().postVsyncCallback(burst);
        }
    }

    /** {@link ChoreographerBeats#measure} 가 거는 박자 소식 받기 (메인 스레드) */
    @RequiresApi(33)
    private final class Burst implements Choreographer.VsyncCallback {
        int generation;
        int left = BEAT_BURST;

        Burst(int generation) { this.generation = generation; }

        @Override public void onVsync(Choreographer.FrameData data) {
            // 박자 길이 읽기는 자체 페이서의 박자 소식과 한 곳이다
            rate.beat(generation, MediaCodecDecoderRenderer.pocketopBeatPeriodNs(data));
            if (--left > 0) {
                Choreographer.getInstance().postVsyncCallback(this);
                return;
            }
            burst = null;
            rate.measured(generation);
        }
    }
}
