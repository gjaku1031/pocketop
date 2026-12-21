package io.github.gjaku1031.pocketop.input;

import android.hardware.SyncFence;
import android.os.Handler;
import android.util.Log;
import android.view.SurfaceControl;

import androidx.annotation.RequiresApi;

import io.github.gjaku1031.pocketop.capability.Api;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 마우스 지연 재기의 기기 쪽 (디버그 명령 {@code debug mouse lag}): 커서 갱신이 모니터에 표시된 시각을 받아
 * {@link MouseLag} 에 넘기고, 기록을 정해진 시간 뒤에 끝내 파일로 쓴다. 무엇을 언제 적는지는 {@link MouseLag} 가 정한다.
 * <p>
 * 커서 레이어의 자리를 옮기는 그 트랜잭션에 싣는다 ({@link #forLayer}). 안드로이드 15 부터는 트랜잭션의 완료 소식
 *     ({@code Transaction.addTransactionCompletedListener})이 주는 그 합성의 present fence: 버퍼를 갈아 끼우지 않아, 문라이트의
 *     시계가 같은 레이어의 버퍼를 프레임마다 갈아 끼우는 동안에도 서로 fence 를 빼앗지 않고, 재는 트랜잭션도 운영처럼 자리만 옮긴다.
 *     소식은 그 합성이 집힌 시각도 준다: 자리마다 재면({@code stats}) 같은 값끼리가 한 합성이라 박자마다 실제로 나간 자리를 안다.
 *     그 전이거나 {@code debug mouse probe swap} 이면 커서 레이어의 버퍼를 같은 그림의 다음 장으로 갈아 끼운 release fence.
 * 커서를 모니터 창에 그리는 길(오버레이)은 재지 않는다: 그 길로 커서를 그리던 모니터 터미널은 걷어 냈다.
 * 메인 스레드에서 부른다. fence 는 SurfaceFlinger 의 스레드로 오고, 신호를 기다리는 일은 제 스레드(pocketop-mouse-lag)가 한다.
 * 안드로이드 13 부터다 (release fence 를 받는 공개 API).
 */
@RequiresApi(33)
@NotShown("디버그 인텐트의 답과 로그")
public final class MouseLagProbe {
    private static final String TAG = "Pocketop";   // 폰 화면(PocketopActivity)과 같은 태그
    /** 기록 파일 (앱 files 폴더 아래). tools/debug/mouse-lag.sh 가 받아 간다 */
    public static final String FILE = "mouse-lag.tsv";
    /** 기록을 멈춘 뒤 마지막 fence 들을 기다리는 시간 */
    private static final long SETTLE_MS = 400;
    /** fence 하나가 신호되기를 기다리는 한도. 보통 두세 박자 안에 신호된다 */
    private static final Duration FENCE_WAIT = Duration.ofMillis(200);

    private final MouseLag lag;
    private final Handler main;
    private final File out;
    /** 한 줄로 서는 스레드 하나. 재지 않는 동안은 없다 (10초 쉬면 끝난다): Activity 가 다시 만들어질 때마다 스레드가 남지 않게 */
    private final ExecutorService fences = new ThreadPoolExecutor(0, 1, 10, TimeUnit.SECONDS, new LinkedBlockingQueue<>(),
            r -> new Thread(r, "pocketop-mouse-lag"));
    /** 기록 번호: 새 기록을 시작하면 앞 기록의 끝내기 예약은 아무 일도 하지 않는다 */
    private int run;
    /** 커서 레이어의 표시 시각을 받는 길 (디버그 {@code debug mouse probe …}) */
    public enum Way {
        /** 트랜잭션 완료 소식, 커서 레이어로 나간 자리마다 (안드로이드 15 부터의 기본) */
        STATS("트랜잭션 완료 소식 (자리마다)"),
        /** 트랜잭션 완료 소식, 8.4ms 에 하나: 자리마다 재는 것이 결과를 바꾸는지 견줄 때 */
        SPARSE("트랜잭션 완료 소식 (8.4ms 에 하나)"),
        /** 커서 레이어의 버퍼 갈아 끼우기 (안드로이드 14 까지의 기본) */
        SWAP("버퍼 갈아 끼우기");

        final String label;
        Way(String label) { this.label = label; }
    }

    private Way way = Api.android15() ? Way.STATS : Way.SWAP;

    /**
     * 기기 쪽 재기를 만든다. 받는 길은 안드로이드 15 부터 {@link Way#STATS}, 그 아래는 {@link Way#SWAP}.
     *
     * @param lag      기록하는 곳
     * @param main     메인 스레드 (기록을 끝내는 예약)
     * @param filesDir 기록 파일을 둘 앱 files/
     */
    public MouseLagProbe(MouseLag lag, Handler main, File filesDir) {
        this.lag = lag;
        this.main = main;
        out = new File(filesDir, FILE);
    }

    /**
     * 정해진 시간 동안 기록한다 (하던 기록은 버린다). 메인 스레드.
     *
     * @param seconds    기록할 시간 (초)
     * @param conditions 기록 머리에 적을 조건 한 줄
     * @param done       끝나면 파일을 쓰고 요약 한 줄을 받는 것
     */
    public void start(int seconds, String conditions, Consumer<String> done) {
        int mine = ++run;
        // 앞 기록의 파일이 새 기록의 것으로 읽히지 않게
        if (out.exists() && !out.delete()) Log.w(TAG, "mouse lag: 앞 기록 파일을 지우지 못함");
        lag.probeGap(way == Way.STATS ? 0 : MouseLag.PROBE_GAP_NS);
        lag.start(conditions);
        main.postDelayed(() -> {
            if (mine != run) return;
            lag.stop();
            main.postDelayed(() -> { if (mine == run) finish(done); }, SETTLE_MS);
        }, seconds * 1000L);
    }

    private void finish(Consumer<String> done) {
        MouseLag.Result r = lag.finish();
        try {
            fences.execute(() -> {
                String line;
                try {
                    Files.write(out.toPath(), r.tsv(), StandardCharsets.UTF_8);
                    line = r.summary() + " | 기록 files/" + FILE;
                } catch (java.io.IOException | RuntimeException e) {
                    line = r.summary() + " | 기록 파일을 쓰지 못함: " + e;
                }
                String answer = line;
                main.post(() -> done.accept(answer));
            });
        } catch (RejectedExecutionException e) {
            done.accept(r.summary() + " | 기록 파일을 쓰지 못함: 스레드가 끝났다");
        }
    }

    /**
     * 디버그 {@code debug mouse probe stats|sparse|swap}: 커서 레이어의 표시 시각을 받는 길을 바꾼다. Pocketop 을 다시 띄우면 안드로이드 15 부터 stats.
     *
     * @param to 새 길 (안드로이드 15 아래에서는 {@link Way#SWAP} 만)
     * @return 답 한 줄
     */
    public String probe(Way to) {
        if (to != Way.SWAP && !Api.android15())
            return "실패: 트랜잭션 완료 소식은 안드로이드 15 부터 — 버퍼 갈아 끼우기로 잰다";
        way = to;
        return "커서 레이어의 표시 시각: " + method() + " (다음 기록부터)";
    }

    /** @return 기록 머리의 조건에 적을 표시 시각을 받는 길 (사람이 읽는 이름) */
    public String method() { return way.label; }

    /**
     * 자리를 옮기는 트랜잭션에 같이 싣는 표시 시각 재기 (마우스 지연 재기). 자리와 한 트랜잭션이라 같은 합성에 집힌다.
     * 커서 레이어({@code ui.BufferLayer#place})가 받는다: 재는 쪽(입력)이 꼴을 정하고 그리는 쪽(화면)이 따른다
     */
    public interface Mark {
        /**
         * t 에 싣는다. swap 은 이 레이어의 버퍼를 같은 그림의 다음 장으로 갈아 끼우는 것이다: 받는 쪽을 주면 그 장이 표시된 fence 를
         * 준다 (SurfaceFlinger 의 스레드에서, 한 번. 받은 쪽이 닫는다). 갈아 끼우지 않고 트랜잭션의 완료 소식만 달아도 된다
         *
         * @param t    자리를 옮기는 트랜잭션
         * @param swap 버퍼를 갈아 끼우는 길 (받는 쪽에 그 장의 표시 fence 를 준다)
         */
        void into(SurfaceControl.Transaction t, Consumer<Consumer<SyncFence>> swap);
    }

    /**
     * 커서 레이어가 지금 자리를 옮긴다: 그 트랜잭션에 함께 실을 표시 시각 재기. 재지 않는 이동이면 null
     * (기록 중이 아니다, 마우스 이동을 처리하는 중이 아니다, 표본을 건너뛴다)
     *
     * @return 실을 재기, 재지 않으면 null
     */
    public Mark forLayer() {
        if (!lag.pending()) return null;
        int id = lag.applied(MouseLag.LAYER);
        if (id < 0) return null;
        if (way != Way.SWAP) {
            return (t, swap) -> {
                if (Api.android15()) completed(t, id);
            };
        }
        Consumer<SyncFence> r = receiver(id);
        return (t, swap) -> swap.accept(r);
    }

    /**
     * 트랜잭션 t 가 든 합성이 표시된 시각을 표본 id 에: 완료 소식은 그 합성 뒤에 오고, 소식의 present fence 가 그 합성이 화면에
     * 나간 vsync 에 신호된다. 집힌 시각은 그 합성을 SurfaceFlinger 가 시작한 때라, 같은 합성의 트랜잭션은 같은 값을 받는다.
     * 그 레이어에 올릴 버퍼가 없는 동안 온 자리 트랜잭션은 fence 도 집힌 시각도 없이 "끝났다" 고만 온다 (문라이트 시계가 커서
     * 레이어의 버퍼를 프레임마다 갈아 끼울 때, 앞 합성이 집힌 뒤부터 그 갈아 끼우기까지 — 12-01 실측 13%, F-31): 분석이 뒤의 합성에 넣는다.
     * 소식은 fence 를 기다리는 스레드로 받는다 (기다리는 일이 그 스레드에서 한 줄로 선다)
     */
    @RequiresApi(35)
    private void completed(SurfaceControl.Transaction t, int id) {
        t.addTransactionCompletedListener(fences, done -> {
            long ack = System.nanoTime(), latch = done.getLatchTimeNanos();
            long shown = signalTime(done.getPresentFence());
            lag.shown(id, shown, latch, ack, state(shown));
        });
    }

    /** 표본 id 의 fence 를 받아, 신호된 시각을 기록에 넘기는 곳 (fence 는 SurfaceFlinger 의 스레드로 온다) */
    private Consumer<SyncFence> receiver(int id) {
        return fence -> {
            try {
                fences.execute(() -> {
                    long shown = signalTime(fence);
                    lag.shown(id, shown, 0, 0, state(shown));
                });
            } catch (RejectedExecutionException e) {
                if (fence != null) fence.close();
            }
        };
    }

    /** {@link #signalTime} 이 시각 대신 주는 값: fence 없음(표시되지 않고 버려진 버퍼) · 닫힌 fence · 기다려도 신호되지 않음 · 읽다 실패 */
    private static final long NO_FENCE = -1, INVALID_FENCE = -2, PENDING_FENCE = -3, FENCE_FAILED = -4;

    /** fence 가 신호된 시각 (ns). 받지 못했으면 위의 음수 가운데 하나. fence 는 닫는다 */
    private static long signalTime(SyncFence fence) {
        if (fence == null) return NO_FENCE;
        try {
            if (!fence.isValid()) return INVALID_FENCE;
            fence.await(FENCE_WAIT);
            long t = fence.getSignalTime();
            if (t == SyncFence.SIGNAL_TIME_PENDING) return PENDING_FENCE;
            return t == SyncFence.SIGNAL_TIME_INVALID || t <= 0 ? INVALID_FENCE : t;
        } catch (RuntimeException e) {
            return FENCE_FAILED;
        } finally {
            fence.close();
        }
    }

    /** {@link #signalTime} 의 답을 기록의 fence 칸으로 */
    private static char state(long shown) {
        if (shown > 0) return MouseLag.FENCE_OK;
        if (shown == NO_FENCE) return MouseLag.FENCE_NONE;
        if (shown == INVALID_FENCE) return MouseLag.FENCE_INVALID;
        return shown == PENDING_FENCE ? MouseLag.FENCE_PENDING : MouseLag.FENCE_ERROR;
    }
}
