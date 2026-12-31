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
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 게스트 소리 재생: 우분투의 소리(48kHz float32 스테레오)를 AudioTrack 으로 내보낸다. 받아 오는 길은 판마다 다르다
 * (지금 판은 파이프 {@code PipeSound}, avf 판은 가상 머신과의 연결 {@code DesktopSound}). 출력 장치는 고를 수 있다 (기본: 외장 모니터 HDMI → 없으면 폰).
 * 게스트 출력 음량만큼 깎인 소리는 되돌린다 ({@link GuestGain}): 음량은 폰 미디어 음량 하나다 ({@code media.VolumeSync}).
 * 소리를 float 로 받는 까닭이 이것이다: 16비트로 깎았다 되돌리면 작은 음량에서 잡음이 커진다.
 */
public class AudioOut {
    static final String TAG = "PocketopAudio";
    /** 출력 선택: "auto"(모니터 우선) 또는 장치 키 (종류:이름 — 다시 꽂으면 id 가 바뀌어서) */
    public static final String AUTO = "auto";
    /** 선택을 두는 곳: 메인 프로세스 prefs (PocketopActivity 가 쓰고, 문라이트 소리 StreamAudio 가 듣는다) */
    public static final String PREFS = "pocketop", PREF_TARGET = "audioTarget";
    /** 표본율과 한 프레임의 바이트 (float 2채널) */
    static final int RATE = 48000, FRAME = 8;

    private final AudioManager am;
    private volatile String target = AUTO;
    private volatile AudioTrack track;
    /** 쓴 프레임. {@link #open} 한 스레드만 */
    private int written;
    private final GuestGain gain = new GuestGain();

    /**
     * 게스트 소리를 재생할 출력을 만든다. 장치가 붙고 빠질 때마다 출력 장치를 다시 고른다. 재생은 {@link #open} 부터.
     *
     * @param ctx    아무 Context
     * @param target 출력 선택 ({@link #AUTO} 또는 {@link #key} 의 값), null 이면 자동
     */
    public AudioOut(Context ctx, String target) {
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

    /**
     * 재생을 연다. 소리를 받는 스레드에서 한 번.
     *
     * @param bufferMs 폰 쪽에 쌓아 둘 수 있는 양 (ms). 다 차면 {@link #write} 가 기다린다
     * @param startMs  이만큼 쌓이면 내기 시작한다 (ms). 0 이면 다 찰 때
     */
    final void open(int bufferMs, int startMs) {
        int min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT);
        AudioTrack t = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setBufferSizeInBytes(Math.max(min, RATE * FRAME / 1000 * bufferMs))
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        if (startMs > 0 && io.github.gjaku1031.pocketop.capability.Api.android12()) t.setStartThresholdInFrames(RATE / 1000 * startMs);
        track = t;
        route();
        t.play();
    }

    /**
     * 받은 소리를 낸다: 게스트의 음량만큼 깎인 것을 되돌려 쓴다. {@link #open} 한 스레드에서.
     *
     * @param samples 소리 (왼쪽과 오른쪽이 번갈아). 이 안에서 고친다
     * @param n       낼 표본의 수 (채널을 더해)
     */
    final void write(float[] samples, int n) {
        float f = gain.factor(android.os.SystemClock.elapsedRealtime());
        if (f != 1f) for (int i = 0; i < n; i++) samples[i] *= f;
        written += Math.max(0, track.write(samples, 0, n, AudioTrack.WRITE_BLOCKING)) / 2;
    }

    /** @return 써 넣고 아직 나지 않은 소리 (프레임). {@link #open} 한 스레드에서 */
    final int pendingFrames() { return written - track.getPlaybackHeadPosition(); }   // 둘 다 int 를 넘어 돌아도 차이는 맞다
}
