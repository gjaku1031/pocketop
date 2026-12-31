package io.github.gjaku1031.pocketop.media;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioRecordingConfiguration;
import android.media.AudioRouting;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.ShownText;

import java.io.FileDescriptor;
import java.io.IOException;
import java.util.List;

/**
 * 폰 마이크 → 게스트: 소리 내보내기({@code gui.AudioOut})의 거울. AudioRecord(48kHz s16le 모노)로 받아 게스트
 * pulseaudio 의 module-pipe-source 가 읽는 파이프(/run/pocketop/mic.fifo, 소스 'Pocketop 마이크')에 쓴다 (ADR-0007).
 * 메인 프로세스에서 돈다 (포그라운드 서비스와 같은 프로세스).
 * <ul>
 * <li>게스트가 그 소스를 쓰는 동안({@link #want})만 AudioRecord 를 연다: 안 쓰는 동안 폰 마이크 표시(초록 점)가 뜨지 않는다.</li>
 * <li>소스는 {@code MIC} 이고 기기의 메아리 지우기(AEC)·잡음 줄이기(NS)를 붙이지 않는다 (실측, 사용자 12-07): 폰 마이크에서
 *     VOICE_COMMUNICATION 은 모니터(HDMI) 스피커 소리를 6~9 dB 더 담았다. 기기 AEC 가 HDMI 로 나간 소리를 기준으로 삼지 못하고 키움만
 *     더해진다. 메아리·잡음은 게스트 Chrome(WebRTC) 이 지운다.</li>
 * <li>장치 글({@link #device})은 실제 경로: 녹음을 시작한 직후의 {@code getRoutedDevice()} 는 한 단계 전 장치일 수 있어 (F-46),
 *     경로 변경 알림({@link AudioRouting.OnRoutingChangedListener})이 올 때마다 다시 센다.</li>
 * <li>장치는 사용자가 고른 것 ({@link MicChoice}, 사용자 12-06 '마이크 고르기'): 기본 폰 내장. 고른 장치가 빠져 있으면 내장으로 쓰고
 *     {@link Listener#onFallback} 로 알린다. 장치가 붙고 빠질 때와 고르기가 바뀔 때 쓰는 중에도 바로 다시 연다.</li>
 * <li>블루투스는 고른 경우에만 통신 장치(SCO)로 잡는다. 켜는 동안 안드로이드가 소리를 통화 음질로 바꾸고, 끄면 SCO 를 풀어 원래대로
 *     돌아온다. 소리 내보내기(AudioOut) 경로는 건드리지 않는다. MIC 소스도 통신 장치를 잡으면 입력이
 *     {@code AUDIO_DEVICE_IN_BLUETOOTH_SCO_HEADSET} 으로 간다 (실측, AirPods Pro). BLE 헤드셋(TYPE_BLE_HEADSET)은 재지 않았다.</li>
 * <li>'무음' 을 고르면 AudioRecord 를 열지 않고(초록 점 없음, 권한도 묻지 않는다) 0 을 실제 시간 박자로 보낸다 ({@link State#MUTED}).</li>
 * <li>막혔을 때(통화 중·다른 앱이 마이크를 가져감) 회의를 끊지 않는다: 안드로이드가 주는 무음, 또는 AudioRecord 를 못 열면 이쪽이 만든
 *     무음을 이어 보낸다. 까닭은 {@link Listener#onBlocked} 로 (머리줄 '통화 중 — 마이크 꺼짐'). 풀리면 저절로 다시 붙는다.</li>
 * </ul>
 * 파이프는 pulse 가 읽고 쓰기 둘 다로 열어 두므로 (module-pipe-source.c: pa_open_cloexec(filename, O_RDWR, 0)) 쓰는 쪽이 없어도 pulse 는 멈추지 않는다. 이쪽은 막히지 않게 열고 써서,
 * pulse 가 읽지 않으면 그 10ms 묶음을 버린다. 오래 읽지 않으면 마이크를 닫고 다시 읽을 때 연다 ({@link MicPipe}).
 */
final class MicIn {
    static final String TAG = "PocketopMic";
    static final int RATE = MicDemand.RATE, FRAME = 2;
    /** 10ms 묶음 = 960 바이트: PIPE_BUF(4096) 안이라 막히지 않게 쓸 때 한 번에 다 쓰이거나 하나도 안 쓰인다 */
    static final int CHUNK = RATE * FRAME / 100;
    /** AudioRecord 를 못 열었을 때 다시 해 보는 간격 (그동안은 무음을 보낸다) */
    static final long REOPEN_MS = 1000;

