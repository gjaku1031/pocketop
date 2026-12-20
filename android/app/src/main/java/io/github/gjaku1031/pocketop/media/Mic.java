package io.github.gjaku1031.pocketop.media;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.ShownText;

import java.io.IOException;
import java.util.List;

/**
 * 폰 마이크를 게스트 소스 'Pocketop 마이크' 로 내는 일의 주인. 메인 프로세스에 하나 (포그라운드 서비스와 같은 프로세스).
 * 데스크탑 컴포지터(:wayland, 게스트 pulseaudio 를 띄운다)가 붙어 있는 동안({@link #start}~{@link #stop}, {@code gui.GuiClient} 가 부른다)
 * 게스트 pactl 을 지켜보고({@link MicWatch}) 게스트 앱이 소스를 쓰면 {@link MicIn} 을 켠다.
 * <ul>
 * <li>켤 때 포그라운드 서비스를 다시 건다 ({@code PocketopService.mediaOpening}).</li>
 * <li>끌 때는 {@value #OFF_DELAY_MS}ms 늦춘다: Chrome 이 기기를 바꾸며 잠깐 닫았다 여는 사이에 폰 마이크가 꺼졌다 켜지지 않게.</li>
 * <li>상태는 {@link MediaInUse}(머리줄 '마이크 사용 중 · chrome', '마이크 무음 · chrome', 막힌 까닭, '고른 마이크 없음 — 폰 마이크'),
 *     권한이 없으면 {@link MediaPermission#request}.</li>
 * <li>쓸 장치는 설정 {@code PocketopSettings.MIC_DEVICE} ({@link MicChoice}): 폰 화면 마이크 타일·{@code gui "mic use"}·명령이 바꾸면
 *     설정 반영 표({@code settings.SettingEffects})가 {@link #choiceChanged} 를 불러 쓰는 중에도 바로.</li>
 * </ul>
 */
public final class Mic {
    static final String TAG = MicIn.TAG;
    /** 게스트가 마지막 녹음 스트림을 닫은 뒤 이만큼 지나 끈다 */
    static final long OFF_DELAY_MS = 2000;

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다 (of 가 getApplicationContext 로 바꿔 넣는다)
    private static Mic instance;

    /**
     * 프로세스에 하나인 마이크 주인을 얻는다. 처음 부르면 만든다 (앱 Context 만 쥔다).
     *
     * @param c 아무 Context
     * @return 프로세스에 하나인 것
     */
    public static synchronized Mic of(Context c) {
        if (instance == null) instance = new Mic(c.getApplicationContext() != null ? c.getApplicationContext() : c);
        return instance;
    }

    private final Context app;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final MicIn in;
    /** 지금 붙은 감시 (메인 스레드). 데스크탑이 없으면 null */
    private MicWatch watch;
    /** 게스트에서 Pocketop 마이크를 연 프로그램 (마지막으로 센 것) */
    private volatile String user;
    private final Runnable off = this::off;
    /**
     * 머리줄의 장치 없음 글: 게스트 pulse 에 'Pocketop 마이크' 소스가 없다 (module-pipe-source 가 실패. 지난 pulse 의 fifo 가 남았던 일, 실기 12-06).
     * 데스크탑을 다시 켜면 새 pulse 가 다시 만든다
     */
    static final ShownText NO_SOURCE = ShownText.of(R.string.block_mic_source);
    /** 장치 없음을 머리줄에 걸어 두었나 (메인 스레드) */
    private boolean sourceMissing;

