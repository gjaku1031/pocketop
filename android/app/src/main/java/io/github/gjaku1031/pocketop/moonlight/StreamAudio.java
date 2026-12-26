package io.github.gjaku1031.pocketop.moonlight;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import io.github.gjaku1031.pocketop.gui.AudioOut;
import io.github.gjaku1031.pocketop.text.NotShown;

import com.limelight.binding.audio.AndroidAudioRenderer;
import com.limelight.nvstream.av.audio.AudioRenderer;
import com.limelight.nvstream.jni.MoonBridge;

import java.util.Locale;

/**
 * 문라이트 소리: 받은 소리를 상류 {@link AndroidAudioRenderer}(저지연 AudioTrack)로 폰에서 내고, 출력 장치는
 * 소리 페이지의 선택(audioTarget)을 따른다 — 게스트 소리({@link AudioOut}, ADR-0007)와 같은 선택·같은 규칙(자동이면 모니터 HDMI 우선).
 * 소리 페이지에서 장치를 바꾸거나 장치가 꽂히고 빠지면 재생 중에도 {@code setPreferredDevice} 로 옮긴다.
 * <p>
 * 선택은 메인 프로세스의 {@code PocketopActivity} 가 prefs 에 둔다. 스트림은 Activity 보다 오래 살아서 Activity 를 거치지 않고
 * prefs 를 직접 듣는다 (같은 프로세스라 바뀐 값을 곧바로 받는다).
 * <p>
 * 밀린 소리는 상류에 넘기기 앞에서 {@link AudioBacklog} 가 줄인다.
 * <p>
 * 스레드: setup·start·stop·cleanup·playDecodedAudio 는 상류 네이티브 스레드, 장치 바꾸기는 메인 스레드, 통계는 메인·통계 스레드.
 * 트랙을 만지는 일은 {@link #lock} 으로 cleanup(트랙을 놓음)과 겹치지 않게 한다.
 */
@NotShown("로그에만 나가는 글")
final class StreamAudio implements AudioRenderer {
    private static final String TAG = AndroidStreamEngine.TAG;

    private final AndroidAudioRenderer upstream;
    private final AudioManager am;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();
    /** 재생 중인 트랙. setup 이 채우고 cleanup 이 비운다 (lock) */
    private AudioTrack track;
    /** 지금 보내는 장치의 종류. 10초 기록에는 이것만 적는다: 이어폰의 이름에는 사람 이름이 든다 */
    private volatile String kind = "아직 없음";
    /** 밀린 소리를 줄이는 판단. setup 이 만들고 그 뒤로는 네이티브 소리 스레드만 쓴다 (summary 는 여유만 읽는다) */
    private volatile AudioBacklog backlog;
    /** 받은 묶음, 밀려서 버린 묶음, 밀린 소리를 줄이려고 뺀 묶음 (네이티브 소리 스레드만 쓴다) */
    private volatile long played, dropped, trimmed;
    /** 1초마다 읽어 둔 underrun 수 ({@link #watchOutput}). 아직 읽지 않았으면 음수 */
    private volatile int seenUnderruns = -1;
    /** cleanup 직전의 underrun 수 (트랙이 없어진 뒤의 통계) */
    private volatile int lastUnderruns;

