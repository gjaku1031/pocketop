package io.github.gjaku1031.pocketop.moonlight;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.capability.Api;
import io.github.gjaku1031.pocketop.pacesetter.ActualRefresh;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.hardware.input.InputManager;
import android.net.ConnectivityManager;
import android.net.IpPrefix;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.OsConstants;
import android.util.Log;
import android.view.PixelCopy;
import android.view.Surface;

import com.limelight.binding.crypto.AndroidCryptoProvider;
import com.limelight.binding.input.KeyboardTranslator;
import com.limelight.binding.video.CrashListener;
import com.limelight.binding.video.MediaCodecDecoderRenderer;
import com.limelight.binding.video.MediaCodecHelper;
import com.limelight.binding.video.PerfOverlayListener;
import com.limelight.nvstream.NvConnection;
import com.limelight.nvstream.NvConnectionListener;
import com.limelight.nvstream.StreamConfiguration;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.HostHttpResponseException;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.http.PairingManager;
import com.limelight.nvstream.input.KeyboardPacket;
import com.limelight.nvstream.jni.MoonBridge;
import com.limelight.preferences.PreferenceConfiguration;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * {@link MoonlightStream} 이 시키는 일을 상류 코드(모듈 {@code :moonlight}: NvConnection·MediaCodecDecoderRenderer·NvHTTP)와
 * 안드로이드로 한다 (#84). 앱 Context 만 쓴다: Activity 가 없어도 연결이 이어진다.
 * <p>
 * 스레드: 공개 메서드와 {@link MoonlightStream} 으로 가는 콜백은 메인 스레드. 연결 준비·멈추기·PC 세션 끝내기는
 * 한 줄로 선 일꾼 스레드({@code deck-moonlight})가 차례로 해서, 앞 연결이 다 멈춘 뒤에 다음 연결이 시작된다.
 * 상류의 콜백은 상류·네이티브 스레드에서 오므로 메인으로 넘긴다.
 * <p>
 * 로그: 태그 {@value #TAG}. 상류 Java 는 {@code com.limelight.LimeLog}, 네이티브는 {@code moonlight-common-c}.
 * <p>
 * 입력(#85)은 {@link Link#conn} 의 send* 로 보낸다. 언제 무엇을 보낼지는 {@link StreamInput} 이 정하고 여기는 보내기만 한다.
 * <p>
 * 소리(#86)는 {@link StreamAudio} 가 폰에서 낸다 (PC 스피커에서는 끈다). 뒤 이슈가 붙일 자리: PC 찾기(#88)는 {@link #setMulticast} 를 쓴다.
 */
public final class AndroidStreamEngine implements MoonlightStream.Engine {
    public static final String TAG = "DeckMoonlight";
    private static final String PREFS = "moonlight";
    /** 디코더가 1초마다 주는 통계 가운데 몇 번에 한 번 로그로 남길지 (10초마다) */
    private static final int STATS_EVERY = 10;
    /** 붙은 뒤 이 초 동안은 1초마다 스트림 PC 의 프레임 간격을 본다 (#270, Link.checkStreamRateEarly) */
    private static final int EARLY_RATE_SECONDS = 30;
    /** 프레임마다의 기록을 남기는 파일 (files/ 아래). 디버그 인텐트 frames 가 덮어쓴다 (#135) */
    private static final String FRAMES_FILE = "moonlight/frames.csv", KEYTIME_FILE = "moonlight/keytime.csv";
    /** 문라이트 기록 폴더 (#340·#65, files/ 아래, {@link StreamLog}). MCP {@code log_read moonlight_file} 이 읽는다 */
    static final String STREAM_LOG = "moonlight/log";

    /** 어제와 오늘의 문라이트 기록 파일. 문제 보고는 여기서 {@code LogPick.stream} 이 아는 줄만 담는다 (#29) */
    public static List<File> recentLogs(File files) { return StreamLog.lastTwoDays(new File(files, STREAM_LOG), System.currentTimeMillis()); }
    /**
     * 기다림의 상한. 상류의 pair·launch·resume·cancel 요청은 읽기 시간 제한이 없어, PC 가 답하지 않으면 끝나지 않는다.
     * 페어링은 사용자가 PC 까지 가서 PIN 을 넣을 시간, 연결은 Apollo 가 가상 디스플레이를 만들고 앱을 띄울 시간을 준다
     */
    private static final long PAIR_TIMEOUT_MS = 5 * 60_000, CONNECT_TIMEOUT_MS = 30_000, QUIT_TIMEOUT_MS = 10_000;

    private final Context app;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "deck-moonlight");
        t.setDaemon(true);
        return t;
    });

    /**
     * 10초마다의 통계 로그를 쓰는 스레드 (#217). 그 소식(onPerfUpdate)은 디코더의 입력 스레드에서 온다: 거기서 요약을 만들고
     * 로그를 쓰면 그동안 받은 프레임이 디코더에 늦게 들어간다 (12-01 실기: 10.1초마다 한 장이 20~38ms 늦게 들어갔다, F-33)
     */
    private final ExecutorService statsLog = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "deck-moonlight-stats");
        t.setDaemon(true);
        return t;
    });

    /** 문라이트 기록 파일에 쓰는 스레드 (#340): 로그를 부르는 스레드(메인·디코더·통계)가 디스크를 기다리지 않게 */
    private final ExecutorService fileLog = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "deck-moonlight-file");
        t.setDaemon(true);
        return t;
    });
    private final StreamLog file;
    /** 기록에서 PC 이름과 주소를 가린다 (#65) */
    private final StreamNames names = new StreamNames();

    /**
     * 스트림 PC 클립보드로 보내는 스레드 (#87). 연결 일꾼(worker)과 따로: 연결 준비(최대 30초)에 막혀 늦지 않고,
     * PC 가 답하지 않아도 다음 연결을 막지 않는다. 한 줄로 서서 보낸 순서대로 닿는다.
     * PC 클립보드 가져오기(#394)도 같은 줄에 선다: 포커스를 얻어 폰 글을 보낸 뒤 가져오면, 폰 글이 먼저 PC 에 닿아 가져온 글이
     * 그 글이다 (PC 의 예전 글이 폰 글을 덮지 않게)
     */
    private final ExecutorService clipboard = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "deck-moonlight-clip");
        t.setDaemon(true);
        return t;
    });

    /**
     * 진행 중인 PC 클립보드 가져오기 (#394). Apollo 는 스트림이 붙어 있는 기기에만 클립보드를 주므로, 연결 멈추기가
     * 이것이 끝나기를 {@link #CLIP_PULL_WAIT_MS} 까지 기다린다. 없으면 null
     */
    private volatile Future<?> clipPull;
    /** 가져오기가 시작됐다 (줄 앞의 보내기를 기다리는 중이 아님). 기다림 시간 초과 로그가 둘을 나눈다 */
    private volatile boolean clipPullRunning;
    private static final long CLIP_PULL_WAIT_MS = 2_000;

    /** 지금 연결 (맺는 중 포함). 메인 스레드에서만 바꾼다 */
    private Link link;
    /** 진행 중인 페어링. 메인 스레드에서만 바꾼다 */
    private PairJob pairing;
    private Surface surface;
    /**
     * 기준 화면이 모니터가 아니면 그 까닭 한 줄, 모니터면 null (#217, ADR-0025). 자체 페이서와 스트림 주사율은 박자가 모니터 vsync
     * 라는 전제로 돈다: 아니면 박자를 모니터 주사율로 쓰지 않고 로그로 알린다
     */
    private final Supplier<String> offMonitor;
    /**
     * 모니터의 도는 주사율 (#408, 기준 화면 옆의 module). 연결의 화면 박자로 읽고, 스트림이 붙은 동안 디코더의 박자 스레드가
     * 박자 소식을 넣는다 (다음 연결이 쓴다)
     */
    private final ActualRefresh rate;
    /** 마지막으로 끝난 연결의 요약 (stats 가 보여 준다) */
    private String lastEnd = "";

    private AndroidCryptoProvider crypto;
    /** 키 변환 표. 처음 키를 보낼 때 만든다 (메인 스레드) */
    private StreamKeys keys;
    private String glRenderer;
    private WifiManager.WifiLock lowLatencyLock;
    private WifiManager.MulticastLock multicastLock;

    /**
     * @param offMonitor 기준 화면이 모니터가 아니면 그 까닭 한 줄, 모니터면 null (운영: 기준 화면 상태)
     * @param rate 모니터의 도는 주사율 (운영: {@code ActualRefreshFeed.of})
     */
    public AndroidStreamEngine(Context app, Supplier<String> offMonitor, ActualRefresh rate) {
        this.app = app.getApplicationContext();
        this.prefs = this.app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.offMonitor = offMonitor;
        this.rate = rate;
        this.file = new StreamLog(new File(this.app.getFilesDir(), STREAM_LOG), StreamLog.MAX_DAY_BYTES, System::currentTimeMillis, fileLog);
        // 예전 판의 기록에는 PC 이름과 주소가 그대로 있다
        fileLog.execute(() -> {
            for (String old : new String[]{"stream.log", "stream.log.1"}) {
                File f = new File(this.app.getFilesDir(), "moonlight/" + old);
                if (f.exists() && !f.delete()) Log.w(TAG, "예전 기록 파일을 지우지 못함: " + old);
            }
        });
    }

    // ================= MoonlightStream.Engine =================
    @Override public void erase() {
        worker.execute(() -> {
            synchronized (this) {
                crypto = null;   // 읽어 둔 키
                for (String key : new String[]{"client.crt", "client.key"}) {
                    File f = new File(app.getFilesDir(), "moonlight/" + key);
                    if (f.exists() && !f.delete()) Log.w(TAG, "페어링 키를 지우지 못함: " + key);
                }
            }
        });
        fileLog.execute(() -> {
            try { io.github.gjaku1031.pocketop.guest.Trees.removeTree(new File(app.getFilesDir(), STREAM_LOG)); } catch (java.io.IOException e) { Log.w(TAG, "기록 파일을 지우지 못함", e); }
            for (String f : new String[]{FRAMES_FILE, KEYTIME_FILE}) new File(app.getFilesDir(), f).delete();
        });
    }

    @Override public void connect(StreamPc pc, StreamSettings settings, MoonlightStream.Events events) {
        disconnect();
        names.learn(pc);
        names.learnApp(settings.app);
        // 모니터가 실제로 도는 주사율 (#270, F-39: Display 의 60.000004 가 아니다). 스트림이 연결을 시작할 때 읽은 값
        Link l = new Link(pc, settings, events, settings.monitorHz > 0 ? settings.monitorHz : (float) rate.hz());
        link = l;
        acquireWifiLock();
        main.postDelayed(l.timeout, CONNECT_TIMEOUT_MS);
        // 디코더 고르기는 코덱을 만들어 보느라 수십 ms 걸려 메인 스레드에서 하지 않는다
        worker.execute(() -> {
            String failure;
            try {
                l.prepare();
                main.post(() -> start(l));
                return;
            } catch (Refused e) {
                failure = e.getMessage();
            } catch (HostHttpResponseException e) {
                warn("연결 준비: PC 가 거절함 — " + text(e));
                failure = StreamFailure.http(e.getErrorCode());
            } catch (Exception e) {
                error("연결 준비 실패", e);
                failure = Texts.get(R.string.stream_connect_failed, StreamFailure.text(e));   // 예외 글은 로그에만 (#282)
            } catch (LinkageError e) {
                error("연결 준비 실패", e);
                failure = Texts.get(R.string.stream_connect_failed, StreamFailure.Reason.OTHER.text());
            }
            String why = failure;
            main.post(() -> end(l, why));
        });
    }

    private void start(Link l) {
        if (link != l) return;   // 준비하는 사이에 끊었다: 시작한 것이 없어 정리할 것도 없다
        // 디코더 렌더 루프의 화면 박자는 지금 박자로 확인된 도는 주사율 (#406·#408): 맺는 동안(최대 30초) 모니터를 다시 꽂아 주사율이
        // 바뀌었으면 연결을 시작할 때 읽은 값은 옛것이다. 확인되지 않았으면(뽑았다·다시 꽂고 아직 못 쟀다: 모드의 60 일 수 있다, F-39)
        // 연결의 값을 그대로 쓴다 — 연결을 시작할 때 박자로 정한 값을 확인 안 된 모드 값으로 덮지 않는다
        double now = rate.confirmedHz();
        float hz = now > 0 ? (float) now : l.monitorHz;
        l.decoder.deckSetRenderTarget(surface, hz);
        // 1% 는 도는 주사율의 이름 주사율 폭(MonitorRate.TOLERANCE_PART)과 같다: 같은 주사율 안의 mHz 차이(잰 박자의 끝자리)는
        // 남기지 않고, 주사율 갈래가 바뀐 것(60 ↔ 120)만 폰에서 볼 수 있게 한 줄 (디코더 준비 줄의 모니터 Hz 는 연결의 값이다)
        if (Math.abs(hz - l.monitorHz) > l.monitorHz / 100) {
            info(String.format(Locale.US, "디코더 화면 박자: 지금 도는 %.3fHz (연결을 시작할 때는 %.3fHz)", hz, l.monitorHz));
        }
        keys();   // 키 변환 표를 미리 만든다: 붙은 키보드마다 배열을 묻느라 수십 ms 걸려, 첫 키에서 하면 그 키가 늦는다
        l.started = true;
        l.conn.start(l.audio, l.decoder, l);
    }

    @Override public void disconnect() {
        Link l = link;
        if (l == null) return;
        link = null;
        teardown(l, "끊음");
    }

    @Override public void setSurface(Object s, float hz) {
        surface = (Surface) s;
        Link l = link;
        if (l == null || !l.started) return;
        long t0 = SystemClock.uptimeMillis();
        if (s != null) l.swapAt = t0;
        boolean ok = l.decoder.deckSetRenderTarget(surface, hz);
        // 걸린 시간 = 메인 스레드가 멈춰 있던 시간 (옛 디코더 놓기 + 새 디코더 만들기). 새 화면에 첫 장이 뜨는 시각은 onFirstFrame 이 남긴다
        long ms = SystemClock.uptimeMillis() - t0;
        info(s == null ? "Surface 사라짐: 디코더만 내림 (" + ms + "ms)" : "Surface 생김: 디코더를 다시 붙임 (" + hz + "Hz, " + ms + "ms)");
        if (!ok) end(l, Texts.get(R.string.stream_decoder_failed));
    }

    @Override public void pair(StreamPc.Endpoint e, String pin, MoonlightStream.PairResult result) {
        cancelPair();
        names.learn(e);
        PairJob job = new PairJob(result);
        pairing = job;
        main.postDelayed(job.timeout, PAIR_TIMEOUT_MS);
        // 일꾼 스레드를 쓰지 않는다: 사용자가 PC 에서 PIN 을 넣을 때까지 응답이 오지 않아(읽기 시간 제한 없음) 뒤의 일을 막는다
        Thread t = new Thread(() -> {
            try {
                NvHTTP http = new NvHTTP(new ComputerDetails.AddressTuple(e.address, e.port), 0, uniqueId(), null, crypto());
                // 순서가 중요하다: 여기는 http 를 쓰고 cancelled 를 읽고, 그만두는 쪽은 cancelled 를 쓰고 http 를 읽는다. 둘 중 하나는 반드시 본다
                job.http = http;
                if (job.cancelled) return;
                String info = http.getServerInfo(true);
                ComputerDetails d = http.getComputerDetails(info);
                info("페어링 시작: " + e.address + " — PC 에서 PIN 입력을 기다림");
                PairingManager pm = http.getPairingManager();
                PairingManager.PairState st = pm.pair(info, pin, null);
                if (st != PairingManager.PairState.PAIRED) {
                    main.post(() -> finishPair(job, null, pairText(st)));
                    return;
                }
                // Apollo 만 serverinfo 에 기기 권한(Permission)을 준다 (상류 NvHTTP.getComputerDetails 가 읽음, 없으면 0)
                boolean apollo = info.contains("<Permission>");
                StreamPc pc = new StreamPc(e.address, e.port, d.httpsPort, d.name, d.uuid, pm.getPairedCert().getEncoded(), apollo);
                main.post(() -> finishPair(job, pc, null));
            } catch (Exception ex) {
                if (!job.cancelled) warn("페어링 실패", ex);
                main.post(() -> finishPair(job, null, StreamFailure.text(ex)));   // 예외 글은 위 로그에만 (#282)
            }
        }, "deck-moonlight-pair");
        t.setDaemon(true);
        t.start();
    }

    @Override public void cancelPair() {
        PairJob job = pairing;
        if (job == null) return;
        pairing = null;
        job.done = true;
        main.removeCallbacks(job.timeout);
        info("페어링 그만둠: PC 를 기다리던 요청을 끊음");
        job.cancel();
    }

    /** 페어링이 끝났다 (pc 가 있으면 성공, 없으면 why 로 실패). 이미 끝났거나 그만둔 페어링의 늦은 소식은 버린다 */
    private void finishPair(PairJob job, StreamPc pc, String why) {
        if (job.done) return;
        job.done = true;
        main.removeCallbacks(job.timeout);
        if (pairing == job) pairing = null;
        if (pc != null) {
            names.learn(pc);
            info("페어링됨: " + pc);
            job.result.paired(pc);
            return;
        }
        warn("페어링 실패: " + why);
        job.cancel();   // 시간 초과면 아직 PC 를 기다리는 요청이 있다 (이미 끝난 요청이면 아무 일도 없다)
        job.result.failed(why);
    }

    /** 진행 중인 페어링 하나 */
    private final class PairJob {
        final MoonlightStream.PairResult result;
        /** 요청을 끊을 때 쓴다. 페어링 스레드가 만들자마자 채운다 */
        volatile NvHTTP http;
        /** 그만두기로 했다 (페어링 스레드가 본다) */
        volatile boolean cancelled;
        /** 결과를 이미 냈거나 그만뒀다 (메인 스레드) */
        boolean done;
        final Runnable timeout = () -> finishPair(this, null,
                Texts.get(R.string.stream_pair_timeout, PAIR_TIMEOUT_MS / 60_000));

        PairJob(MoonlightStream.PairResult result) { this.result = result; }

        void cancel() {
            cancelled = true;
            cancelRequests(http);
        }
    }

    /** 그 NvHTTP 의 진행 중인 요청을 끊는다. 소켓을 닫는 일이라 메인 스레드 밖에서 한다 */
    private static void cancelRequests(NvHTTP http) {
        if (http == null) return;
        Thread t = new Thread(http::deckCancelAll, "deck-moonlight-cancel");
        t.setDaemon(true);
        t.start();
    }

    @Override public void quit(StreamPc pc, MoonlightStream.QuitResult result) {
        // 일꾼 스레드 뒤에 선다: 앞에서 끊은 연결이 다 멈춘 뒤에 PC 세션을 끝낸다.
        // 요청 자체는 따로 스레드에서 시간 제한을 두고 한다: cancel 요청은 읽기 시간 제한이 없어, PC 가 답하지 않으면
        // 일꾼 스레드(다음 연결의 준비·멈추기)까지 함께 막힌다
        names.learn(pc);
        onWorker("PC 세션 끝내기", () -> {
            AtomicBoolean done = new AtomicBoolean();
            AtomicReference<NvHTTP> pending = new AtomicReference<>();
            // ended: 실행 중이던 PC 세션을 이 요청이 끝냈다 (MoonlightStream.QuitResult)
            BiConsumer<String, Boolean> finish = (msg, ended) -> {
                if (!done.compareAndSet(false, true)) return;
                info(msg + (ended ? " (실행 중이던 PC 세션을 끝냄)" : ""));
                main.post(() -> result.done(msg, ended));
            };
            Thread t = new Thread(() -> {
                String msg;
                boolean ended = false;
                try {
                    // 주소가 여럿이면 답하는 가까운 주소로 (#285): 연결과 같은 차례로 두드린다
                    StreamPc at = nearest(pc);
                    NvHTTP http = new NvHTTP(new ComputerDetails.AddressTuple(at.address, at.httpPort), at.httpsPort, uniqueId(), certOf(pc), crypto());
                    pending.set(http);
                    // 끝내기 전에 PC 세션이 있었는지 본다 (#142): Apollo 의 cancel 은 끝낼 것이 없어도 성공이라 답한다.
                    // 있던 것을 Deck 이 끝냈으면 그 뒤의 "PC 세션 없음" 은 Apollo 가 다시 뜬 증거가 아니다. 판단은 상류
                    // NvConnection.startApp 이 resume 을 고르는 조건과 같다
                    String info = http.getServerInfo(true);
                    String runningUuid = http.getCurrentGameUUID(info);
                    boolean running = http.getCurrentGame(info) != 0 || (runningUuid != null && !runningUuid.isEmpty());
                    boolean ok = http.quitApp();
                    ended = running && ok;
                    msg = ok ? Texts.get(R.string.stream_session_ended, pc.name) : Texts.get(R.string.stream_session_not_ended, pc.name);
                } catch (HostHttpResponseException ex) {
                    // 599: 상류가 "다른 기기가 시작한 세션" 을 알리려고 만드는 코드 (NvHTTP.quitApp)
                    if (ex.getErrorCode() != 599) warn("PC 세션 끝내기: PC 가 거절함 — " + text(ex));
                    msg = ex.getErrorCode() == 599 ? Texts.get(R.string.stream_session_not_ours)
                            : Texts.get(R.string.stream_session_failed, StreamFailure.http(ex.getErrorCode()));
                } catch (Exception ex) {
                    warn("PC 세션 끝내기 실패", ex);
                    msg = Texts.get(R.string.stream_session_failed, StreamFailure.text(ex));
                }
                finish.accept(msg, ended);
            }, "deck-moonlight-quit");
            t.setDaemon(true);
            t.start();
            main.postDelayed(() -> {
                if (done.get()) return;
                finish.accept(Texts.get(R.string.stream_session_timeout, pc.name, QUIT_TIMEOUT_MS / 1000), false);
                cancelRequests(pending.get());
            }, QUIT_TIMEOUT_MS);
        });
    }

    /** 일꾼 스레드에 일을 준다. 예외는 밖으로 내보내지 않는다: 잡히지 않으면 프로세스가 죽고 세션이 같이 끊긴다 */
    private void onWorker(@NotShown("로그의 일 이름") String what, Runnable r) {
        worker.execute(() -> {
            try {
                r.run();
            } catch (RuntimeException | LinkageError e) {
                error(what + " 중 오류", e);
            }
        });
    }

    @Override public void sendClipboard(String text, Runnable delivered) {
        Link l = link;
        if (l == null || l.connectedAt == 0 || text == null) return;
        StreamPc pc = l.pc;
        // 클립보드 받기는 Apollo 만 한다 (Sunshine 은 404 를 200 으로 감싸 준다, 상류 NvHTTP.sendClipboard)
        if (!pc.apollo) { info("PC 클립보드: Apollo 가 아니라 보내지 않음 (" + text.length() + "자)"); return; }
        clipboard.execute(() -> {
            try {
                NvHTTP http = new NvHTTP(new ComputerDetails.AddressTuple(pc.address, pc.httpPort), pc.httpsPort, uniqueId(), certOf(pc), crypto());
                boolean ok = http.sendClipboard(text);
                // 글 내용은 쓰지 않는다: 길이만 (#87)
                if (ok) { info("폰 클립보드 → PC " + text.length() + "자"); main.post(delivered); }
                else warn("PC 클립보드: PC 가 받지 않음 (" + text.length() + "자, Apollo 에서 이 기기의 클립보드 권한을 확인)");
            } catch (Exception e) {
                warn("PC 클립보드 보내기 실패 (" + text.length() + "자): " + e.getClass().getSimpleName());
            }
        });
    }

    @NotShown("로그에만 나가는 글")
    @Override public void pullClipboard(MoonlightStream.PcClipboard to) {
        Link l = link;
        if (l == null || l.connectedAt == 0) { to.skipped("PC 클립보드: 붙어 있지 않아 가져오지 않음"); return; }
        StreamPc pc = l.pc;
        clipPull = clipboard.submit(() -> {
            clipPullRunning = true;
            String text = null, why = null;
            try {
                // 받은 글 크기는 여기서 자르지 못한다: 상류 NvHTTP 가 응답을 통째로 글로 읽는다. 1 MiB 상한은 ClipRelay 가 본다
                NvHTTP http = new NvHTTP(new ComputerDetails.AddressTuple(pc.address, pc.httpPort), pc.httpsPort, uniqueId(), certOf(pc), crypto());
                text = http.getClipboard();
            } catch (HostHttpResponseException e) {
                // Apollo nvhttp getClipboard: 401 = 이 기기에 clipboard_read 권한 없음, 403 = 스트림이 붙어 있지 않음
                int code = e.getErrorCode();
                why = code == 401 ? "PC 클립보드: 이 기기에 clipboard_read 권한이 없어 PC 가 주지 않음 (Apollo 의 기기 권한에서 켠다)"
                        : code == 403 ? "PC 클립보드: 스트림이 끊긴 뒤라 PC 가 주지 않음 (HTTP 403)"
                        : "PC 클립보드: PC 가 주지 않음 (HTTP " + code + ")";
            } catch (Exception e) {
                // 예외 글에는 요청 주소(기기 id 포함)가 들어 있어 이름만 쓴다
                warn("PC 클립보드 가져오기 실패: " + e.getClass().getSimpleName());
                why = "PC 클립보드: 가져오지 못함 (까닭은 DeckMoonlight 로그)";
            } catch (Throwable e) {
                // 너무 큰 글(OutOfMemoryError) 등: 일꾼 스레드에서 삼키고 한 줄만 남긴다
                warn("PC 클립보드 받기 중 오류: " + e.getClass().getSimpleName());
                why = "PC 클립보드: 받다가 오류 (까닭은 DeckMoonlight 로그)";
            } finally {
                clipPullRunning = false;
            }
            String got = text, w = why;
            main.post(() -> { if (w == null) to.got(got == null ? "" : got); else to.skipped(w); });
        });
    }

    /** 진행 중인 PC 클립보드 가져오기가 끝나기를 기다린다 (#394, 일꾼 스레드에서 연결을 멈추기 전에) */
    private void awaitClipPull() {
        Future<?> f = clipPull;
        if (f == null || f.isDone()) return;
        long t0 = SystemClock.uptimeMillis();
        try {
            f.get(CLIP_PULL_WAIT_MS, TimeUnit.MILLISECONDS);
            info("PC 클립보드 가져오기를 기다려 끊음 (" + (SystemClock.uptimeMillis() - t0) + "ms)");
        } catch (TimeoutException e) {
            warn("PC 클립보드 가져오기가 " + CLIP_PULL_WAIT_MS + "ms 안에 끝나지 않아 그대로 끊음 ("
                    + (clipPullRunning ? "PC 에 묻는 중" : "아직 시작 못 함: 줄 앞의 보내기가 끝나지 않음") + ")");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            // 일 안의 예외는 일이 잡는다: 여기 올 일은 없다
        }
    }

    @NotShown("디버그 인텐트의 답과 로그")
    @Override public String stats() {
        Link l = link;
        if (l == null) return "연결 없음" + (lastEnd.isEmpty() ? "" : " | 마지막 연결: " + names.clean(lastEnd));
        MediaCodecDecoderRenderer d = l.decoder;
        return names.clean(l.summary("진행 중")) + " | 최근 1초: " + l.lastPerf
                + " | 저지연 키: " + (d == null ? "" : d.deckLowLatencySummary());
    }

    /** 폰 사용량 패널 (#283): 디코더의 1초 성능 줄 + 최근 2초 받음→표시. 메인 스레드에서 2초마다 */
    @Override public StreamUsage usage() {
        Link l = link;
        if (l == null) return null;
        StreamUsage.Perf p = StreamUsage.perf(l.lastPerf);
        float phone = (float) l.frames.recentPhoneMs(System.nanoTime(), USAGE_WINDOW_NS);
        return new StreamUsage(p.fps(), p.lossPct(), p.rttMs(), p.hostMs(), phone);
    }

    /** 사용량 패널의 '폰 안' 지연을 재는 창 */
    private static final long USAGE_WINDOW_NS = 2_000_000_000L;

    @NotShown("디버그 인텐트의 답과 로그")
    @Override public String frames() {
        Link l = link;
        if (l == null) return "연결 없음 (프레임 흐름은 붙어 있는 동안만 적는다)";
        String line = l.frames.summary(System.nanoTime(), 0).toString();
        // 디버그 명령이라 메인 스레드에서 바로 쓴다 (60fps 300KB, 120fps 600KB 안팎)
        File out = new File(app.getFilesDir(), FRAMES_FILE);
        File dir = out.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return line + " | 기록 폴더를 만들지 못함: " + dir;
        try (Writer w = new OutputStreamWriter(new FileOutputStream(out), StandardCharsets.UTF_8)) {
            w.write(l.frames.csv());
        } catch (IOException e) {
            return line + " | 프레임마다의 기록을 쓰지 못함: " + e;
        }
        return line + " | 프레임마다의 기록: files/" + FRAMES_FILE;
    }

    @NotShown("디버그 인텐트의 답과 로그")
    @Override public String writeKeyTimes(KeyTiming t) {
        File out = new File(app.getFilesDir(), KEYTIME_FILE);
        File dir = out.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return "기록 폴더를 만들지 못함: " + dir;
        try {
            t.write(out);
        } catch (IOException e) {
            return "키마다의 기록을 쓰지 못함: " + e;
        }
        return "키마다의 기록: files/" + KEYTIME_FILE;
    }

    // ================= 입력 (#85) =================
    /** 입력을 보낼 연결: 붙어서 영상이 오는 동안에만. 상류의 send* 는 보낼 것을 줄에 넣기만 해 메인 스레드에서 불러도 된다 (상류 Game 과 같다) */
    private NvConnection inputConn() {
        Link l = link;
        return l != null && l.connectedAt != 0 ? l.conn : null;
    }

    private StreamKeys keys() {
        if (keys == null) {
            KeyboardTranslator t = new KeyboardTranslator(new PreferenceConfiguration());
            // 키보드가 붙고 떨어지면 상류가 그 키보드의 배열 표를 다시 만든다 (상류 Game 과 같다). 엔진은 프로세스와 함께 살아 떼지 않는다
            app.getSystemService(InputManager.class).registerInputDeviceListener(t, main);
            keys = new StreamKeys(t);
        }
        return keys;
    }

    @Override public boolean sendKey(int keyCode, int scanCode, int deviceId, boolean down, int modifiers) {
        NvConnection c = inputConn();
        if (c == null) return false;
        StreamKeys k = keys();
        int vk = k.vk(keyCode, scanCode, deviceId);
        if (vk == 0) {
            // 상류 표에도 스캔코드 표에도 없어 보내지 못한 키의 번호만 남긴다. 보낸 키는 남기지 않는다 (친 글이 로그에 남으면 안 된다)
            if (down) Log.i(TAG, "입력: PC 키로 바꿀 수 없는 키 (keyCode " + keyCode + ", scanCode " + scanCode + ")");
            return false;
        }
        c.sendKeyboardInput(StreamKeys.wire(vk), down ? KeyboardPacket.KEY_DOWN : KeyboardPacket.KEY_UP, (byte) modifiers,
                k.normalized(keyCode, deviceId) ? 0 : MoonBridge.SS_KBE_FLAG_NON_NORMALIZED);
        return true;
    }

    @Override public void sendVk(int vk, boolean down, int modifiers) {
        NvConnection c = inputConn();
        if (c == null) return;
        // Deck 이 만들어 보내는 키(한/영, PC 커서 토글 조합)만 여기로 온다: 사용자가 친 글이 아니라 로그에 남겨도 된다
        Log.i(TAG, "입력: VK 0x" + Integer.toHexString(vk) + (down ? " 누름" : " 뗌"));
        c.sendKeyboardInput(StreamKeys.wire(vk), down ? KeyboardPacket.KEY_DOWN : KeyboardPacket.KEY_UP, (byte) modifiers, (byte) 0);
    }

    @Override public void sendMousePosition(int x, int y, int width, int height) {
        NvConnection c = inputConn();
        if (c != null) c.sendMousePosition((short) x, (short) y, (short) width, (short) height);
    }

    @Override public void sendMouseMove(int dx, int dy) {
        NvConnection c = inputConn();
        if (c != null) c.sendMouseMove(toShort(dx), toShort(dy));
    }

    @Override public void sendMouseButton(int button, boolean down) {
        NvConnection c = inputConn();
        if (c == null) return;
        if (down) c.sendMouseButtonDown((byte) button);
        else c.sendMouseButtonUp((byte) button);
    }

    @Override public void sendScroll(int vertical, int horizontal) {
        NvConnection c = inputConn();
        if (c == null) return;
        if (vertical != 0) c.sendMouseHighResScroll(toShort(vertical));
        if (horizontal != 0) c.sendMouseHighResHScroll(toShort(horizontal));
    }

    private static short toShort(int v) { return (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, v)); }

    // ================= PC 커서 확인 (#281) =================
    /**
     * 모니터 Surface 의 마지막 프레임(디코더가 화면으로 보낸 것)에서 한 사각형을 PixelCopy 로 읽는다. Deck 커서는 다른 레이어라 들지 않는다.
     * 기준 크기 → 스트림 해상도로 늘려 읽는다 (스트림 해상도 = 디코더가 내놓는 버퍼 크기)
     */
    @Override public void peek(int x, int y, int w, int h, int refW, int refH, long afterMs, java.util.function.Consumer<MoonlightStream.Peek> done) {
        main.postDelayed(() -> {
            Link l = link;
            Surface s = surface;
            if (l == null || !l.started || s == null || !s.isValid() || refW <= 0 || refH <= 0 || w <= 0 || h <= 0) { done.accept(null); return; }
            int sw = l.settings.width, sh = l.settings.height;
            int left = Math.max(0, Math.min(sw - 1, Math.round((float) x * sw / refW)));
            int top = Math.max(0, Math.min(sh - 1, Math.round((float) y * sh / refH)));
            int right = Math.max(left + 1, Math.min(sw, Math.round((float) (x + w) * sw / refW)));
            int bottom = Math.max(top + 1, Math.min(sh, Math.round((float) (y + h) * sh / refH)));
            Rect r = new Rect(left, top, right, bottom);
            Bitmap bm = Bitmap.createBitmap(r.width(), r.height(), Bitmap.Config.ARGB_8888);
            // 읽을 프레임의 때: PixelCopy 는 지금 Surface 에 마지막으로 들어간 버퍼를 읽는다 (이보다 새것이면 더 좋다)
            long shown = l.frames.lastShownQueuedNs();
            try {
                PixelCopy.request(s, r, bm, result -> {
                    if (result != PixelCopy.SUCCESS) {
                        warn("PC 커서 확인: 영상 읽기 실패 (PixelCopy " + result + ")");
                        bm.recycle();
                        done.accept(null);
                        return;
                    }
                    int[] px = new int[r.width() * r.height()];
                    bm.getPixels(px, 0, r.width(), 0, 0, r.width(), r.height());
                    bm.recycle();
                    done.accept(new MoonlightStream.Peek(px, r.width(), r.height(), shown));
                }, main);
            } catch (IllegalArgumentException e) {
                warn("PC 커서 확인: 영상 읽기 실패", e);
                bm.recycle();
                done.accept(null);
            }
        }, afterMs);
    }

    @Override public void later(long ms, Runnable r) { main.postDelayed(r, ms); }

    @Override public long nowNs() { return System.nanoTime(); }

    @Override public void log(String line) { info(line); }

    @Override public long elapsedMs() { return SystemClock.elapsedRealtime(); }

    // lint 는 READ_PHONE_STATE 를 바라지만 isDataEnabled 는 매니페스트의 ACCESS_NETWORK_STATE 로도 읽는다 (API 26+).
    // 막히면(SecurityException) 아래에서 잡아 설정값으로 간다
    @android.annotation.SuppressLint("MissingPermission")
    @Override public Boolean mobileDataOn() {
        // 기기·SIM 에 따라 막히면 설정값으로
        try {
            android.telephony.TelephonyManager tm = app.getSystemService(android.telephony.TelephonyManager.class);
            if (tm != null) return tm.isDataEnabled();
        } catch (RuntimeException e) {
            warn("모바일 데이터 켬/끔을 TelephonyManager 로 못 읽음 — 설정값으로", e);
        }
        try {
            return android.provider.Settings.Global.getInt(app.getContentResolver(), "mobile_data") != 0;
        } catch (android.provider.Settings.SettingNotFoundException | RuntimeException e) {
            return null;
        }
    }

    // 로그 줄은 logcat 과 문라이트 기록 파일에 같이 간다 (#340). 입력 줄(Deck 이 만든 키)은 logcat 에만
    // 둘 다 문제 보고(#29)로 나갈 수 있어 PC 이름과 주소를 가리고 쓴다 (#65). 예외의 글과 스택에도 주소가 든다
    private void info(String line) { Log.i(TAG, names.clean(line)); file.add('I', names.clean(line)); }
    private void warn(String line) { Log.w(TAG, names.clean(line)); file.add('W', names.clean(line)); }
    private void warn(String line, Throwable e) { Log.w(TAG, names.clean(line + "\n" + Log.getStackTraceString(e))); file.add('W', names.clean(line + " — " + e)); }
    private void error(String line) { Log.e(TAG, names.clean(line)); file.add('E', names.clean(line)); }
    private void error(String line, Throwable e) { Log.e(TAG, names.clean(line + "\n" + Log.getStackTraceString(e))); file.add('E', names.clean(line + " — " + e)); }

    // ================= 연결 끝 =================
    /** 연결이 스스로 끝났다 (실패·망 끊김·PC 가 끝냄·디코더 오류). 이미 끊은 연결의 늦은 소식은 버린다 */
    private void end(Link l, String why) {
        if (link != l) return;
        link = null;
        warn("스트림 끝: " + why);
        teardown(l, why);
        l.events.ended(why);
    }

    private void teardown(Link l, @NotShown("로그의 연결 요약") String why) {
        lastEnd = l.summary(why);
        info("연결 요약: " + lastEnd);
        main.removeCallbacks(l.timeout);
        releaseWifiLock();
        if (!l.started) {
            l.dropped = true;
            cancelRequests(l.lookup);   // 준비 중이면 applist 요청을 끊어 일꾼 스레드를 놓는다
            return;
        }
        // Surface 를 먼저 뗀다(디코더를 내린다): 여기서 돌아가면 디코더가 Surface 를 건드리지 않아, 곧 Surface 가 사라져도 된다.
        // 네이티브를 멈추는 일은 스레드들을 기다리느라 수백 ms 걸릴 수 있어 일꾼 스레드로 넘긴다
        l.decoder.deckSetRenderTarget(null, 0);
        l.decoder.prepareForStop();
        // 끊기 직전에 PC 클립보드를 가져오는 중이면 연결이 그만큼(최대 2초) 더 산다: 떠난 스트림의 소리는 그동안 끈다 (#394)
        Future<?> pull = clipPull;
        if (pull != null && !pull.isDone()) l.audio.mute();
        onWorker("연결 멈추기", () -> {
            awaitClipPull();   // 끊기 직전에 청한 PC 클립보드 가져오기 (#394). PC 세션 끝내기도 이 뒤에 선다
            long t0 = SystemClock.uptimeMillis();
            l.conn.stop();
            info("연결 멈춤 (" + (SystemClock.uptimeMillis() - t0) + "ms)");
        });
    }

    // ================= 연결 하나 =================
    /** 연결 하나: 상류의 연결·디코더와 그 콜백. 콜백은 상류·네이티브 스레드에서 온다 */
    private final class Link implements NvConnectionListener, PerfOverlayListener, CrashListener {
        /** 붙는 PC. prepare() 가 이번 연결이 갈 주소를 고르면 그 주소의 것으로 바뀐다 ({@link #open}) */
        volatile StreamPc pc;
        /** 이 연결의 소켓을 모두 묶는 망. null 이면 안드로이드가 고르는 길 (#64, {@link #open} 이 정한다) */
        private volatile Network network;
        /** 고른 주소를 와이파이에 묶어 두드렸는데 그 PC 가 없었다 ({@link #open}, 일꾼 스레드) */
        private boolean wifiMissed;
        final StreamSettings settings;
        final MoonlightStream.Events events;
        /** 연결을 시작할 때 모니터가 실제로 도는 주사율 (PC 에 알리고 디코더가 화면 박자로 쓴다, #270). 모르면 0 */
        final float monitorHz;
        final long requestedAt = SystemClock.uptimeMillis();
        /** prepare() 가 채운다. 그 뒤로는 바뀌지 않는다 */
        volatile NvConnection conn;
        volatile MediaCodecDecoderRenderer decoder;
        /** 받은 소리를 폰에서 낸다 (#86). 상류가 conn.start() 뒤 네이티브 스레드에서 부른다 */
        final StreamAudio audio = new StreamAudio(app);
        /** prepare() 가 앱 목록을 받는 데 쓰는 NvHTTP (준비 중에 끊으면 이 요청을 끊는다) */
        volatile NvHTTP lookup;
        /** 준비 중에 끊었다 */
        volatile boolean dropped;
        /** conn.start() 를 불렀다 (메인 스레드) */
        boolean started;
        /** 연결된 시각. 0 이면 아직 (메인 스레드) */
        long connectedAt;
        /** 상류가 실패 직전에 알려 준 이유 */
        volatile String lastMessage = "";
        volatile String lastPerf = "";
        private int perfCount;
        /** Surface 를 새로 붙인 시각. 그 뒤 첫 장을 그리면 0 으로 (0 이면 교체 중이 아니다) */
        volatile long swapAt;
        private volatile boolean firstFrameSeen;
        /** 연결 시작 뒤 CONNECT_TIMEOUT_MS 안에 붙지 못하면 끝낸다. 붙거나 끝나면 지운다 */
        final Runnable timeout = () -> end(this, Texts.get(R.string.stream_connect_timeout, CONNECT_TIMEOUT_MS / 1000));
        private volatile int poorCount;
        /** 프레임마다 받음·디코더·표시 시각을 적는다 (#135: 끊김이 어느 단계에서 생기는지) */
        final FrameTrace frames;
        /** 자체 페이서 (기본, #151·#217. set pacing latency·balanced 이면 null): 프레임마다 SurfaceFlinger 가 집을 박자를 정한다 */
        final FramePacer pacer;
        /**
         * 스트림 PC 가 요청과 다른 주사율로 보내는지 보는 눈 ({@link #checkStreamRate}·{@link #checkStreamRateEarly}, 통계 스레드만 쓴다).
         * 문턱과 "연결마다 한 번" 은 판정 module 의 것 (#406). 다시 띄울지는 메인 스레드의 스트림이 정한다
         */
        private final RelaunchDecision.Watch watch;
        /** 와이파이 쉼을 보는 눈 (#305, {@link #checkWifiNap}, 통계 스레드만 쓴다). 머리줄에 띄울지는 메인 스레드의 스트림이 정한다 */
        private final WifiNap.Watch napWatch = new WifiNap.Watch();
        /** VPN 앱이 우회를 허락하지 않아 사설 주소인데도 VPN 을 지난다 (#64, {@link #open} 이 정한다) */
        private volatile boolean stuckInVpn;
        private final VpnLoss.Watch vpnWatch = new VpnLoss.Watch();
        /** 이 스트림이 VPN 을 지나는지 한마디 (#65, {@link #open} 이 정한다) */
        private volatile String vpn = "";
        private final BadSpell.Watch badWatch = new BadSpell.Watch();
        /** 앞 10초까지의 누적 (통계 스레드): 잃은 프레임, 손실 횟수, 키프레임 요청, 되살린 패킷 */
        private long lostBefore, lossesBefore, idrBefore, savedBefore;

        Link(StreamPc pc, StreamSettings settings, MoonlightStream.Events events, float monitorHz) {
            this.pc = pc;
            this.settings = settings;
            this.events = events;
            this.monitorHz = monitorHz;
            this.frames = new FrameTrace(settings.fps);
            this.watch = new RelaunchDecision.Watch(settings.refreshMilliHz);
            // 스트림 한 프레임의 길이는 PC 에 요청한 주사율에서 (모니터에서 잰 59.951 이면 16.680ms).
            // 받이의 기본값은 60Hz 의 것이라 박자가 짧으면 그만큼 줄여 쓴다 (#270). 닿는 여유는 물리 시간이라 그대로, set slack 으로 정한 받이도 그대로
            this.pacer = settings.pacing != StreamSettings.Pacing.DECK ? null
                    : new FramePacer(settings.pacingMarginUs * 1000L, settings.pacingSlackUs * 1000L, 1_000_000_000_000L / settings.refreshMilliHz,
                            !settings.pacingSlackChosen);
            if (pacer == null) return;
            // 자체 페이서는 박자가 모니터 vsync 라는 전제로 돈다 (ADR-0025). 아니면 소리 없이 넘기지 않는다
            String off = offMonitor.get();
            if (off != null) {
                warn("자체 페이서: 기준 화면이 모니터가 아니다 (" + off + ") — 박자가 폰 것이라 모니터에서는 8초에 한 번쯤 겹치거나 빈다 (F-27). 설정 > 연결과 권한에서 다시 건다");
            }
        }

        /** 디코더를 고르고 연결 객체를 만든다 (일꾼 스레드). 상류 Game.onCreate 가 하는 순서 그대로 */
        void prepare() throws Exception {
            // 네이티브 라이브러리를 여기서 올린다: 못 올리면 상류의 연결 스레드에서 잡히지 않는 오류가 된다
            Class.forName(MoonBridge.class.getName());
            String gl = glRenderer();
            MediaCodecHelper.initialize(app, gl);

            PreferenceConfiguration p = new PreferenceConfiguration();
            p.fps = settings.fps;
            p.bitrate = settings.bitrateKbps > 0 ? settings.bitrateKbps
                    : PreferenceConfiguration.getDefaultBitrate(settings.width, settings.height, settings.fps);
            switch (settings.codec) {
                case H264: p.videoFormat = PreferenceConfiguration.FormatOption.FORCE_H264; break;
                case HEVC: p.videoFormat = PreferenceConfiguration.FormatOption.FORCE_HEVC; break;
                case AV1: p.videoFormat = PreferenceConfiguration.FormatOption.FORCE_AV1; break;
                default: p.videoFormat = PreferenceConfiguration.FormatOption.AUTO; break;
            }
            p.enableUltraLowLatency = settings.ultraLowLatency;
            // 프레임 페이싱의 기본은 "자체 페이서"다 (ADR-0016 의 2026-11-29 고침, #151): SurfaceFlinger 는 기준 화면의 박자에만
            // 버퍼를 집으므로, 프레임마다 다른 박자의 표시 시각표를 달아 바로 보낸다. 상류의 페이싱 갈래는 쓰지 않는다: 상류에는
            // 최저 지연이라고 알리고, 아래에서 디코더에 페이서를 붙인다 (deckSetPacer).
            // 견줘 볼 값으로 남긴 둘: "균형"(set pacing balanced, 박자마다 줄에서 한 장),
            // "최저 지연"(set pacing latency, 나오는 대로 바로 — 한 박자에 두 장이 들어가 박자 경계에서 몰아서 끊긴다, F-22)
            boolean balanced = settings.pacing == StreamSettings.Pacing.BALANCED;
            p.framePacing = balanced ? PreferenceConfiguration.FRAME_PACING_BALANCED : PreferenceConfiguration.FRAME_PACING_MIN_LATENCY;
            p.enablePerfOverlay = true;   // 1초마다 onPerfUpdate

            // PC 에서 띄울 앱을 앱 목록에서 찾아 ID·UUID 째로 넘긴다 (상류 Game 이 AppView 에서 고른 NvApp 을 받는 것과 같다).
            // 이름만 든 NvApp 을 넘기면 상류 NvConnection 이 목록에서 찾기는 하는데, launch 는 찾은 것이 아니라 처음의 빈 NvApp 으로
            // 보낸다 (launchNotRunningApp 이 streamConfig.getApp() 을 쓴다): appid=0, appuuid= 로 나가 Apollo 가 세션을 곧바로 끝낸다
            X509Certificate cert = certOf(pc);
            List<NvApp> apps = open(cert);
            for (NvApp a : apps) names.learnApp(a.getAppName());   // 없는 앱이면 목록이 통째로 로그에 간다
            NvApp pcApp = pickApp(apps, settings.app);

            // 같은 망인지 먼 길인지는 PC 주소로 정한다 (StreamRoute). 상류의 자동 판단은 활성 망이 VPN 이면 늘 원격이다
            // 같은 망으로 보이는 주소인데 와이파이로는 PC 가 없었으면(카페 와이파이와 회사 망의 대역이 같은 때) VPN 너머다
            StreamRoute route = StreamRoute.decide(resolve(pc.address), wifiMissed ? new ArrayList<>() : onLinkPrefixes());
            info("연결 시작: " + pc + " " + settings + " | 앱 " + pcApp.getAppName() + " (ID " + pcApp.getAppId() + ", UUID " + pcApp.getAppUUID() + ")"
                    + " | 경로 " + route + ", " + (network != null ? "와이파이에 묶음" : "원래 길") + " | " + vpn);

            MediaCodecDecoderRenderer d = new MediaCodecDecoderRenderer(app, p, this, 0, false, false, false, gl, this);
            // 균형은 상류의 "지연 우선" 값(preferLowerDelays)을 켜고 돌린다. 꺼 두면 상류 렌더 루프가 디코더 출력을 줄에 세우기 전에
            // 바로 보내는 길(LATEST_ONLY)을 먼저 타서 박자마다 한 장이 되지 않는다. 이 값이 상류 디코더에서 함께 바꾸는 것:
            //  - 줄에서 꺼낸 프레임을 표시 시각 없이 보낸다 (releaseOutputBuffer(index, true)). 꺼 두면 Choreographer 의 프레임 시각을
            //    표시 시각으로 붙여 보낸다. 어느 쪽이든 이미 지난 시각이라 SurfaceFlinger 는 다음 박자에 집는다.
            //  - 디코더 출력을 기다리는 시간에 하한(250µs)이 생긴다. Deck 은 기본값 2000µs 를 그대로 써서 달라지는 것이 없다.
            //  - 늦은 프레임을 버리는 문턱의 주기를 화면 주기로만 잡는다. 균형이 아닌 페이싱 갈래에서만 쓰여 균형에서는 무관하다.
            // 상류는 Activity 에서 앱 vsync 오프셋을 읽어 프레임 시각에서 빼는데, Deck 은 Activity 없이 돌아 건너뛴다. 프레임 시각은
            // "새 프레임을 보낼 때가 됐나" 를 앞 프레임과의 차이로 가르는 데만 쓰여(표시 시각 없이 보내므로) 일정한 오프셋은 영향이 없다
            if (balanced) d.setPreferLowerDelays(true);
            if (pacer != null) {
                d.deckSetPacer(new MediaCodecDecoderRenderer.DeckPacer() {
                    @Override public long stamp(long ptsUs, long nowNs) {
                        FramePacer.Slot slot = pacer.plan(nowNs, frames.pcNs(ptsUs));
                        if (slot != null && slot != FramePacer.DROP) frames.planned(ptsUs, slot.latchNs, slot.presentNs);
                        return FramePacer.stampOf(slot);
                    }
                    @Override public void vsync(long latchNs, long presentNs, long periodNs) {
                        pacer.vsync(latchNs, presentNs, periodNs);
                        // 스트림이 붙어 있는 동안은 박자마다 소식이 온다: 모니터 주사율을 이어서 잰다 (다음 연결이 쓴다)
                        rate.beat(periodNs);
                    }
                });
            }
            // H.264 는 늘 된다 (상류와 같은 판단)
            int formats = MoonBridge.VIDEO_FORMAT_H264;
            if (d.isHevcSupported()) formats |= MoonBridge.VIDEO_FORMAT_H265;
            if (d.isAv1Supported()) formats |= MoonBridge.VIDEO_FORMAT_AV1_MAIN8;

            StreamConfiguration config = new StreamConfiguration.Builder()
                    .setResolution(settings.width, settings.height)
                    // 소수 주사율(모니터에서 잰 59.951)이면 상류가 mHz 정수로 바꿔 보낸다: 가상 디스플레이·캡처·인코더가 그 주사율로
                    // 돈다 (#217. StreamSettings.refreshMilliHz, 디코더 setup 의 1000 넘는 주사율 반올림).
                    // PC 세션에 이어 붙으면(resume) Apollo 는 가상 디스플레이를 다시 만들지 않아 예전 주사율 그대로다 (checkStreamRate)
                    .setLaunchRefreshRate(settings.refreshMilliHz / 1000f)
                    .setRefreshRate(settings.refreshMilliHz / 1000f)
                    // Apollo 가 요청한 해상도·주사율의 가상 디스플레이를 만들어 거기서 보낸다 (#15 정한 것 3)
                    .setVirtualDisplay(true)
                    .setResolutionScaleFactor(100)
                    .setApp(pcApp)
                    .setEnableUltraLowLatency(settings.ultraLowLatency)
                    .setBitrate(p.bitrate)
                    .setEnableSops(true)
                    // 소리는 폰(StreamAudio, 소리 페이지의 출력)에서 내고 PC 스피커에서는 끈다 (#86 정한 것)
                    .enableLocalAudioPlayback(false)
                    .setMaxPacketSize(route.packetSize)
                    .setRemoteConfiguration(route.local ? StreamConfiguration.STREAM_CFG_LOCAL : StreamConfiguration.STREAM_CFG_REMOTE)
                    .setSupportedVideoFormats(formats)
                    .setAttachedGamepadMask(0)                                     // 게임패드는 #86
                    .setClientRefreshRateX100(StreamSettings.clientRefreshX100(monitorHz, settings.fps))
                    .setAudioConfiguration(MoonBridge.AUDIO_CONFIGURATION_STEREO)
                    .setColorSpace(d.getPreferredColorSpace())
                    .setColorRange(d.getPreferredColorRange())
                    .build();

            d.deckSetOnFirstFrame(this::onFirstFrame);
            d.deckSetFrameTrace(new MediaCodecDecoderRenderer.DeckFrameTrace() {
                @Override public void queued(long ptsUs, int frameNumber, long pcMs, int hostTenthMs, long receiveMs, long nowNs) {
                    frames.queued(ptsUs, frameNumber, pcMs, hostTenthMs, receiveMs, nowNs);
                }
                @Override public void released(long ptsUs, long nowNs) { frames.released(ptsUs, nowNs); }
            });
            NvConnection c = new NvConnection(app, new ComputerDetails.AddressTuple(pc.address, pc.httpPort), pc.httpsPort,
                    uniqueId(), config, crypto(), cert);
            c.deckSetNetwork(network);
            // 상류가 PC 의 serverinfo 를 보고 이어 붙을지(resume) 새로 띄울지(launch) 정하는 자리에서 온다 (연결 스레드).
            // 이 연결을 그 사이에 버렸어도 알린다 (link 를 보지 않는다): launch 요청은 이미 나갔을 수 있고, 그러면 다음 연결은
            // resume 이라 이 소식이 다시 오지 않는다
            c.deckSetOnNoSession(() -> {
                info("실행 중인 PC 세션 없음: 새로 띄운다 (launch)");
                main.post(events::noPcSession);
            });
            conn = c;
            decoder = d;
            info("디코더 준비: HEVC " + d.isHevcSupported() + " AV1 " + d.isAv1Supported()
                    + " 비트레이트 " + p.bitrate + "Kbps 페이싱 " + settings.pacing.label + "(framePacing=" + p.framePacing + ") 모니터 "
                    + String.format(Locale.US, "%.3f", monitorHz) + "Hz GL " + gl);
        }

        /**
         * 이번 연결이 갈 주소와 길을 골라 앱 목록을 받는다 (#285·#64). 주소가 여럿이면({@link StreamPc#routes}: 가까운 것부터) 답하는 첫
         * 주소로 간다 — 집에서는 사설 주소로 바로, 밖에서는 tailnet 주소로. VPN 이 켜져 있으면 사설 주소는 와이파이에 묶은 길을 먼저 본다
         * ({@link StreamWay}). 먼저 TCP 로 두드려 보고(답이 없으면 건너뜀),
         * 붙었는데 페어링한 PC 가 아니면(HTTPS 는 저장한 인증서만 믿는다: 다른 망의 같은 주소) 다음 길로 넘어간다.
         * 마지막 길은 두드리지 않고 그대로 간다: 실패하면 그 글이 사용자에게 나간다
         */
        private java.util.List<NvApp> open(X509Certificate cert) throws Exception {
            List<StreamPc.Endpoint> routes = pc.routes();
            List<Network> aside = lansAside();
            List<StreamWay> ways = StreamWay.of(routes, !aside.isEmpty());
            boolean denied = false;
            for (int i = 0; ; i++) {
                StreamWay way = ways.get(i);
                StreamPc.Endpoint e = way.to;
                boolean last = i == ways.size() - 1;
                Network bound = way.direct ? lanFor(e, aside) : null;
                if (way.direct) wifiMissed = false;   // 이 주소의 것을 새로 본다
                Knock heard = last ? Knock.ANSWERED : knock(e, bound);
                if (heard != Knock.ANSWERED) {
                    if (heard == Knock.DENIED) denied = true;
                    else if (way.direct) wifiMissed = true;
                    continue;
                }
                StreamPc at = pc.at(e.address, e.port);
                try {
                    NvHTTP http = new NvHTTP(new ComputerDetails.AddressTuple(at.address, at.httpPort), at.httpsPort, uniqueId(), cert, crypto());
                    if (bound != null) http.deckSetSocketFactory(bound.getSocketFactory());
                    lookup = http;
                    java.util.List<NvApp> apps = http.getAppList();
                    if (ways.size() > 1) info("PC 주소 고름: " + e.spec() + ", " + way + " (주소 " + routes.size() + "개, 길 " + ways.size() + "개 가운데 가까운 것부터)");
                    pc = at;
                    network = bound;
                    if (!e.near()) wifiMissed = false;   // 앞의 사설 주소에서 본 것이다
                    // 집 대역을 비켜 가게 둔 VPN 이면 묶지 못해도 와이파이로 바로 간다: 지나는지 실제로 본다
                    boolean through = bound == null && throughVpn(e);
                    stuckInVpn = denied && e.near() && through;
                    vpn = vpnLine(through);
                    info("스트림 길: " + (bound != null ? "와이파이에 묶음" : "원래 길") + " | " + vpn + " | " + wifiLine());
                    if (denied && e.near()) warn("VPN 앱이 우회를 허락하지 않아 와이파이에 묶지 못함: 원래 길로 (그 길은 VPN 을 " + (stuckInVpn ? "지난다)" : "지나지 않는다)"));
                    return apps;
                } catch (HostHttpResponseException ex) {
                    throw ex;   // PC 가 답했다 (권한 없음 등): 맞는 PC 다
                } catch (IOException ex) {
                    if (last || dropped) throw ex;   // 끊어서 난 것이면 다음 길을 두드리지 않는다
                    if (way.direct) wifiMissed = true;
                    warn("PC 주소 " + e.spec() + " (" + way + ") 는 페어링한 PC 가 아니거나 답하다 끊겼다 (" + ex.getClass().getSimpleName() + "): 다음 길로");
                }
            }
        }

        /** 디코더가 설정된 뒤 첫 장을 화면으로 보냈다 (보내는 스레드: 균형은 Choreographer 스레드, 최저 지연은 렌더 스레드). 지연을 재는 기준 시각들을 남긴다 */
        private void onFirstFrame() {
            long now = SystemClock.uptimeMillis(), swap = swapAt;
            if (swap != 0) {
                swapAt = 0;
                info("Surface 교체 뒤 첫 프레임 (" + (now - swap) + "ms)");
            } else if (!firstFrameSeen) {
                info("첫 프레임 (연결 시작부터 " + (now - requestedAt) + "ms)");
            } else {
                info("디코더를 다시 설정한 뒤 첫 프레임");
            }
            firstFrameSeen = true;
        }

        /** 로그·stats 용 한 줄: 얼마나 붙어 있었고 프레임을 얼마나 잃었는지 */
        @NotShown("로그와 디버그 답에만 나가는 연결 요약")
        String summary(String why) {
            MediaCodecDecoderRenderer d = decoder;
            long[] n = d == null ? new long[4] : d.deckTotals();
            long seconds = connectedAt == 0 ? 0 : (SystemClock.uptimeMillis() - connectedAt) / 1000;
            long total = n[0] + n[2];
            return String.format(Locale.US, "%s %s | 붙어 있던 시간 %ds | 받음 %d 그림 %d 손실 %d (%.2f%%, %d번) | 망 나쁨 알림 %d번 | %s | %s",
                    pc, settings, seconds, n[0], n[1], n[2], total == 0 ? 0f : n[2] * 100f / total, n[3], poorCount, audio.summary(), why);
        }

        // ----- NvConnectionListener -----
        @Override public void stageStarting(String stage) {
            info("단계: " + stage);
            main.post(() -> { if (link == this) events.stage(stage); });
        }

        @Override public void stageComplete(String stage) { }

        @Override public boolean stageFailed(String stage, int portFlags, int errorCode) {
            // 상류는 여기서 바깥 서버(conntest)로 포트 시험을 한다. Deck 은 하지 않는다 (집 망·Tailscale 만 쓴다)
            // 403: PC 가 이 기기에 그 일을 허락하지 않았다 (launch·resume 의 HTTP 응답 코드가 그대로 온다)
            // 단계 이름·코드·상류의 영어 글은 로그에만 남기고, 화면에는 사용자 말과 확인할 포트만 (#282)
            String ports = portFlags == 0 ? "" : MoonBridge.stringifyPortFlags(portFlags, ", ");
            warn("연결 단계 실패: " + stage + ", 코드 " + errorCode + (lastMessage.isEmpty() ? "" : ", 상류 글: " + lastMessage)
                    + (ports.isEmpty() ? "" : ", 포트: " + ports));
            String why = errorCode == 403 ? StreamFailure.http(403)
                    : ports.isEmpty() ? Texts.get(R.string.stream_not_established) : Texts.get(R.string.stream_not_established_ports, ports);
            main.post(() -> end(this, why));
            return false;   // 상류의 재시도(2초 간격 5번)는 쓰지 않는다. 다시 붙기는 #88 이 정한다
        }

        @Override public void connectionStarted() {
            main.post(() -> {
                if (link != this) return;
                main.removeCallbacks(timeout);
                connectedAt = SystemClock.uptimeMillis();
                info("연결됨 (" + (connectedAt - requestedAt) + "ms): " + pc + " " + settings);
                events.started();
            });
        }

        @Override public void connectionTerminated(int errorCode) {
            info("연결 끝남 코드 " + errorCode);
            if (errorCode != MoonBridge.ML_ERROR_GRACEFUL_TERMINATION)
                bad(Map.of(BadSpell.Cause.DROPPED, "코드 " + errorCode), BadSpell.Cause.DROPPED);
            main.post(() -> end(this, terminationText(errorCode)));
        }

        @Override public void connectionStatusUpdate(int connectionStatus) {
            boolean poor = connectionStatus == MoonBridge.CONN_STATUS_POOR;
            if (poor) poorCount++;
            info("망 상태: " + (poor ? "나쁨" : "괜찮음"));
        }

        @Override public void displayMessage(String message) {
            lastMessage = message == null ? "" : message;
            warn("상류 알림: " + message);
        }

        @Override public void displayTransientMessage(String message) { info("상류 알림(잠깐): " + message); }

        // 게임패드 진동·센서·LED 는 #86
        @Override public void rumble(short controllerNumber, short lowFreqMotor, short highFreqMotor) { }
        @Override public void rumbleTriggers(short controllerNumber, short leftTrigger, short rightTrigger) { }
        @Override public void setMotionEventState(short controllerNumber, byte motionType, short reportRateHz) { }
        @Override public void setControllerLED(short controllerNumber, byte r, byte g, byte b) { }

        @Override public void setHdrMode(boolean enabled, byte[] hdrMetadata) {
            MediaCodecDecoderRenderer d = decoder;
            if (d != null) d.setHdrMode(enabled, hdrMetadata);
        }

        // ----- PerfOverlayListener: 디코더의 입력 스레드에서 1초마다 -----
        @Override public void onPerfUpdate(String text) {
            lastPerf = text;
            int n = ++perfCount;
            boolean early = n <= EARLY_RATE_SECONDS, stats = n % STATS_EVERY == 0;
            if (!early && !stats) return;
            // 입력 스레드를 붙잡지 않는다: 요약과 로그는 통계 스레드가 쓴다
            statsLog.execute(() -> {
                try {
                    if (early) checkStreamRateEarly(n == EARLY_RATE_SECONDS);
                    if (stats) logStats(text);
                } catch (RuntimeException e) {
                    error("통계 로그 중 오류", e);
                }
            });
        }

        /** 10초마다의 로그 줄들 (통계 스레드) */
        private void logStats(String text) {
            // 화면이 뭉개진 것은 손실 뒤의 키프레임 요청과, 잃었다가 되살린 패킷으로 가른다 (#65)
            long[] video = MoonBridge.deckVideoCounters();
            info("stats " + text + " 키프레임요청=" + (video[0] - idrBefore) + " 되살린묶음=" + (video[1] - savedBefore) + " || " + summary("진행 중"));
            idrBefore = video[0];
            savedBefore = video[1];
            // stats 줄과 같은 10초의 프레임 흐름: 끊김이 PC·망·디코더·SurfaceFlinger 가운데 어디서 생겼는지 (#135)
            FrameTrace.Summary flow = frames.summary(System.nanoTime(), STATS_EVERY * 1_000_000_000L);
            info(flow.toString());
            checkStreamRate();
            checkWifiNap();
            checkVpnLoss();
            // 같은 10초에 자체 페이서가 프레임을 어느 박자로 보냈는지 (#151·#217)
            FramePacer.Stats paced = pacer == null ? null : pacer.stats();
            checkBadSpell(flow, paced);
            if (paced == null) return;
            info(paced.toString());
            // 박자가 스트림보다 느려 시각표 없이 보낸 것은 조용히 넘기지 않는다 (#173, PR #172 리뷰)
            String warning = paced.warning();
            if (warning != null) warn(warning);
        }

        /**
         * 스트림 PC 가 요청한 주사율로 보내는지 (#217). PC 세션에 이어 붙으면(resume) Apollo 는 가상 디스플레이를 그대로 써서
         * 요청이 듣지 않는다: 60.000fps 세션에 59.951 로 붙으면 20초에 한 장이 남아 자체 페이서가 버린다. 번호가 이어진 20초의
         * PC 간격이 한 값에 모였을 때만 본다 (빠른 확인과 같은 기준, FrameTrace.cadence, 문턱은 {@link RelaunchDecision.Watch#steady}).
         * 한 번 알리고 스트림에 넘긴다: 이어 붙은 세션이면 PC 세션을 끝내고 다시 띄운다 (#270, {@link RelaunchDecision.Attempt#rateSeen})
         */
        private void checkStreamRate() {
            if (watch.told()) return;
            FrameTrace.Cadence actual = frames.streamCadence();
            if (!watch.steady(actual)) return;
            double asked = settings.refreshMilliHz / 1000.0, got = actual.hz();
            rateDiffers(actual, String.format(Locale.US, "%.0f초에 한 장이 %s", 1 / Math.abs(got - asked), got > asked ? "남아 버린다" : "모자라 박자가 빈다"));
        }

        /**
         * 붙은 뒤 {@value #EARLY_RATE_SECONDS}초 동안 1초마다: 스트림 PC 가 요청과 다른 화면 주사율로 보내는지 (#270·#389,
         * {@link RelaunchDecision.Watch#early}). 120fps 를 요청했는데 60Hz 세션에, 144fps 를 요청했는데 120Hz 세션에 이어 붙은 때다. 멈춘 화면(12-06 실기: 120Hz 세션에 17.5fps,
         * 짧은 쪽 간격 48ms)과 60fps 영상이 도는 120Hz 세션은 다른 주사율로 보지 않는다. 끝까지 판정하지 않았으면 마지막 본 것을 한 줄
         */
        private void checkStreamRateEarly(boolean last) {
            if (watch.told()) return;
            if (watch.early(frames.recentGaps())) {
                rateDiffers(watch.last(), null);
                return;
            }
            if (last) info("붙은 뒤 " + EARLY_RATE_SECONDS + "초의 주사율 빠른 확인: 다른 주사율로 보지 않음"
                    + (watch.sawAskedBeat() ? " (요청 박자로 이어진 간격을 봤다)" : "") + " — 마지막 본 것 " + watch.last());
        }

        /**
         * 와이파이 쉼 (#305, F-36): 간직한 프레임의 받음 구멍이 2.2초 박자로 잇달아 왔는지 ({@link WifiNap.Watch}). 새로 봤으면 근거를
         * 로그에 남기고 스트림에 넘긴다 (폰 머리줄 글). 쉼이 이어지면 10초마다 다시 넘긴다
         */
        private void checkWifiNap() {
            WifiNap.Run run = napWatch.see(frames.netHoles());
            if (run == null) return;
            warn("와이파이 쉼: " + run + " — LTE 가 붙어 있는 동안 와이파이 라디오가 쉬는 꼴 (F-36). 모바일 데이터가 켜져 있으면 끄고, 꺼져 있으면 공유기 채널을 옮긴다");
            main.post(() -> { if (link == this) events.wifiNap(); });
        }

        /** 이 10초가 나빴으면 무엇이 나빴는지와 그때의 망·열을 남긴다 (#65, {@link BadSpell}) */
        private void checkBadSpell(FrameTrace.Summary flow, FramePacer.Stats paced) {
            MediaCodecDecoderRenderer d = decoder;
            if (d == null) return;
            long[] n = d.deckTotals();
            BadSpell.Ten t = new BadSpell.Ten();
            t.fps = settings.fps;
            t.flow = flow;
            t.paced = paced;
            t.lost = n[2] - lostBefore;
            t.losses = n[3] - lossesBefore;
            lostBefore = n[2];
            lossesBefore = n[3];
            Map<BadSpell.Cause, String> causes = BadSpell.causes(t);
            if (!causes.isEmpty()) bad(causes, badWatch.fresh(SystemClock.elapsedRealtime(), causes));
        }

        /** 나빠진 때 한 줄. keep 이 있으면 최근 68초의 프레임 기록도 파일로 */
        private void bad(@NotShown("로그") Map<BadSpell.Cause, String> causes, BadSpell.Cause keep) {
            warn("나빠짐: " + BadSpell.text(causes) + " | " + wifiLine() + " | " + vpn + " | 열 상태 " + thermal()
                    + (keep == null ? "" : " | 프레임 기록 " + file.bad(keep.file, frames::csv)));
        }

        /** VPN 을 지날 수밖에 없는 스트림이 프레임을 자주 잃는지 (#64, {@link VpnLoss.Watch}). 봤으면 스트림에 넘긴다 (폰 머리줄 글) */
        private void checkVpnLoss() {
            MediaCodecDecoderRenderer d = decoder;
            if (!stuckInVpn || d == null) return;
            if (!vpnWatch.see(SystemClock.elapsedRealtime(), d.deckTotals()[3], !frames.netHoles().isEmpty())) return;
            warn("VPN 을 지나며 프레임을 자주 잃는다: " + VpnLoss.WINDOW_MINUTES + "분 안에 " + VpnLoss.LOSSES + "번 이상 — 폰 머리줄에 알린다");
            main.post(() -> { if (link == this) events.vpnLoss(); });
        }

        /**
         * 다른 주사율로 오는 것을 알리고 스트림에 넘긴다 (통계 스레드, 연결마다 한 번: {@link RelaunchDecision.Watch#told}). 두 검사가
         * 같은 꼴로 근거를 적는다: 번호가 이어진 PC 간격이 몇 % 모였고 박자가 얼마인지, 요청한 한 프레임은 얼마인지
         */
        private void rateDiffers(FrameTrace.Cadence actual, @NotShown("로그에만 나가는 글") String detail) {
            double asked = settings.refreshMilliHz / 1000.0, got = actual.hz();
            warn(String.format(Locale.US, "스트림 PC 가 요청한 %.3f fps 가 아니라 %.3f fps 로 보낸다 (%s, 요청은 %.3fms%s) — PC 세션에 이어 붙으면"
                    + " 가상 디스플레이가 예전 주사율 그대로다", asked, got, actual, 1000 / asked, detail == null ? "" : "; " + detail));
            int askedMilliHz = settings.refreshMilliHz, gotMilliHz = (int) Math.round(got * 1000);
            main.post(() -> { if (link == this) events.rateMismatch(askedMilliHz, gotMilliHz); });
        }

        // ----- CrashListener: 디코더가 더는 못 한다 (디코더는 이미 멈췄다) -----
        @Override public void notifyCrash(Exception e) {
            error("디코더 오류: " + e);
            main.post(() -> end(this, Texts.get(R.string.stream_decoder_error)));
        }
    }

    // ================= 글 =================
    private static String terminationText(int errorCode) {
        switch (errorCode) {
            case MoonBridge.ML_ERROR_GRACEFUL_TERMINATION: return Texts.get(R.string.stream_ended_by_pc);
            case MoonBridge.ML_ERROR_NO_VIDEO_TRAFFIC: return Texts.get(R.string.stream_no_video);
            case MoonBridge.ML_ERROR_NO_VIDEO_FRAME: return Texts.get(R.string.stream_no_frame);
            case MoonBridge.ML_ERROR_UNEXPECTED_EARLY_TERMINATION:
            case MoonBridge.ML_ERROR_PROTECTED_CONTENT: return Texts.get(R.string.stream_ended_at_start);
            case MoonBridge.ML_ERROR_FRAME_CONVERSION: return Texts.get(R.string.stream_conversion);
            default: return Texts.get(R.string.stream_dropped);   // 코드는 connectionTerminated 가 로그에
        }
    }

    /** 사용자에게 그대로 보일 이유로 연결 준비를 그만둔다 */
    static final class Refused extends Exception {
        Refused(String why) { super(why); }
    }

    /**
     * PC 의 앱 목록에서 이름이 같은 앱을 고른다 (대소문자 무시, 같은 이름이 여럿이면 처음 것).
     * 없거나, 있어도 ID 와 UUID 가 둘 다 비어 있으면 그만둔다: 그런 앱으로 launch 하면 PC 가 무엇을 띄울지 모른 채 세션을 끝낸다
     */
    static NvApp pickApp(List<NvApp> apps, String name) throws Refused {
        StringBuilder have = new StringBuilder();
        for (NvApp a : apps) {
            if (!a.getAppName().equalsIgnoreCase(name)) {
                have.append(have.length() == 0 ? "" : ", ").append(a.getAppName());
                continue;
            }
            String uuid = a.getAppUUID();
            if (a.getAppId() == 0 && (uuid == null || uuid.isEmpty()))
                throw new Refused(Texts.get(R.string.stream_app_no_id, name));
            return a;
        }
        throw new Refused(Texts.get(R.string.stream_app_missing, name, have.length() == 0 ? Texts.get(R.string.stream_apps_none) : have));
    }

    private static String pairText(PairingManager.PairState st) {
        switch (st) {
            case PIN_WRONG: return Texts.get(R.string.pair_wrong_pin);
            case ALREADY_IN_PROGRESS: return Texts.get(R.string.pair_busy);
            default: return Texts.get(R.string.pair_refused);
        }
    }

    private static String text(Exception e) { return e.getMessage() != null ? e.getMessage() : e.toString(); }

    // ================= 신원 · 인증서 =================
    private static X509Certificate certOf(StreamPc pc) throws CertificateException {
        return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(pc.serverCert()));
    }

    /** 이 폰의 클라이언트 인증서·키 (files/moonlight/). 처음 부를 때 만든다 (RSA 2048, 1초쯤) */
    private synchronized AndroidCryptoProvider crypto() {
        if (crypto == null) crypto = new AndroidCryptoProvider(app);
        return crypto;
    }

    /** PC 가 이 클라이언트를 알아보는 ID (16진수 16자리). 상류 IdentityManager 와 같은 모양이고 한 번 만들어 간직한다 */
    private synchronized String uniqueId() {
        String id = prefs.getString("uniqueId", null);
        if (id == null) {
            id = String.format(Locale.US, "%016x", new SecureRandom().nextLong());
            prefs.edit().putString("uniqueId", id).apply();
        }
        return id;
    }

    // ================= 망 =================
    /**
     * 가까운 주소를 두드려 보는 시간 (ms). 같은 집의 PC 는 수 ms 에 답하고, 와이파이가 쉬는 0.2초(F-36)와 겹쳐도 이 안에 든다.
     * 밖에서는 이만큼 기다리고 다음 길로 간다: 묶은 길(#64)이 더하는 기다림도 사설 주소마다 많아야 이만큼이고, VPN 이 막으면 바로 돌아온다
     */
    private static final int KNOCK_TIMEOUT_MS = 400;

    /** 주소가 여럿인 PC 에서 두드려 답하는 첫 주소의 것 (가까운 것부터, 마지막 주소는 두드리지 않고 고른다). 하나뿐이면 그대로 */
    private StreamPc nearest(StreamPc pc) {
        List<StreamPc.Endpoint> routes = pc.routes();
        for (int i = 0; i < routes.size() - 1; i++) {
            StreamPc.Endpoint e = routes.get(i);
            if (knock(e, null) == Knock.ANSWERED) return pc.at(e.address, e.port);
        }
        StreamPc.Endpoint e = routes.get(routes.size() - 1);
        return pc.at(e.address, e.port);
    }

    private enum Knock {
        ANSWERED, SILENT,
        /** 소켓을 망에 묶지 못했다: 우회를 허락하지 않는 VPN 이 켜져 있다 (netd 가 EPERM 을 준다) */
        DENIED
    }

    /** 그 주소의 HTTP 포트가 TCP 로 답하는가 (일꾼 스레드). bound 가 있으면 그 망에 묶은 소켓으로 */
    private Knock knock(StreamPc.Endpoint e, Network bound) {
        long t0 = SystemClock.uptimeMillis();
        try (Socket s = new Socket()) {
            if (bound != null) bound.bindSocket(s);
            s.connect(new InetSocketAddress(e.address, e.port), KNOCK_TIMEOUT_MS);
            return Knock.ANSWERED;
        } catch (IOException | RuntimeException ex) {
            if (bound != null && ex.getCause() instanceof ErrnoException errno && errno.errno == OsConstants.EPERM) return Knock.DENIED;
            info("PC 주소 " + e.spec() + (bound != null ? " (와이파이에 묶음)" : "") + " 는 답이 없다 ("
                    + (SystemClock.uptimeMillis() - t0) + "ms): 다음 길로");
            return Knock.SILENT;
        }
    }

    /** PC 주소(숫자 주소나 이름)를 풀어 낸다. 못 풀면 빈 목록 (일꾼 스레드) */
    private List<InetAddress> resolve(String address) {
        try {
            return Arrays.asList(InetAddress.getAllByName(address));
        } catch (UnknownHostException e) {
            warn("PC 주소를 풀지 못함: " + address);
            return new ArrayList<>();
        }
    }

    /**
     * 와이파이(와 유선 랜)에서 게이트웨이 없이 바로 닿는 주소 묶음. VPN 망은 뺀다: tailnet 은 "바로 닿는" 길로 보여도 터널이다.
     * 활성 망만 보지 않고 모든 망을 본다: 활성 망이 VPN(exit node)이어도 와이파이는 그 아래에 붙어 있다
     */
    private List<StreamRoute.Prefix> onLinkPrefixes() {
        List<StreamRoute.Prefix> out = new ArrayList<>();
        for (Network n : lans()) out.addAll(onLinkPrefixes(n));
        return out;
    }

    /** 그 망에서 게이트웨이 없이 바로 닿는 주소 묶음 */
    private List<StreamRoute.Prefix> onLinkPrefixes(Network n) {
        List<StreamRoute.Prefix> out = new ArrayList<>();
        try {
            LinkProperties lp = app.getSystemService(ConnectivityManager.class).getLinkProperties(n);
            if (lp == null) return out;
            for (RouteInfo r : lp.getRoutes()) {
                if (r.hasGateway()) continue;
                if (Api.android13() && r.getType() != RouteInfo.RTN_UNICAST) continue;
                IpPrefix dest = r.getDestination();
                if (dest.getPrefixLength() == 0) continue;   // 기본 경로는 "같은 망" 이 아니다
                out.add(new StreamRoute.Prefix(dest.getAddress().getAddress(), dest.getPrefixLength()));
            }
        } catch (RuntimeException e) {
            warn("망 정보를 읽지 못함", e);
        }
        return out;
    }

    /** 붙어 있는 와이파이·유선 망. VPN 은 뺀다 (VPN 망은 밑에 깔린 와이파이의 표시도 함께 단다) */
    private List<Network> lans() {
        List<Network> out = new ArrayList<>();
        try {
            ConnectivityManager cm = app.getSystemService(ConnectivityManager.class);
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(n);
                if (caps == null || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) out.add(n);
            }
        } catch (RuntimeException e) {
            warn("망 정보를 읽지 못함", e);
        }
        return out;
    }

    /** 이 앱의 활성 망이 아닌 와이파이·유선 망 (#64). 활성 망이 와이파이 자신이면 소켓을 묶어도 달라지는 것이 없어 뺀다 */
    private List<Network> lansAside() {
        List<Network> out = lans();
        if (!out.isEmpty()) out.remove(app.getSystemService(ConnectivityManager.class).getActiveNetwork());
        return out;
    }

    @NotShown("로그")
    private String vpnLine(boolean through) {
        return !vpnOn() ? "VPN 꺼짐" : through ? "VPN 을 지남" : "VPN 은 켜져 있고 이 스트림은 지나지 않음";
    }

    /** 이 앱이 VPN 을 쓰고 있는지 (VPN 앱이 이 앱을 빼 두었으면 아니다) */
    private boolean vpnOn() {
        try {
            ConnectivityManager cm = app.getSystemService(ConnectivityManager.class);
            NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
            return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        } catch (RuntimeException e) {
            warn("VPN 이 켜졌는지 보지 못함", e);
            return false;
        }
    }

    // 안드로이드 12 부터는 NetworkCapabilities 로도 주지만 11 에서는 이것뿐이다. 세기·속도·채널은 위치 권한 없이 나온다
    @NotShown("로그")
    @SuppressWarnings("deprecation")
    private String wifiLine() {
        try {
            WifiInfo w = app.getSystemService(WifiManager.class).getConnectionInfo();
            return BadSpell.wifi(w.getRssi(), w.getTxLinkSpeedMbps(), w.getRxLinkSpeedMbps(), w.getFrequency());
        } catch (RuntimeException e) {
            warn("와이파이 세기를 읽지 못함", e);
            return "와이파이 모름";
        }
    }

    /** 폰의 열 상태: 0 보통 ~ 6 곧 꺼짐 (PowerManager.THERMAL_STATUS_*). 3 부터는 폰이 느려진다 */
    private int thermal() { return app.getSystemService(PowerManager.class).getCurrentThermalStatus(); }

    /**
     * 묶지 않은 소켓이 그 주소로 갈 때 VPN 을 지나는지: UDP 소켓을 연결해(패킷은 나가지 않는다) 안드로이드가 고른 내 주소가 VPN 망의 것인지 본다.
     * VPN 이 그 대역을 빼 두었으면 와이파이의 주소가 나온다 (일꾼 스레드)
     */
    private boolean throughVpn(StreamPc.Endpoint e) {
        try (DatagramSocket s = new DatagramSocket()) {
            s.connect(new InetSocketAddress(e.address, e.port));
            InetAddress mine = s.getLocalAddress();
            ConnectivityManager cm = app.getSystemService(ConnectivityManager.class);
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(n);
                LinkProperties lp = cm.getLinkProperties(n);
                if (caps == null || lp == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
                for (LinkAddress a : lp.getLinkAddresses()) if (a.getAddress().equals(mine)) return true;
            }
        } catch (IOException | RuntimeException ex) {
            warn("VPN 을 지나는지 보지 못함", ex);
        }
        return false;
    }

    /** 그 주소로 갈 때 묶을 망: 게이트웨이 없이 바로 닿는 망, 없으면 처음 것 (공유기 너머의 다른 사설 대역) */
    private Network lanFor(StreamPc.Endpoint e, List<Network> lans) {
        for (Network n : lans)
            if (StreamRoute.decide(resolve(e.address), onLinkPrefixes(n)).local) return n;
        return lans.get(0);
    }

    // ================= 와이파이 =================
    /**
     * 스트림 중 와이파이가 절전·스캔으로 지연을 만들지 않게 한다. 상류 Game 은 WIFI_MODE_FULL_HIGH_PERF 도 함께 잡는데,
     * 그 모드는 Android 14 부터 저지연 모드로 바뀌어 처리되므로 저지연 하나만 잡는다.
     * 이 잠금은 앱이 앞에 있고 화면이 켜져 있을 때만 듣는다 (안드로이드 제약).
     */
    private void acquireWifiLock() {
        try {
            if (lowLatencyLock == null) {
                WifiManager wm = app.getApplicationContext().getSystemService(WifiManager.class);
                if (wm == null) return;
                lowLatencyLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "deck:moonlight-latency");
                lowLatencyLock.setReferenceCounted(false);
            }
            lowLatencyLock.acquire();
            info("와이파이 저지연 잠금(WIFI_MODE_FULL_LOW_LATENCY) 잡음");
        } catch (SecurityException e) {
            warn("와이파이 잠금 실패", e);
        }
    }

    private void releaseWifiLock() {
        if (lowLatencyLock != null && lowLatencyLock.isHeld()) lowLatencyLock.release();
    }

    /**
     * 같은 망의 멀티캐스트(mDNS)를 받게 한다. 켜 두면 와이파이가 쉬지 못하니 찾는 동안만 켠다.
     * 집 와이파이에서 PC 를 찾는 화면(#88)이 쓴다. 지금은 쓰는 곳이 없다 (권한 CHANGE_WIFI_MULTICAST_STATE 는 매니페스트에 있다).
     */
    public void setMulticast(boolean on) {
        try {
            if (multicastLock == null) {
                WifiManager wm = app.getApplicationContext().getSystemService(WifiManager.class);
                if (wm == null) return;
                multicastLock = wm.createMulticastLock("deck:moonlight-mdns");
                multicastLock.setReferenceCounted(false);
            }
            if (on) multicastLock.acquire();
            else if (multicastLock.isHeld()) multicastLock.release();
        } catch (SecurityException e) {
            warn("멀티캐스트 잠금 실패", e);
        }
    }

    // ================= GL 렌더러 이름 =================
    /**
     * GPU 이름(GL_RENDERER, 예: "Adreno (TM) 750"). 상류 MediaCodecHelper 가 디코더 허용 목록을 정할 때 본다.
     * 상류는 첫 화면의 GLSurfaceView 에서 얻는데, Deck 은 화면 없는 1x1 pbuffer 로 한 번 읽는다 (일꾼 스레드).
     */
    private synchronized String glRenderer() {
        if (glRenderer != null) return glRenderer;
        String name = "";
        try {
            EGLDisplay display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            int[] version = new int[2];
            if (EGL14.eglInitialize(display, version, 0, version, 1)) {
                EGLConfig[] configs = new EGLConfig[1];
                int[] count = new int[1];
                int[] want = {EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE};
                if (EGL14.eglChooseConfig(display, want, 0, configs, 0, 1, count, 0) && count[0] > 0) {
                    EGLContext context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                            new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
                    EGLSurface pbuffer = EGL14.eglCreatePbufferSurface(display, configs[0],
                            new int[]{EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
                    if (EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)) {
                        String s = GLES20.glGetString(GLES20.GL_RENDERER);
                        if (s != null) name = s;
                    }
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                    EGL14.eglDestroySurface(display, pbuffer);
                    EGL14.eglDestroyContext(display, context);
                    // eglTerminate 는 부르지 않는다: 기본 디스플레이는 이 프로세스의 화면 그리기(HWUI)와 함께 쓴다
                }
            }
        } catch (RuntimeException e) {
            warn("GL 렌더러 이름을 읽지 못함", e);
        }
        info("GL 렌더러: " + name);
        glRenderer = name;
        return name;
    }

    // ================= 저장 =================
    /** 스트림 PC 와 화질 설정을 SharedPreferences("moonlight")에 둔다. PC 인증서는 공개 정보라 암호화하지 않는다 */
    public static final class PrefsStore implements MoonlightStream.Store {
        private final SharedPreferences prefs;

        public PrefsStore(Context app) { prefs = app.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

        /** "pc" 는 고른 PC (예전 판의 하나뿐인 PC 와 같은 자리), "pcs" 는 페어링한 PC 모두 (#229). "pcs" 가 없으면 "pc" 하나 */
        @Override public StreamPc lastPc() { return StreamPc.fromJson(prefs.getString("pc", null)); }
        @Override public void savePc(StreamPc pc) {
            prefs.edit().putString("pcs", StreamPc.encodeList(StreamPc.put(pcs(), pc))).putString("pc", pc.toJson()).apply();
        }
        @Override public java.util.List<StreamPc> pcs() {
            if (prefs.contains("pcs")) return StreamPc.decodeList(prefs.getString("pcs", ""));
            return MoonlightStream.Store.super.pcs();
        }
        @Override public void selectPc(StreamPc pc) { savePc(pc); }
        @Override public void removePc(String uuid) {
            java.util.List<StreamPc> left = pcs();
            left.removeIf(p -> p.uuid.equals(uuid));
            SharedPreferences.Editor e = prefs.edit().putString("pcs", StreamPc.encodeList(left));
            StreamPc cur = lastPc();
            if (cur != null && cur.uuid.equals(uuid)) {
                if (left.isEmpty()) e.remove("pc"); else e.putString("pc", left.get(0).toJson());
            }
            e.apply();
        }
        @Override public void clear() { prefs.edit().clear().apply(); }
        @Override public String setting(String key) { return prefs.getString("set." + key, null); }
        @Override public void setSetting(String key, String value) {
            if (value == null) prefs.edit().remove("set." + key).apply();
            else prefs.edit().putString("set." + key, value).apply();
        }
    }
}