    private Mic(Context app) {
        this.app = app;
        in = new MicIn(app, LinuxRuntime.guestRun("mic.fifo"), new MicIn.Listener() {
            @Override public void onState(MicIn.State s) {
                if (s == MicIn.State.MUTED) MediaInUse.muted(MediaInUse.Kind.MIC, user);
                else MediaInUse.set(MediaInUse.Kind.MIC, s == MicIn.State.ON, user);
                // 머리줄에 까닭 (사용자 결정): 꺼지거나 다시 켜지면 그 까닭만 끈다 (다른 까닭은 남는다)
                if (s == MicIn.State.NO_PERMISSION) {
                    MediaInUse.block(BlockReasons.Source.MIC_PERMISSION, BlockReasons.Grade.PERMISSION, BlockReasons.permission(MediaInUse.Kind.MIC));
                    h.post(() -> MediaPermission.request(Mic.this.app));
                } else {
                    MediaInUse.unblock(BlockReasons.Source.MIC_PERMISSION);
                }
            }
            @Override public void onBlocked(ShownText why) {
                if (why == null) MediaInUse.unblock(BlockReasons.Source.MIC_RECORD);
                else MediaInUse.block(BlockReasons.Source.MIC_RECORD, BlockReasons.Grade.BUSY, why);
            }
            @Override public void onFallback(boolean f) { MediaInUse.note(MediaInUse.Kind.MIC, f ? MicChoice.FALLBACK_NOTE : null); }
        });
        in.setChoice(new PocketopSettings(app).micDevice());
        in.start();
        // 권한 답이 왔다: 못 열고 기다리던 마이크가 다시 해 본다
        MediaPermission.addObserver(in::retry);
    }

    /** 데스크탑 컴포지터가 붙었다: 게스트 pactl 을 지켜보기 시작 (이미 보고 있으면 그대로). 메인 스레드 */
    public void start() {
        if (watch != null) return;
        watch = new MicWatch(this::guest, u -> h.post(() -> demand(u)));
        watch.start();
    }

    /** 데스크탑이 내려갔다: 감시를 멈추고 마이크를 바로 끈다. 메인 스레드 */
    public void stop() {
        if (watch != null) { watch.stop(); watch = null; }
        source(null);
        h.removeCallbacks(off);
        in.want(false);
    }

    /** 게스트가 Pocketop 마이크를 쓰는 녹음 스트림 수가 바뀜 (메인 스레드) */
    private void demand(MicDemand.Users u) {
        source(u.source);
        if (u.count > 0) {
            h.removeCallbacks(off);
            user = u.app();
            // 연 프로그램이 바뀌었을 수 있다
            if (in.state() == MicIn.State.ON) MediaInUse.set(MediaInUse.Kind.MIC, true, user);
            else if (in.state() == MicIn.State.MUTED) MediaInUse.muted(MediaInUse.Kind.MIC, user);
            else MediaHost.opening(app);
            in.want(true);
        } else {
            h.removeCallbacks(off);
            h.postDelayed(off, OFF_DELAY_MS);
        }
    }

    private void off() { in.want(false); }

    /** 게스트에 'Pocketop 마이크' 소스가 있나 (null = 모름: 지운다). 없으면 앱 로그와 머리줄 막힘에 남긴다. 메인 스레드 */
    private void source(Boolean present) {
        boolean missing = Boolean.FALSE.equals(present);
        if (missing == sourceMissing) return;
        sourceMissing = missing;
        if (missing) Log.w(TAG, "게스트 pulse 에 " + MicDemand.SOURCE + " 소스가 없음: module-pipe-source 가 실패 (gui/pulse.log 를 볼 것)");
        if (missing) MediaInUse.block(BlockReasons.Source.MIC_SOURCE, BlockReasons.Grade.DEVICE, NO_SOURCE);
        else MediaInUse.unblock(BlockReasons.Source.MIC_SOURCE);
    }

    /** 설정의 고른 마이크가 바뀌었다 (폰 타일·명령·디버그): 쓰는 중이면 바로 바꾼다 */
    public void choiceChanged() { in.setChoice(new PocketopSettings(app).micDevice()); }

    /**
     * 지금 붙은 입력 장치의 고를 목록 (맨 끝 '무음'). 폰 화면 마이크 타일: 마이크를 만들지 않고 장치만 본다
     *
     * @param c 아무 Context
     * @return 고를 목록 (내장 먼저, 맨 끝 '무음')
     */
    public static List<MicChoice.Entry> entries(Context c) {
        return MicChoice.list(MicIn.devices(c.getSystemService(android.media.AudioManager.class)));
    }

    /** 게스트 bash 명령 하나 (pulseaudio 소켓을 가리킨 환경). stderr 는 stdout 에 섞는다 */
    private Process guest(String bash) throws IOException {
        ProcessBuilder pb = LinuxRuntime.process("/usr/bin/bash", "-c", bash);
        pb.environment().put("XDG_RUNTIME_DIR", "/run/pocketop");
        pb.environment().put("PULSE_SERVER", "unix:/run/pocketop/pulse-native");
        pb.redirectErrorStream(true);
        return pb.start();
    }