    /** ON = 폰 마이크를 열어 보냄, MUTED = 게스트는 쓰는 중이지만 '무음' 을 골라 0 을 보냄 */
    enum State { OFF, ON, MUTED, NO_PERMISSION }

    /** 게스트의 소리 서버가 읽는 통로 ({@code Guest#microphone}) */
    interface Pipe {
        /** @return 막히지 않게 연 쓰는 쪽. 읽는 쪽이 없으면 던진다 */
        FileDescriptor open() throws IOException;
    }

    interface Listener {
        void onState(State s);
        /** 막힌 까닭 (null = 풀림). 막힌 동안에도 상태는 ON 이다 (무음을 보낸다) */
        void onBlocked(ShownText why);
        /** 고른 장치가 없어 폰 내장으로 쓰는 중(true)·고른 것을 씀(false) */
        void onFallback(boolean fallback);
    }

    private final Context ctx;
    private final Pipe pipe;
    private final Listener listener;
    private final AudioManager am;
    private final MicLoop loop = new MicLoop(new Work(), SystemClock::uptimeMillis, REOPEN_MS, 5 * REOPEN_MS);
    private boolean started;
    private volatile State state = State.OFF;
    private volatile ShownText blocked;
    /** 지금 쓰는 장치 글 ({@link MicChoice#routed}, '무음', 안 쓰면 "-"). 녹음 중의 값은 {@link #sessionLock} 안에서 바꾼다 (경로 변경 알림과 한 줄로) */
    private volatile String device = "-";
    /** 무음을 골랐을 때의 장치 글 */
    @NotShown("로그와 디버그 답")
    private static final String MUTED = "무음";
    /** 지금 AudioRecord 의 세션 (막힘 알림이 우리 것인지 가린다). 없으면 0. 바꾸기와 막힘 판정은 {@link #sessionLock} 안에서 */
    private volatile int session;
    /**
     * 세션 바꾸기와 막힘 판정을 한 줄로: 메인 스레드의 {@link #silencedCheck} 가 옛 세션을 보고 '막힘' 을 거는 사이 녹음 스레드가 끄며
     * 막힘을 지우면, 끈 뒤에 '막힘' 이 남는다 (리뷰 지적)
     */
    private final Object sessionLock = new Object();
    /** 지금 녹음 (경로 변경 알림이 우리 것인지 가린다, 닫기 전에 null). {@link #sessionLock} */
    private AudioRecord current;
    /** {@link #device} 를 경로 변경 알림으로 센 녹음: 알림이 센 값을 시작 때 센 (더 오래된) 값이 덮지 않게. {@link #sessionLock} */
    private AudioRecord deviceFor;
    /** 메인 스레드: 녹음 무음 처리·장치 붙고 빠짐·경로 변경 알림을 받는다 */
    private final Handler main = new Handler(Looper.getMainLooper());
    /** 고른 마이크 열쇠 ({@link MicChoice}) */
    private volatile String choice = MicChoice.BUILTIN;
    /** 장치·고르기가 바뀐 횟수: 녹음 스레드가 보고 쓸 장치를 다시 셈한다 */
    private volatile int routeGen;
    private volatile boolean fallback;

