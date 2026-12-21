package io.github.gjaku1031.pocketop.media;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 폰 미디어 음량과 데스크탑 음량을 하나로 묶는 일의 손발. 메인 프로세스에 하나이고, 데스크탑의 pulseaudio 가 붙어 있는 동안
 * ({@link GuestPulse#start}~{@link GuestPulse#stop}) 돈다. 무엇을 바꿀지는 {@link VolumeSync} 가 정한다.
 * <ul>
 * <li>폰 쪽: 음량·음소거 방송과 출력 장치 바뀜을 듣고, 바꿀 때는 {@code STREAM_MUSIC} 을 바꾼다. 폰의 볼륨 단추, 바깥 키보드의 볼륨 키
 *     (데스크탑이 앞이어도 안드로이드로 간다, {@code input.KeyRoute}), 소리 페이지의 막대, {@code pocketop audio volume} 이 모두 이 값을 바꾼다.</li>
 * <li>데스크탑 쪽: 게스트 출력({@value #SINK})의 일은 {@link PulseWatch} 가 알리고, 읽기·쓰기는 게스트 {@code pactl} 로 한다
 *     (KDE 소리 위젯과 KDE 의 볼륨 단축키가 바꾸는 값이다).</li>
 * <li>두 번 깎이지 않게 데스크탑 음량은 앱이 되돌린다 ({@code gui.GuestGain}): 그래서 읽은 데스크탑 음량을 소리를 내는 쪽에 알린다.
 *     써 넣는 중에 읽은 값은 옛 값일 수 있어 알리지 않고, 써 넣은 뒤 다시 읽어 알린다. 올리는 값은 써 넣기 전에 알린다.</li>
 * </ul>
 * 새 상주 프로세스를 띄우지 않는다: 감시는 마이크와 나눠 쓰는 {@code pactl subscribe} 하나이고, 읽기·쓰기는 그때만 도는 pactl 이다.
 * <p>
 * 폰 음량이 고정된 출력(안드로이드가 가장 큰 단계로 묶어 둔 장치)에서는 폰에 청해도 바뀌지 않는다: 그때는 맞춤을 쉬고 예전처럼
 * 데스크탑 음량이 소리를 깎게 둔다 (되돌리지 않는다). 출력 장치가 바뀌면 다시 맞춘다.
 */
public final class GuestVolume {
    static final String TAG = "PocketopVolume";
    /** 게스트 pulse.pa 의 module-pipe-sink 이름 ({@code gui.GuiService} 가 이 이름으로 만든다) */
    public static final String SINK = "pocketop";
    /** 데스크탑 음량을 읽는 게스트 명령: 영어 머리말로 (게스트 환경의 LANGUAGE=ko 를 지운다). pactl 15 부터 있는 get-sink-* 를 쓴다 */
    static final String READ = "export LC_ALL=C LANGUAGE=; pactl get-sink-volume " + SINK + "; pactl get-sink-mute " + SINK;
    /** 폰 음량 방송 (숨은 API 지만 오래된 이름이다): 음량이 바뀜 · 음소거가 바뀜 */
    static final String VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION", MUTE_CHANGED = "android.media.STREAM_MUTE_CHANGED_ACTION";
    static final String EXTRA_STREAM = "android.media.EXTRA_VOLUME_STREAM_TYPE";

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static GuestVolume instance;

    /**
     * 프로세스에 하나인 것을 얻는다.
     *
     * @param c 아무 Context
     * @return 프로세스에 하나인 것 (앱 Context 만 쥔다)
     */
    public static synchronized GuestVolume of(Context c) {
        if (instance == null) instance = new GuestVolume(c.getApplicationContext() != null ? c.getApplicationContext() : c);
        return instance;
    }

    /**
     * 폰 미디어 음량·음소거·출력 장치가 바뀔 때마다 알린다: 맞춤이 듣는 것과 같은 알림 (음량 방송, 출력 장치 콜백)이고
     * 맞춤이 도는지와 상관없다. 소리 페이지가 열린 동안 막대를 지금 값으로 다시 그리는 데 쓴다 (폴링 없이). 메인 스레드.
     *
     * @param c       아무 Context (앱 Context 로 듣는다)
     * @param changed 바뀔 때마다 메인 스레드에서 부른다
     * @return 부르면 그만 듣는다
     */
    public static Runnable watch(Context c, Runnable changed) {
        Context app = c.getApplicationContext() != null ? c.getApplicationContext() : c;
        AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override public void onReceive(Context x, Intent i) {
                if (i.getIntExtra(EXTRA_STREAM, AudioManager.STREAM_MUSIC) == AudioManager.STREAM_MUSIC) changed.run();
            }
        };
        AudioDeviceCallback d = new AudioDeviceCallback() {
            @Override public void onAudioDevicesAdded(AudioDeviceInfo[] x) { changed.run(); }
            @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] x) { changed.run(); }
        };
        IntentFilter f = new IntentFilter(VOLUME_CHANGED);
        f.addAction(MUTE_CHANGED);
        app.registerReceiver(r, f);
        am.registerAudioDeviceCallback(d, new Handler(Looper.getMainLooper()));
        return () -> {
            try { app.unregisterReceiver(r); } catch (IllegalArgumentException ignored) { }
            am.unregisterAudioDeviceCallback(d);
        };
    }

    private final Context app;
    private final AudioManager am;
    private final Handler h = new Handler(Looper.getMainLooper());
    /** 게스트 pactl 쓰기는 하나씩 차례로 (나중 값이 먼저 들어가지 않게) */
    private final ExecutorService writer = Executors.newSingleThreadExecutor(r -> new Thread(r, "pocketop-volume-write"));
    /** 줄 세운 쓰기와 끝난 쓰기 수: 같을 때 읽은 값만 믿는다 (읽는 사이에 쓰기가 있으면 옛 값일 수 있다) */
    private final AtomicInteger queued = new AtomicInteger(), written = new AtomicInteger();

    // 아래는 메인 스레드만
    private VolumeSync sync;
    /** 폰 미디어 음량의 가장 큰 단계 */
    private int max;
    /** 폰 음량이 고정된 출력이라 맞춤을 쉰다 */
    private boolean fixed;
    private PulseWatch.Guest guest;
    private IntConsumer gain;
    /** 소리를 내는 쪽에 마지막으로 알린 데스크탑 음량 */
    private int gainSent = VolumeSync.NORM;
    private final Runnable settle = this::settle;

    private final BroadcastReceiver phoneChanged = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            int stream = i.getIntExtra(EXTRA_STREAM, AudioManager.STREAM_MUSIC);
            if (stream == AudioManager.STREAM_MUSIC) phoneNow();
        }
    };
    /** 출력 장치가 바뀌면(블루투스를 붙임 등) 안드로이드는 장치마다의 음량으로 바꾼다 */
    private final AudioDeviceCallback devices = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] d) { deviceChanged(); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] d) { deviceChanged(); }
    };

    private GuestVolume(Context app) {
        this.app = app;
        am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
    }

    /**
     * 게스트 pulseaudio 가 붙었다: 폰 음량을 듣기 시작한다 (이미 듣고 있으면 받는 쪽만 바꾼다). 데스크탑 값은 {@link #guestChanged} 로 온다.
     * 메인 스레드.
     *
     * @param guest 게스트 bash 를 띄우는 길
     * @param gain  소리를 내는 쪽(:wayland 의 AudioOut)에 데스크탑 음량을 알리는 길 (pulseaudio 날값). 메인 스레드에서 부른다
     */
    void start(PulseWatch.Guest guest, IntConsumer gain) {
        this.guest = guest;
        this.gain = gain;
        if (sync != null) return;
        max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        sync = new VolumeSync(max);
        fixed = am.isVolumeFixed();
        if (fixed) { Log.w(TAG, "이 폰은 음량이 고정이다: 맞추지 않는다"); sendGain(VolumeSync.NORM); }
        IntentFilter f = new IntentFilter(VOLUME_CHANGED);
        f.addAction(MUTE_CHANGED);
        app.registerReceiver(phoneChanged, f);
        am.registerAudioDeviceCallback(devices, h);
        phoneNow();
    }

    /** 게스트 pulseaudio 가 내려갔다: 듣기를 멈춘다. 메인 스레드 */
    void stop() {
        if (sync == null) return;
        sync = null;
        fixed = false;
        h.removeCallbacks(settle);
        try { app.unregisterReceiver(phoneChanged); } catch (IllegalArgumentException ignored) { }
        am.unregisterAudioDeviceCallback(devices);
        gainSent = VolumeSync.NORM;
    }

    /** @return 맞추는 중인가 (게스트 pulseaudio 가 붙어 있다). 메인 스레드 */
    boolean running() { return sync != null; }

    /**
     * 게스트 출력에 일이 생겼다: 데스크탑 음량을 읽어 맞춘다. {@link PulseWatch} 의 스레드에서 부른다 (게스트 pactl 을 기다린다).
     *
     * @param fresh 막 다시 붙었다 (pulseaudio 가 새로 떴을 수 있다: 데스크탑 값을 모르는 것으로 돌리고 폰 값을 비춘다)
     */
    void guestChanged(boolean fresh) {
        if (fresh) h.post(() -> { if (sync != null) sync.guestLost(); });
        read();
    }

    /** 데스크탑 음량을 읽어 메인 스레드에 넘긴다. 아무 스레드 (메인 말고) */
    private void read() {
        PulseWatch.Guest g = guest;
        if (g == null) return;
        int before = queued.get();
        boolean idle = before == written.get();
        // 믿을 수 있는 값: 읽기 전후로 줄 선 쓰기도 끝난 쓰기도 없었다. 줄 세우기는 메인 스레드만 하니 넘겨받은 메인 스레드에서 한 번 더 본다
        // (읽는 사이에 메인이 새 값을 줄 세웠으면 이 값은 그보다 옛것이다)
        String out;
        try {
            out = PulseWatch.readAll(g.run(READ));
        } catch (IOException e) {
            Log.w(TAG, "pactl get-sink-volume", e);
            return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        int[] v = parse(out);
        if (v == null) {
            Log.w(TAG, "데스크탑 음량을 못 읽음: " + out.trim().replace('\n', ' '));
            return;
        }
        boolean done = idle && written.get() == before;
        h.post(() -> guestNow(v[0], v[1] != 0, done && queued.get() == before));
    }

    /** 데스크탑 음량을 읽었다. 메인 스레드 */
    private void guestNow(int raw, boolean mute, boolean trusted) {
        if (sync == null || fixed) return;
        if (trusted) sendGain(raw);
        apply(sync.guest(raw, mute, trusted, SystemClock.elapsedRealtime()), "데스크탑");
    }

    /** 폰 음량을 읽어 맞춘다. 메인 스레드 */
    private void phoneNow() {
        if (sync == null || fixed) return;
        apply(sync.phone(am.getStreamVolume(AudioManager.STREAM_MUSIC), am.isStreamMute(AudioManager.STREAM_MUSIC), SystemClock.elapsedRealtime()), "폰");
    }

    private void settle() {
        if (sync == null || fixed) return;
        apply(sync.settle(SystemClock.elapsedRealtime()), "맞춤");
    }

    /** 맞춤이 정한 일을 한다. 메인 스레드 */
    private void apply(VolumeSync.Act a, @NotShown("로그의 앞머리") String why) {
        if (!a.none()) Log.i(TAG, why + " → " + a);
        if (a.phoneIndex != null) {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, a.phoneIndex, 0);
            int now = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            if (now == max && a.phoneIndex < max && !am.isStreamMute(AudioManager.STREAM_MUSIC)) { rest(); return; }
            // 다른 값이면 폰이 막은 것이다 (헤드폰의 안전 음량 등): 맞춤이 데스크탑을 폰 값으로 되돌린다
        }
        if (a.phoneMute != null) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, a.phoneMute ? AudioManager.ADJUST_MUTE : AudioManager.ADJUST_UNMUTE, 0);
        if (a.guestRaw != null || a.guestMute != null) {
            // 올리는 값은 써 넣기 전에 알린다: 게스트가 먼저 커지면 되돌리는 배수가 옛 값이라 잠깐 크게 난다
            if (a.guestRaw != null && a.guestRaw > gainSent) sendGain(a.guestRaw);
            String cmd = write(a.guestRaw, a.guestMute);
            PulseWatch.Guest g = guest;
            queued.incrementAndGet();
            writer.execute(() -> {
                try {
                    if (g != null) PulseWatch.readAll(g.run(cmd));
                } catch (IOException e) {
                    Log.w(TAG, "pactl set-sink", e);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    written.incrementAndGet();
                }
                read();   // 써 넣은 뒤의 값을 믿을 수 있게 다시 읽는다 (내린 값은 이때 소리를 내는 쪽에 간다)
            });
        }
        // 맞춤은 마지막 손길에서 SETTLE_MS 뒤 한 번 (손길이 이어지면 미룬다). 때가 이미 지났으면 걸린 맞춤을 그대로 둔다
        // (곧 돌거나 이미 돌았다): 맞춤은 늘 같게 만들고 끝나므로 다시 걸 일이 없다
        if (sync != null) {
            long wait = sync.settleDelay(SystemClock.elapsedRealtime());
            if (wait > 0) { h.removeCallbacks(settle); h.postDelayed(settle, wait); }
        }
    }

    /**
     * 폰 음량이 고정된 출력이다 (청한 단계가 아니라 가장 큰 단계에 남았다, HDMI 를 고정하는 기기). 맞춤을 쉬고 되돌림을 끈다:
     * 예전처럼 데스크탑 음량이 소리를 깎는다. 메인 스레드
     */
    private void rest() {
        Log.w(TAG, "폰 음량이 고정된 출력: 출력 장치가 바뀔 때까지 맞추지 않고 데스크탑 음량이 소리를 깎게 둔다");
        fixed = true;
        h.removeCallbacks(settle);
        sendGain(VolumeSync.NORM);
    }

    /** 출력 장치가 바뀌었다: 안드로이드는 장치마다의 음량으로 바꾼다. 쉬고 있었으면 처음부터 다시 맞춘다. 메인 스레드 */
    private void deviceChanged() {
        if (sync == null) return;
        if (fixed && !am.isVolumeFixed()) {
            fixed = false;
            sync = new VolumeSync(max);
            phoneNow();
            writer.execute(this::read);   // 데스크탑 값을 다시 읽으면 폰 값을 비춘다 (처음 읽은 값)
            return;
        }
        phoneNow();
    }

    private void sendGain(int raw) {
        gainSent = raw;
        IntConsumer g = gain;
        if (g != null) g.accept(raw);
    }

    private static final Pattern RAW = Pattern.compile("(\\d+)\\s*/\\s*\\d+%");
    private static final Pattern MUTE = Pattern.compile("Mute:\\s*(yes|no)");

    /**
     * {@link #READ} 의 출력을 읽는다.
     *
     * @param out pactl 출력 (stderr 가 섞여도 된다)
     * @return {날값(채널 가운데 큰 것), 음소거 1·0}. 꼴이 맞지 않으면(출력이 없다, pactl 이 옛 판이다) null
     */
    static int[] parse(String out) {
        int raw = -1;
        Matcher m = RAW.matcher(out);
        while (m.find()) {
            try { raw = Math.max(raw, Integer.parseInt(m.group(1))); } catch (NumberFormatException ignored) { }
        }
        Matcher mu = MUTE.matcher(out);
        if (raw < 0 || !mu.find()) return null;
        return new int[]{raw, mu.group(1).equals("yes") ? 1 : 0};
    }

    /**
     * 데스크탑 음량을 써 넣는 게스트 명령.
     *
     * @param raw  날값, 바꾸지 않으면 null
     * @param mute 음소거, 바꾸지 않으면 null
     * @return bash 한 줄
     */
    static String write(Integer raw, Boolean mute) {
        StringBuilder sb = new StringBuilder();
        if (raw != null) sb.append("pactl set-sink-volume ").append(SINK).append(' ').append(raw);
        if (mute != null) sb.append(sb.length() > 0 ? "; " : "").append("pactl set-sink-mute ").append(SINK).append(mute ? " 1" : " 0");
        return sb.toString();
    }
}
