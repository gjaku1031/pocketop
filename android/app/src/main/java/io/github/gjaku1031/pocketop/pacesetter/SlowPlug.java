package io.github.gjaku1031.pocketop.pacesetter;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.List;

/**
 * 60Hz 로 붙음 알림: 목표 주사율(설정 {@code monitorHz})이 60 보다 높고 모니터가 그 주사율을 내는데, 이번 꽂음이 그보다 낮게 붙었으면
 * 사용자에게 바로 한 번 알린다 ("지금 60Hz · 케이블을 다시 꽂으면 120Hz"). 연결 순간 경주가 진 것을 아무 말 없이 60 으로 두지 않는다.
 * 주사율은 붙은 뒤에 올릴 수 없다 (F-01): 할 수 있는 일은 다시 꽂기뿐이다.
 * <p>
 * 판단 ({@link #seen}):
 * <ul>
 * <li>한 꽂음(모니터 화면 id)에 한 번 정한다. 모니터가 빠지거나 다른 화면이 붙으면 새 꽂음이다. 다시 꽂아 이기면 알리지 않는다.</li>
 * <li>도는 주사율은 박자로 확인된 것만 본다 ({@link ActualRefresh#nominalHz}): DisplayManager 의 모드는 경주로 120Hz 에 붙은
 *     모니터도 60 으로 말한다 (F-39). 확인되기 전에는 기다린다.</li>
 * <li>목표가 60 이하이거나 모니터가 그 주사율을 알리지 않으면 다시 꽂아도 소용없으니 알리지 않는다 (설정 줄의 '케이블을 다시 꽂으면' 과 같은 조건).</li>
 * <li>알릴 곳(폰 화면, 그 위의 모니터 구석 알림)이 아직 없으면 꽂음이 그대로인 동안 {@value #RETRY_MS}ms 마다 다시 본다:
 *     앱을 끈 채 꽂고 나중에 켜도 켤 때 알린다.</li>
 * </ul>
 * 보이는 곳은 머리줄의 잠깐 알림이다 ({@link Host#slowPlugSaid}): 같은 글이 모니터 구석에도 뜨고 몇 초 뒤 스스로 사라진다 (결정 41).
 * 판단은 안드로이드 없이 시험한다. 운영의 듣기({@link #start})는 메인 스레드에서 도는 주사율과 모니터 module 의 바뀜을 듣는다.
 */
public final class SlowPlug {
    static final String TAG = "PocketopRefresh";
    /** 이 주사율 이하가 목표면 알리지 않는다 (설정의 60 은 경주를 끈 것) */
    static final int BASE_HZ = 60;
    /** 알릴 곳이 없을 때 다시 보는 간격 (ms) */
    static final long RETRY_MS = 3_000;

    private static SlowPlug instance;

    /**
     * 프로세스에 하나인 것. 처음 부를 때 만든다. 앱 Context 가 {@link Host} 다.
     *
     * @param c 아무 Context
     * @return 60Hz 로 붙음 알림
     */
    public static synchronized SlowPlug of(Context c) {
        if (instance == null) instance = new SlowPlug((Host) c.getApplicationContext());
        return instance;
    }

    private final Host host;
    /** 지금 꽂음 (모니터 화면 id, 없으면 -1) */
    private int plug = -1;
    /** 이 꽂음은 정했다 (알렸거나 알릴 일이 아니었다) */
    private boolean done;
    /** 운영의 듣기 (start 전에는 null) */
    private Handler main;
    private ActualRefresh rate;
    private Monitor monitor;
    private final Runnable retry = this::check;

    /**
     * 만든다. 운영은 {@link #of}, 시험은 가짜 Host 로.
     *
     * @param host 목표·모니터의 주사율을 읽고 알림을 띄우는 곳
     */
    SlowPlug(Host host) { this.host = host; }