    // 두 리스너는 필드로 붙잡아 둔다: prefs 리스너는 약한 참조라 지역 변수면 사라진다
    private final SharedPreferences.OnSharedPreferenceChangeListener onTarget = (p, key) -> {
        if (AudioOut.PREF_TARGET.equals(key)) route("소리 페이지에서 바꿈");
    };
    private final AudioDeviceCallback onDevices = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] d) { route("장치 꽂힘"); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] d) { route("장치 빠짐"); }
    };

    StreamAudio(Context app) {
        upstream = new AndroidAudioRenderer(app, false);
        am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        prefs = app.getSharedPreferences(AudioOut.PREFS, Context.MODE_PRIVATE);
    }

    @Override public int setup(MoonBridge.AudioConfiguration config, int sampleRate, int samplesPerFrame) {
        int r = upstream.setup(config, sampleRate, samplesPerFrame);
        if (r != 0) {
            // 0 이 아니면 상류 연결이 이 단계에서 실패하고 cleanup 을 부르지 않는다: 리스너를 달지 않는다
            Log.e(TAG, "소리: AudioTrack 을 만들지 못함 (" + r + ")");
            return r;
        }
        backlog = new AudioBacklog(sampleRate, samplesPerFrame, config.channelCount);
        synchronized (lock) { track = upstream.pocketopTrack(); }
        Log.i(TAG, String.format(Locale.US, "소리: %d채널 %dHz, 묶음 %d샘플 — 폰에서 냄", config.channelCount, sampleRate, samplesPerFrame));
        route("시작");
        prefs.registerOnSharedPreferenceChangeListener(onTarget);
        am.registerAudioDeviceCallback(onDevices, main);
        return 0;
    }

    @Override public void start() { upstream.start(); }

    @Override public void stop() { upstream.stop(); }

    /** 소리를 끈다 (메인 스레드): 끊기 전에 PC 클립보드를 가져오느라 연결이 조금 더 사는 동안. 트랙이 없으면 아무 일도 없다 */
    void mute() {
        synchronized (lock) {
            if (track != null) track.setVolume(0f);
        }
        Log.i(TAG, "소리: 끊기 직전이라 끔");
    }

    @Override public void playDecodedAudio(short[] audioData) {
        played++;
        AudioBacklog.Fate fate = backlog.take(audioData, MoonBridge.getPendingAudioDuration(), seenUnderruns);
        if (fate == AudioBacklog.Fate.TRIM) {
            trimmed++;
            return;
        }
        // 상류가 밀린 양을 다시 보고 버린다 (꺼내는 것은 이 스레드뿐이라 그새 줄지 않는다). 버렸다는 로그도 상류의 것이다
        if (fate == AudioBacklog.Fate.LATE) dropped++;
        upstream.playDecodedAudio(audioData);
    }

    /**
     * 출력이 빈 수를 읽어 둔다 (통계 스레드, 1초마다). 트랙에 묻는 일은 트랙의 잠금을 잡으므로 소리 스레드에서 하지 않는다.
     * 화면이 오지 않아 부르지 않는 동안에는 여유가 그대로다.
     */
    void watchOutput() {
        synchronized (lock) {
            if (track != null) seenUnderruns = underruns(track);
        }
    }

    @Override public void cleanup() {
        prefs.unregisterOnSharedPreferenceChangeListener(onTarget);
        am.unregisterAudioDeviceCallback(onDevices);
        synchronized (lock) {
            lastUnderruns = underruns(track);
            track = null;
        }
        Log.i(TAG, "소리 끝: " + summary());
        upstream.cleanup();
    }

    /** 소리 페이지의 선택으로 트랙의 출력 장치를 정한다 (재생 중에도). 시스템 기본이면 null 을 넘긴다 */
    private void route(String why) {
        String target = prefs.getString(AudioOut.PREF_TARGET, AudioOut.AUTO);
        AudioDeviceInfo want = AudioOut.resolve(am, target);
        kind = want == null ? "시스템 기본" : AudioOut.kind(want);
        boolean ok;
        synchronized (lock) {
            if (track == null) return;
            ok = track.setPreferredDevice(want);
        }
        String device = want == null ? "시스템 기본" : AudioOut.label(want);
        Log.i(TAG, "소리 출력: " + io.github.gjaku1031.pocketop.log.Masked.of(device + (want == null ? "" : " [" + AudioOut.key(want) + "]"))
                + " (선택 " + io.github.gjaku1031.pocketop.log.Masked.of(target) + ", " + why + (ok ? "" : ", 바꾸지 못함") + ")");
    }

    /** 로그·stats 용 한 줄: 어디로 내고, 끊길 만한 일(버림·underrun)과 밀린 소리를 다듬은 일이 몇 번 있었는지. 뜻은 docs/DEBUGGING.md */
    String summary() {
        int u;
        synchronized (lock) { u = track == null ? lastUnderruns : underruns(track); }
        AudioBacklog b = backlog;
        long[] net = MoonBridge.pocketopAudioCounters();
        return String.format(Locale.US, "소리 %s, 묶음 %d 버림 %d underrun %d 다듬음 %d 여유 %dms 되살림 %d 잃은블록 %d",
                kind, played, dropped, u, trimmed, b == null ? 0 : b.marginMs(), net[0], net[1]);
    }

    private static int underruns(AudioTrack t) {
        if (t == null) return 0;
        try {
            return t.getUnderrunCount();
        } catch (IllegalStateException e) {
            return -1;
        }
    }
}
