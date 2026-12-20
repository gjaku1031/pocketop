package io.github.gjaku1031.pocketop.gui;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.system.Os;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;

/**
 * 게스트 소리 재생: 우분투 안 PulseAudio 의 module-pipe-sink 가 쓰는 파이프(48kHz float32le 스테레오)를 읽어
 * AudioTrack 으로 내보낸다. 출력 장치는 고를 수 있다 (기본: 외장 모니터 HDMI → 없으면 폰).
 * 게스트 출력 음량만큼 깎인 소리는 되돌린다 ({@link GuestGain}): 음량은 폰 미디어 음량 하나다 ({@code media.VolumeSync}).
 * 파이프가 float 인 까닭이 이것이다: 16비트로 깎았다 되돌리면 작은 음량에서 잡음이 커진다.
 */
public class AudioOut {
    static final String TAG = "PocketopAudio";
    /** 출력 선택: "auto"(모니터 우선) 또는 장치 키 (종류:이름 — 다시 꽂으면 id 가 바뀌어서) */
    public static final String AUTO = "auto";
    /** 선택을 두는 곳: 메인 프로세스 prefs (PocketopActivity 가 쓰고, 문라이트 소리 StreamAudio 가 듣는다) */
    public static final String PREFS = "pocketop", PREF_TARGET = "audioTarget";
    /** 표본율과 한 프레임의 바이트 (float 2채널) */
    static final int RATE = 48000, FRAME = 8;

    private final Context ctx;
    private final File fifo;
    private final AudioManager am;
    private volatile String target = AUTO;
    private volatile AudioTrack track;
    private volatile boolean running;
    private final GuestGain gain = new GuestGain();