    /**
     * 도는 주사율과 모니터 module 을 듣기 시작하고 지금 상태부터 본다 (Pocketop 을 켰을 때 이미 꽂혀 있으면 그 꽂음을 본다). 메인 스레드, 거듭 불러도 한 번.
     *
     * @param c 아무 Context
     */
    public void start(Context c) {
        if (main != null) return;
        main = new Handler(Looper.getMainLooper());
        rate = ActualRefreshFeed.of(c);
        monitor = MonitorFeed.of(c).monitor();
        rate.listen(this::check);
        monitor.listen(this::check);
        check();
    }

    /** 운영: 지금 꽂음과 확인된 주사율을 읽어 판단에 넘긴다. 알릴 곳이 없으면 다시 볼 때를 잡는다 (메인 스레드) */
    private void check() {
        main.removeCallbacks(retry);
        int id = monitor.connected() ? monitor.displayId() : -1;
        int hz = rate.onMonitor() ? Math.round(rate.nominalHz()) : 0;
        if (seen(id, hz)) main.postDelayed(retry, RETRY_MS);
    }

    /**
     * 꽂음 하나와 그 꽂음에서 박자로 확인된 주사율을 본다. 이 꽂음을 아직 정하지 않았고 주사율이 확인됐으면 정한다: 목표보다 낮게 붙었으면 알린다.
     *
     * @param plug  모니터 화면 id (모니터가 없으면 -1). 바뀌면 새 꽂음이다
     * @param nowHz 박자로 확인된 도는 주사율 (정수 Hz, 아직 모르면 0)
     * @return 알릴 일인데 알릴 곳이 없어 못 알렸으면 true: 부르는 쪽이 조금 뒤에 다시 부른다
     */
    synchronized boolean seen(int plug, int nowHz) {
        if (plug != this.plug) { this.plug = plug; done = false; }
        if (plug < 0 || done || nowHz <= 0) return false;
        int target = host.slowPlugTargetHz();
        List<Integer> rates = host.slowPlugRates();
        if (!slow(nowHz, target, rates)) {
            done = true;
            if (target > BASE_HZ && nowHz < target) Log.i(TAG, "60Hz 로 붙음 알리지 않음: 지금 " + nowHz + "Hz, 목표 " + target + "Hz 는 모니터가 알리지 않음 " + rates);
            return false;
        }
        if (!host.slowPlugSaid(nowHz, target)) return true;
        done = true;
        Log.i(TAG, "60Hz 로 붙음 알림: 지금 " + nowHz + "Hz, 목표 " + target + "Hz");
        return false;
    }

    /**
     * 알릴 일인지: 목표가 60 보다 높고, 모니터가 목표를 알리고, 지금 그보다 낮게 돈다.
     *
     * @param nowHz    박자로 확인된 도는 주사율 (정수 Hz)
     * @param targetHz 목표 주사율 (설정 {@code monitorHz})
     * @param rates    모니터가 지금 해상도에서 걸 수 있는 주사율 ({@link MonitorFeed#rates})
     * @return 다시 꽂으면 목표로 붙을 수 있는데 지금 낮으면 true
     */
    static boolean slow(int nowHz, int targetHz, List<Integer> rates) {
        return targetHz > BASE_HZ && nowHz < targetHz && rates.contains(targetHz);
    }

    /** 60Hz 로 붙음 알림이 앱에 부탁하는 일. 앱({@code PocketopApp})이 구현한다 (docs/layers.md 꼴 7) */
    public interface Host {
        /**
         * 연결 순간 경주의 목표 주사율.
         *
         * @return 설정 {@code monitorHz} (60 이면 경주를 끔)
         */
        int slowPlugTargetHz();

        /**
         * 지금 붙은 모니터가 걸 수 있는 주사율.
         *
         * @return 정수 Hz (모니터가 없으면 빈 목록)
         */
        List<Integer> slowPlugRates();

        /**
         * 머리줄에 잠깐 알린다 (모니터 구석에도 뜬다). 폰 화면이 없으면 띄우지 않는다: 모니터 구석 알림도 그 화면이 띄운다.
         *
         * @param nowHz    지금 도는 주사율 (Hz)
         * @param targetHz 다시 꽂으면 붙을 주사율 (Hz)
         * @return 띄웠으면 true, 알릴 곳이 아직 없으면 false
         */
        boolean slowPlugSaid(int nowHz, int targetHz);
    }
}