    MicIn(Context ctx, Pipe pipe, Listener listener) {
        this.ctx = ctx;
        this.pipe = pipe;
        this.listener = listener;
        am = ctx.getSystemService(AudioManager.class);
        // 다른 앱(통화 등)이 마이크를 가져가면 안드로이드는 우리 녹음을 '무음 처리(silenced)'로 바꾼다: 그 바뀜을 듣는다
        am.registerAudioRecordingCallback(new AudioManager.AudioRecordingCallback() {
            @Override public void onRecordingConfigChanged(List<AudioRecordingConfiguration> configs) { silencedCheck(configs); }
        }, main);
        // 이어폰을 빼거나 꽂으면 쓸 장치를 다시 셈한다 (고른 것이 빠지면 내장으로, 다시 붙으면 고른 것으로)
        am.registerAudioDeviceCallback(new android.media.AudioDeviceCallback() {
            @Override public void onAudioDevicesAdded(AudioDeviceInfo[] d) { routeGen++; }
            @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] d) { routeGen++; }
        }, main);
    }

    /** 고른 마이크 열쇠를 바꾼다: 쓰는 중이면 바로, 권한을 기다리던 중이면 다시 해 본다 ('무음' 은 권한이 없어도 된다) */
    void setChoice(String key) {
        choice = key == null || key.isEmpty() ? MicChoice.BUILTIN : key;
        routeGen++;
        retry();
    }

    String choice() { return choice; }
    boolean fallback() { return fallback; }

    /** 지금 붙은 입력 장치들 */
    static List<MicChoice.Dev> devices(AudioManager am) {
        List<MicChoice.Dev> out = new java.util.ArrayList<>();
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) out.add(dev(d));
        return out;
    }

    /** 고를 목록 (맨 끝 '무음') */
    List<MicChoice.Entry> entries() { return MicChoice.list(devices(am)); }

    /** 지금 쓸 것 */
    MicChoice.Pick pick() { return MicChoice.resolve(choice, entries()); }

    /** AudioRecord 에 걸 선호 장치. 폰 내장이면 걸지 않는다(null): 안드로이드가 소스에 맞는 내장 마이크를 고르게 (리뷰 지적) */
    private AudioDeviceInfo preferred(MicChoice.Pick p) {
        return p.entry == null || MicChoice.BUILTIN.equals(p.entry.key) ? null : info(p.dev());
    }

    private AudioDeviceInfo info(MicChoice.Dev d) {
        if (d == null) return null;
        for (AudioDeviceInfo i : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) if (i.getId() == d.id) return i;
        return null;
    }

    State state() { return state; }
    String device() { return device; }
    ShownText blocked() { return blocked; }

    void start() {
        synchronized (loop) {
            if (started) return;
            started = true;
        }
        new Thread(loop::run, "pocketop-mic").start();
    }

    /** 게스트가 Pocketop 마이크 소스를 쓰기 시작(true)·그만(false) */
    void want(boolean w) { loop.want(w); }

    /** 권한이 바뀌었을 수 있다: 쓰는 중인데 못 열었으면 다시 */
    void retry() { loop.retry(); }

    private void report(State s) {
        if (state == s) return;
        state = s;
        Log.i(TAG, "마이크 " + s);
        listener.onState(s);
    }

    private void block(ShownText why) {
        if (java.util.Objects.equals(blocked, why)) return;
        blocked = why;
        Log.i(TAG, why == null ? "마이크 막힘 풀림" : "마이크 막힘: " + why);
        listener.onBlocked(why);
    }

    /** 녹음을 언제 하는지는 {@link MicLoop} 이 정한다 */
    private final class Work implements MicLoop.Work {
        @Override public MicLoop.Ended record() { return MicIn.this.record(); }

        /** 권한 없음은 같은 값이면 다시 알리지 않는다: 거절한 뒤 권한 창이 되풀이해 뜨지 않게 (게스트가 다시 열 때 한 번 더 묻는다) */
        @Override public void ended(MicLoop.Ended how) { report(how == MicLoop.Ended.NO_PERMISSION ? State.NO_PERMISSION : State.OFF); }

        @Override public void noPipe(boolean yes) { block(yes ? ShownText.of(R.string.block_mic_source) : null); }
    }

    private boolean permitted() {
        return ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private static boolean same(MicChoice.Pick a, MicChoice.Pick b) {
        if (a.mute != b.mute) return false;
        MicChoice.Dev x = a.dev(), y = b.dev();
        return x == null ? y == null : y != null && x.id == y.id;
    }

    private void fallback(boolean f) {
        if (fallback == f) return;
        fallback = f;
        Log.i(TAG, f ? "고른 마이크(" + io.github.gjaku1031.pocketop.log.Masked.of(MicChoice.label(choice)) + ")가 없음: 폰 마이크로" : "고른 마이크를 씀");
        listener.onFallback(f);
    }

    /** 게스트가 쓰는 동안 받아서(또는 '무음' 이면 0 을) 파이프에 쓴다. 그만 쓰거나 더 쓸 수 없으면 돌아온다 */
    private MicLoop.Ended record() {
        int gen = routeGen;
        MicChoice.Pick pick = pick();
        if (!pick.mute && !permitted()) return MicLoop.Ended.NO_PERMISSION;
        FileDescriptor fd;
        try {
            fd = pipe.open();
        } catch (IOException e) {
            Log.w(TAG, "마이크 통로 열기: " + e + (e.getCause() == null ? "" : " (" + e.getCause() + ")"));
            return MicLoop.Ended.PIPE;
        }
        AudioDeviceInfo want = preferred(pick);
        boolean sco = pick.bluetooth() && Sco.acquire(am, want);
        Recorder rec = null;
        long chunks = 0, dropped = 0, filled = 0, nextOpen = 0;
        byte[] buf = new byte[CHUNK];
        byte[] silence = new byte[CHUNK];
        MicLoop.Ended how = MicLoop.Ended.UNWANTED;
        MicPipe to = new MicPipe(end(fd), SystemClock::uptimeMillis);
        fallback(pick.fallback);
        report(pick.mute ? State.MUTED : State.ON);
        block(null);   // 통로가 없다고 말해 두었을 수 있다
        if (pick.mute) device = MUTED;
        try {
            while (loop.wanted()) {
                if (gen != routeGen) {
                    // 장치가 붙고 빠졌거나 고르기가 바뀜: 쓸 것이 달라졌으면 지금 것을 닫고 새로 (쓰는 중에도 바로)
                    gen = routeGen;
                    MicChoice.Pick np = pick();
                    fallback(np.fallback);
                    if (!same(pick, np)) {
                        Log.i(TAG, "마이크 바꿈: " + (np.mute ? "무음" : np.entry == null ? "기본" : io.github.gjaku1031.pocketop.log.Masked.of(np.entry.label)));
                        synchronized (sessionLock) { forget(); block(null); }
                        if (rec != null) { rec.close(); rec = null; }
                        if (sco) { Sco.release(am); sco = false; }
                        pick = np;
                        if (!pick.mute && !permitted()) { how = MicLoop.Ended.NO_PERMISSION; break; }
                        want = preferred(pick);
                        sco = pick.bluetooth() && Sco.acquire(am, want);
                        nextOpen = 0;
                        device = pick.mute ? MUTED : "-";
                        report(pick.mute ? State.MUTED : State.ON);
                    }
                }
                if (!pick.mute && rec == null && SystemClock.uptimeMillis() >= nextOpen) {
                    AudioDeviceInfo asked = want;
                    rec = Recorder.open(asked, router -> routed((AudioRecord) router, asked), main);
                    if (rec == null) {
                        nextOpen = SystemClock.uptimeMillis() + REOPEN_MS;
                        block(ShownText.of(R.string.block_mic_taken));
                    } else {
                        synchronized (sessionLock) {
                            session = rec.r.getAudioSessionId();
                            current = rec.r;
                        }
                        // 시작 직후의 경로라 한 단계 전 장치일 수 있다 (F-46): 바뀌면 routed 가 '마이크 경로' 로 다시 남긴다.
                        // current 를 건 뒤에 세므로 그 전에 와서 버린 알림보다 새 값이다. 그사이 알림이 센 값(deviceFor)은 덮지 않는다
                        String d = describe(rec.r, asked);
                        synchronized (sessionLock) {
                            if (deviceFor != rec.r) device = d;
                            Log.i(TAG, "마이크 켬: 장치 " + device);
                        }
                        silencedCheck(am.getActiveRecordingConfigurations());
                    }
                }
                byte[] out;
                int n;
                if (rec != null) {
                    n = rec.r.read(buf, 0, buf.length);
                    if (n < 0) {
                        // 안드로이드 오디오 서버가 다시 떴다 등 (ERROR_DEAD_OBJECT): 닫고 다시 연다, 그동안 무음
                        Log.w(TAG, "AudioRecord.read " + n);
                        synchronized (sessionLock) { forget(); device = "-"; }
                        rec.close();
                        rec = null;
                        continue;
                    }
                    if (n == 0) continue;
                    out = buf;
                } else {
                    // AudioRecord 가 없다('무음' 을 골랐거나 못 열었다): 회의가 끊기지 않게 0 을 실제 시간 박자로
                    // (파이프 소스에는 시계가 없어 이쪽이 박자를 낸다)
                    SystemClock.sleep(10);
                    out = silence;
                    n = CHUNK;
                    if (!pick.mute) filled++;
                }
                chunks++;
                MicPipe.Put put = to.put(out, n - n % FRAME);
                if (put == MicPipe.Put.GONE) { how = MicLoop.Ended.PIPE; break; }
                if (put == MicPipe.Put.SENT) continue;
                dropped++;   // 게스트가 아직 읽지 않음: 이 묶음은 버린다
                if (put == MicPipe.Put.DROPPED) continue;
                Log.w(TAG, "우분투가 마이크를 읽지 않음: 다시 읽을 때까지 닫는다");
                synchronized (sessionLock) { forget(); block(null); device = "-"; }
                if (rec != null) { rec.close(); rec = null; }
                if (sco) { Sco.release(am); sco = false; }
                report(State.OFF);
                if (!to.awaitReader(loop::wanted)) break;
                Log.i(TAG, "우분투가 마이크를 다시 읽음");
                // 그사이 장치나 권한이 바뀌었을 수 있다
                gen = routeGen;
                pick = pick();
                fallback(pick.fallback);
                if (!pick.mute && !permitted()) { how = MicLoop.Ended.NO_PERMISSION; break; }
                want = preferred(pick);
                sco = pick.bluetooth() && Sco.acquire(am, want);
                nextOpen = 0;
                if (pick.mute) device = MUTED;
                report(pick.mute ? State.MUTED : State.ON);
            }
        } catch (IOException e) {
            Log.w(TAG, "마이크 통로가 끊김: " + e);
            how = MicLoop.Ended.PIPE;
        } finally {
            synchronized (sessionLock) { forget(); block(null); device = "-"; }
            if (rec != null) rec.close();
            if (sco) Sco.release(am);
            try { Os.close(fd); } catch (ErrnoException ignored) { }
            fallback(false);
            Log.i(TAG, "마이크 끔: 묶음 " + chunks + ", 버림 " + dropped + ", 채운 무음 " + filled);
        }
        return how;
    }

    /** 우리 녹음이 무음 처리됐나 (다른 앱이 마이크를 가져감, 통화 중). 메인 스레드 또는 녹음 스레드 */
    private void silencedCheck(List<AudioRecordingConfiguration> configs) {
        synchronized (sessionLock) {
            int s = session;
            if (s == 0) return;
            for (AudioRecordingConfiguration c : configs) {
                if (c.getClientAudioSessionId() != s) continue;
                if (!c.isClientSilenced()) { block(null); return; }
                int mode = am.getMode();
                block(ShownText.of(mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_CALL_SCREENING
                        ? R.string.block_mic_call : R.string.block_mic_taken));
                return;
            }
        }
    }

    /**
     * 통로의 이쪽 끝. avf 판에서는 게스트의 데몬이 죽어도 relay 가 앱이 보내는 것을 받아 버려 쓰기가 실패하지 않는다. 통로로 오는 것은 없으므로
     * 읽을 것이 있으면 끝난 것이다. 지금 판의 파이프는 읽는 쪽이 없어지면 여기서도 알려진다 (POLLERR)
     */
    private static MicPipe.End end(FileDescriptor fd) {
        StructPollfd p = new StructPollfd();
        p.fd = fd;
        return new MicPipe.End() {
            @Override public int write(byte[] b, int n) throws IOException {
                try {
                    return Os.write(fd, b, 0, n);
                } catch (ErrnoException e) {
                    if (e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EINTR) return -1;
                    throw new IOException(e);
                }
            }

            @Override public boolean room(int ms) throws IOException {
                p.events = (short) (ms == 0 ? OsConstants.POLLIN : OsConstants.POLLIN | OsConstants.POLLOUT);
                try {
                    if (Os.poll(new StructPollfd[] {p}, ms) == 0) return false;
                } catch (ErrnoException e) {
                    if (e.errno == OsConstants.EINTR) return false;
                    throw new IOException(e);
                }
                if ((p.revents & ~OsConstants.POLLOUT) != 0) throw new IOException("the reader is gone");
                return true;
            }
        };
    }

    /**
     * 지금 녹음을 놓는다 ({@link #sessionLock} 안에서, 그 녹음을 닫기 전에): 닫는 사이·닫은 뒤에 오는 늦은 알림(경로 변경·무음 처리)이
     * 닫은 녹음을 지금 것으로 보지 않게
     */
    private void forget() {
        session = 0;
        current = null;
        deviceFor = null;
    }

    /**
     * 경로 변경 알림 (메인 스레드): 지금 녹음의 것이고 장치가 달라졌으면 장치 글을 바꾸고 남긴다. 닫은 녹음의 늦은 알림은 버린다
     * ({@link #forget} 을 닫기 전에 부른다). {@code getRoutedDevice()} 는 binder 라 잠금 밖에서 센다
     */
    private void routed(AudioRecord r, AudioDeviceInfo asked) {
        synchronized (sessionLock) { if (r != current) return; }
        String d = describe(r, asked);
        synchronized (sessionLock) {
            if (r != current) return;
            deviceFor = r;
            if (d.equals(device)) return;
            device = d;
            Log.i(TAG, "마이크 경로: 장치 " + d);
        }
    }

    private static String describe(AudioRecord r, AudioDeviceInfo asked) {
        return MicChoice.routed(dev(r.getRoutedDevice()), dev(asked));
    }

    private static MicChoice.Dev dev(AudioDeviceInfo d) {
        return d == null ? null : new MicChoice.Dev(d.getId(), d.getType(), String.valueOf(d.getProductName()));
    }

    /** AudioRecord 와 그 경로 변경 알림 */
    private static final class Recorder {
        final AudioRecord r;
        final AudioRouting.OnRoutingChangedListener onRoute;

        private Recorder(AudioRecord r, AudioRouting.OnRoutingChangedListener onRoute) { this.r = r; this.onRoute = onRoute; }

        /**
         * 열고 녹음을 시작한다. 못 열거나 시작하지 못하면 null. RECORD_AUDIO 는 부르는 쪽({@link #loop})이 앞에서 본다.
         * 경로가 바뀔 때마다 {@code onRoute} 를 {@code h} 에서 부른다 (닫을 때 뗀다)
         */
        @android.annotation.SuppressLint("MissingPermission")
        static Recorder open(AudioDeviceInfo want, AudioRouting.OnRoutingChangedListener onRoute, Handler h) {
            int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            AudioRecord r = null;
            Recorder rec = null;
            try {
                // MIC: 기기 AEC·NS 를 붙이지 않는다 (맨 위 설명)
                r = new AudioRecord.Builder()
                        .setAudioSource(MediaRecorder.AudioSource.MIC)
                        .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE)
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
                        .setBufferSizeInBytes(Math.max(min, RATE * FRAME / 10))   // 100ms
                        .build();
                if (r.getState() != AudioRecord.STATE_INITIALIZED) { Log.w(TAG, "AudioRecord 를 만들지 못함"); r.release(); return null; }
                if (want != null) r.setPreferredDevice(want);
                r.addOnRoutingChangedListener(onRoute, h);
                rec = new Recorder(r, onRoute);
                r.startRecording();
                if (r.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                    Log.w(TAG, "녹음을 시작하지 못함");
                    rec.close();
                    return null;
                }
                return rec;
            } catch (Exception e) {
                Log.w(TAG, "AudioRecord 열기", e);
                // 경로 알림까지 붙였으면 떼고 닫는다
                if (rec != null) rec.close();
                else if (r != null) r.release();
                return null;
            }
        }

        void close() {
            r.removeOnRoutingChangedListener(onRoute);
            try { r.stop(); } catch (Exception ignored) { }
            r.release();
        }
    }

    /**
     * 블루투스 마이크 (SCO): 사용자가 블루투스 마이크를 고른 경우에만 통신 장치로 잡는다 (사용자 12-06, 붙어 있다고 저절로 쓰지 않는다).
     * 안드로이드 12+ 는 setCommunicationDevice, 11 은 startBluetoothSco. 마이크를 끄거나 다른 것을 고르면 놓아 데스크탑 소리 음질(A2DP)이 돌아온다
     */
    static final class Sco {
        private Sco() { }

        /** 그 블루투스 입력을 통신 장치로 잡는다. 잡았으면 true */
        static boolean acquire(AudioManager am, AudioDeviceInfo in) {
            if (in == null) return false;
            try {
                if (io.github.gjaku1031.pocketop.capability.Api.android12()) {
                    AudioDeviceInfo comm = null;
                    for (AudioDeviceInfo d : am.getAvailableCommunicationDevices()) {
                        if (!MicChoice.bluetooth(d.getType())) continue;
                        if (comm == null || d.getAddress().equals(in.getAddress())) comm = d;
                    }
                    if (comm == null || !am.setCommunicationDevice(comm)) { Log.w(TAG, "블루투스 통신 장치를 잡지 못함"); return false; }
                } else {
                    am.startBluetoothSco();
                    am.setBluetoothScoOn(true);
                }
                Log.i(TAG, "블루투스 마이크: " + io.github.gjaku1031.pocketop.log.Masked.of(in.getProductName()));
                return true;
            } catch (Exception e) {
                Log.w(TAG, "블루투스 마이크", e);
                return false;
            }
        }

        static void release(AudioManager am) {
            try {
                if (io.github.gjaku1031.pocketop.capability.Api.android12()) am.clearCommunicationDevice();
                else { am.setBluetoothScoOn(false); am.stopBluetoothSco(); }
                Log.i(TAG, "블루투스 마이크 놓음");
            } catch (Exception e) {
                Log.w(TAG, "블루투스 마이크 놓기", e);
            }
        }
    }
}