    /**
     * 디버그 {@code gui "mic"}: 상태 한 줄과 고를 목록(번호, 고른 것에 *). {@code gui "mic use <번호|mute>"}: 마이크 고르기
     * (설정 {@code micDevice}, 쓰는 중이면 바로). 소리를 꺼내는 명령은 두지 않는다 (사용자 12-06).
     * headline = 머리줄 module 의 카메라·마이크 글 (폰 관문이 읽는 '머리줄 [...]' 안)
     *
     * @param arg      {@code mic} 뒤의 글 (null 이면 상태)
     * @param headline 머리줄의 카메라·마이크 글
     * @return 답 여러 줄
     */
    @NotShown("디버그 gui 'mic' 의 답")
    public String debug(String arg, String headline) {
        String a = arg == null ? "" : arg.trim();
        List<MicChoice.Entry> list = in.entries();
        if (a.startsWith("use")) {
            String key = pickArg(a.substring("use".length()).trim(), list);
            if (key == null) return "쓰는 법: mic use <번호|mute> (번호는 gui \"mic\" 목록)";
            PocketopSettings ps = new PocketopSettings(app);
            // 꺼진 마이크는 여기서 켜지 않는다: 켜기는 명령 mic on(폰 허용)이나 폰 화면 (AskToTurnOn 의 규칙, 보안 리뷰 cmd-more). 끄기와 켜진 것끼리 바꾸기는 된다
            if (io.github.gjaku1031.pocketop.settings.AskToTurnOn.held("pocketop", PocketopSettings.MIC_DEVICE, key, java.util.Map.of(PocketopSettings.MIC_DEVICE, ps.getString(PocketopSettings.MIC_DEVICE))))
                return "꺼진 마이크는 여기서 켜지 않음: pocketop mic on (폰 허용) 또는 폰 화면의 마이크 타일";
            ps.setString(PocketopSettings.MIC_DEVICE, key);
            io.github.gjaku1031.pocketop.settings.SettingEffects.of(app).changed(PocketopSettings.MIC_DEVICE);   // 설정 반영 표: 쓰는 중이면 바로, 폰 타일 부제도
            Log.i(TAG, "고름: " + io.github.gjaku1031.pocketop.log.Masked.of(MicChoice.label(key) + " [" + key + "]"));
            return "마이크 고름: " + MicChoice.label(key) + (in.state() == MicIn.State.OFF ? " (다음에 켤 때부터)" : " (바로)");
        }
        if (!a.isEmpty()) return "쓰는 법: mic | mic use <번호|mute>";
        ShownText b = in.blocked();
        StringBuilder sb = new StringBuilder("마이크 " + in.state() + (user != null && in.state() != MicIn.State.OFF ? " · " + user : "")
                + ", 감시 " + (watch != null ? "켬" : "끔") + ", 장치 " + in.device()
                + (b != null ? ", 막힘: " + b : "") + (in.fallback() ? ", " + MicChoice.FALLBACK_NOTE.get() : "")
                + ", 머리줄 [" + headline + "]");
        sb.append("\n고름: ").append(MicChoice.label(in.choice())).append(" [").append(in.choice()).append("]");
        for (int i = 0; i < list.size(); i++) {
            MicChoice.Entry e = list.get(i);
            sb.append("\n").append(e.key.equals(in.choice()) ? "* " : "  ").append(i + 1).append(". ").append(e.label)
                    .append(" [").append(e.key).append("]");
        }
        return sb.toString();
    }

    /** "3" 이면 목록의 3번 열쇠, "mute" 면 무음. 아니면 null */
    @NotShown("디버그 인자")
    static String pickArg(String v, List<MicChoice.Entry> list) {
        if (v.equalsIgnoreCase(MicChoice.MUTE) || v.equals("무음")) return MicChoice.MUTE;
        if (!v.matches("\\d{1,3}")) return null;
        int n = Integer.parseInt(v);
        return n >= 1 && n <= list.size() ? list.get(n - 1).key : null;
    }
}