    /**
     * 게스트 소리를 재생할 출력을 만든다. 장치가 붙고 빠질 때마다 출력 장치를 다시 고른다. 재생은 {@link #start} 부터.
     *
     * @param ctx    아무 Context
     * @param fifo   게스트 pulseaudio 가 쓰는 fifo (48kHz 16비트 스테레오)
     * @param target 출력 선택 ({@link #AUTO} 또는 {@link #key} 의 값), null 이면 자동
     */
    public AudioOut(Context ctx, File fifo, String target) {
        this.ctx = ctx;
        this.fifo = fifo;
        this.target = target == null ? AUTO : target;
        am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        am.registerAudioDeviceCallback(new AudioDeviceCallback() {
            @Override public void onAudioDevicesAdded(AudioDeviceInfo[] d) { route(); }
            @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] d) { route(); }
        }, new Handler(Looper.getMainLooper()));
    }

    /**
     * 출력 선택을 바꾸고 지금 재생에 바로 따른다.
     *
     * @param t {@link #AUTO} 또는 {@link #key} 의 값, null 이면 자동
     */
    public void setTarget(String t) { target = t == null ? AUTO : t; route(); }

    /**
     * 게스트 'Pocketop' 출력의 지금 음량을 알린다. 그만큼 깎인 소리를 되돌린다 (올라가면 바로, 내려가면 조금 뒤: {@link GuestGain}).
     *
     * @param raw pulseaudio 날값 (100% = {@code VolumeSync.NORM}). 새로 뜬 pulseaudio 는 100% 다
     */
    public void guestVolume(int raw) { gain.set(raw, android.os.SystemClock.elapsedRealtime()); }

    /**
     * 장치의 선택 키: 종류와 이름 (다시 꽂으면 id 가 바뀌어서 id 는 쓰지 않는다).
     *
     * @param d 출력 장치
     * @return "종류:이름" (이름에 사람 이름이 들 수 있어 로그에는 가려 낸다)
     */
    public static String key(AudioDeviceInfo d) { return d.getType() + ":" + d.getProductName(); }

    /**
     * 목록에 보일 출력 장치인가 (통화용·내부 장치 제외).
     *
     * @param d 출력 장치
     * @return 보이면 true
     */
    public static boolean usable(AudioDeviceInfo d) {
        switch (d.getType()) {
            case AudioDeviceInfo.TYPE_HDMI: case AudioDeviceInfo.TYPE_HDMI_ARC: case AudioDeviceInfo.TYPE_HDMI_EARC:
            case AudioDeviceInfo.TYPE_DOCK: case AudioDeviceInfo.TYPE_USB_DEVICE: case AudioDeviceInfo.TYPE_USB_HEADSET:
            case AudioDeviceInfo.TYPE_USB_ACCESSORY: case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER:
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES: case AudioDeviceInfo.TYPE_WIRED_HEADSET:
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP: case AudioDeviceInfo.TYPE_BLE_HEADSET: case AudioDeviceInfo.TYPE_BLE_SPEAKER:
            case AudioDeviceInfo.TYPE_LINE_ANALOG: case AudioDeviceInfo.TYPE_LINE_DIGITAL:
                return true;
            default: return false;
        }
    }

    /**
     * 사람이 읽을 이름.
     *
     * @param d 출력 장치
     * @return 보일 이름: 종류, 블루투스·USB 면 "종류 · 장치 이름"
     */
    public static String label(AudioDeviceInfo d) {
        String name = String.valueOf(d.getProductName());
        if (name.isEmpty() || name.matches("[0-9]+")) return kind(d);
        switch (d.getType()) {
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP: case AudioDeviceInfo.TYPE_BLE_HEADSET: case AudioDeviceInfo.TYPE_BLE_SPEAKER:
            case AudioDeviceInfo.TYPE_USB_DEVICE: case AudioDeviceInfo.TYPE_USB_HEADSET: case AudioDeviceInfo.TYPE_USB_ACCESSORY:
                return kind(d) + " · " + name;
            case AudioDeviceInfo.TYPE_HDMI: case AudioDeviceInfo.TYPE_HDMI_ARC: case AudioDeviceInfo.TYPE_HDMI_EARC:
            case AudioDeviceInfo.TYPE_DOCK: case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER:
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES: case AudioDeviceInfo.TYPE_WIRED_HEADSET:
                return kind(d);
            default: return name;
        }
    }

    /**
     * 장치의 종류. 이름(사람 이름이 들 수 있다)은 넣지 않는다.
     *
     * @param d 출력 장치
     * @return 종류 이름 (로그·상태 글)
     */
    public static String kind(AudioDeviceInfo d) {
        switch (d.getType()) {
            case AudioDeviceInfo.TYPE_HDMI: case AudioDeviceInfo.TYPE_HDMI_ARC: case AudioDeviceInfo.TYPE_HDMI_EARC:
                return Texts.get(R.string.out_monitor);
            case AudioDeviceInfo.TYPE_DOCK: return Texts.get(R.string.out_dock);
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER: return Texts.get(R.string.out_speaker);
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES: case AudioDeviceInfo.TYPE_WIRED_HEADSET: return Texts.get(R.string.out_wired);
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP: return Texts.get(R.string.out_bluetooth);
            case AudioDeviceInfo.TYPE_BLE_HEADSET: case AudioDeviceInfo.TYPE_BLE_SPEAKER: return Texts.get(R.string.out_bluetooth_le);
            case AudioDeviceInfo.TYPE_USB_DEVICE: case AudioDeviceInfo.TYPE_USB_HEADSET: case AudioDeviceInfo.TYPE_USB_ACCESSORY:
                return Texts.get(R.string.out_usb);
            default: return Texts.get(R.string.out_other, d.getType());
        }
    }

    /**
     * 지금 실제로 쓰는 장치를 고른다.
     *
     * @param am     오디오 관리자
     * @param target 출력 선택 ({@link #AUTO}·{@link #key})
     * @return 장치 (자동이면 모니터), 없으면 null (시스템 기본)
     */
    public static AudioDeviceInfo resolve(AudioManager am, String target) {
        AudioDeviceInfo mon = null;
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (!usable(d)) continue;
            if (target != null && !AUTO.equals(target) && key(d).equals(target)) return d;
            int t = d.getType();
            if (mon == null && (t == AudioDeviceInfo.TYPE_HDMI || t == AudioDeviceInfo.TYPE_HDMI_ARC
                    || t == AudioDeviceInfo.TYPE_HDMI_EARC || t == AudioDeviceInfo.TYPE_DOCK)) mon = d;
        }
        return mon;
    }

    /** 고른 출력으로 AudioTrack 의 선호 장치를 바꾼다 (재생 중에도) */
    void route() {
        AudioTrack t = track;
        if (t == null) return;
        AudioDeviceInfo want = resolve(am, target);
        t.setPreferredDevice(want);
        Log.i(TAG, "출력: " + (want == null ? "시스템 기본" : io.github.gjaku1031.pocketop.log.Masked.of(label(want) + " [" + key(want) + "]")) + " (선택 " + io.github.gjaku1031.pocketop.log.Masked.of(target) + ")");
    }

    /** 재생 스레드를 띄운다 (fifo 를 읽어 재생). 이미 돌면 그대로 */
    public void start() {
        if (running) return;
        running = true;
        new Thread(this::loop, "pocketop-audio").start();
    }

    private void loop() {
        int min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT);
        AudioTrack t = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setBufferSizeInBytes(Math.max(min, RATE * FRAME / 20))   // 50ms
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        track = t;
        route();
        t.play();
        byte[] buf = new byte[RATE * FRAME / 100];   // 10ms
        float[] out = new float[buf.length / 4];
        java.nio.FloatBuffer floats = java.nio.ByteBuffer.wrap(buf).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
        while (running) {
            for (int i = 0; i < 100 && !fifo.exists(); i++) {
                try { Thread.sleep(100); } catch (InterruptedException e) { return; }
            }
            try (InputStream in = new FileInputStream(fifo)) {
                // 파이프 버퍼를 줄여 지연을 낮춘다 (기본 64KB = 170ms). 16KB = 약 40ms
                try { Os.fcntlInt(((FileInputStream) in).getFD(), 1031 /* F_SETPIPE_SZ */, 16384); } catch (Exception ignored) { }
                Log.i(TAG, "파이프 연결");
                int have = 0, n;
                while (running && (n = in.read(buf, have, buf.length - have)) > 0) {
                    have += n;
                    int whole = have - have % FRAME;
                    if (whole == 0) continue;
                    int samples = whole / 4;
                    floats.rewind();
                    floats.get(out, 0, samples);
                    float f = gain.factor(android.os.SystemClock.elapsedRealtime());
                    if (f != 1f) for (int i = 0; i < samples; i++) out[i] *= f;
                    t.write(out, 0, samples, AudioTrack.WRITE_BLOCKING);
                    // 프레임을 다 못 채운 나머지는 앞으로 당겨 다음 읽기에 잇는다 (채널이 뒤바뀌지 않게)
                    have -= whole;
                    if (have > 0) System.arraycopy(buf, whole, buf, 0, have);
                }
            } catch (Exception e) {
                Log.w(TAG, "파이프: " + e);
            }
            try { Thread.sleep(500); } catch (InterruptedException e) { return; }
        }
    }
}
