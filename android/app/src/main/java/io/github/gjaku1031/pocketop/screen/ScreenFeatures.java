package io.github.gjaku1031.pocketop.screen;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.Window;

import io.github.gjaku1031.pocketop.PocketopActivity;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.clip.ClipAway;
import io.github.gjaku1031.pocketop.command.CommandScreen;
import io.github.gjaku1031.pocketop.command.CommandStatus;
import io.github.gjaku1031.pocketop.command.DebugCommands;
import io.github.gjaku1031.pocketop.command.GuestPath;
import io.github.gjaku1031.pocketop.command.HomeCommands;
import io.github.gjaku1031.pocketop.command.InputCommands;
import io.github.gjaku1031.pocketop.command.Jobs;
import io.github.gjaku1031.pocketop.command.MediaCommands;
import io.github.gjaku1031.pocketop.command.MonitorCommands;
import io.github.gjaku1031.pocketop.command.PocketopCommands;
import io.github.gjaku1031.pocketop.command.ScreenPorts;
import io.github.gjaku1031.pocketop.command.WorkCommands;
import io.github.gjaku1031.pocketop.headline.PhoneHeadline;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.Guest;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup;
import io.github.gjaku1031.pocketop.guest.GuestState;
import io.github.gjaku1031.pocketop.guest.GuestWork;
import io.github.gjaku1031.pocketop.input.InputCapture;
import io.github.gjaku1031.pocketop.media.MediaInUse;
import io.github.gjaku1031.pocketop.monitorapp.MonitorApp;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.moonlight.MoonlightStream;
import io.github.gjaku1031.pocketop.moonlight.StreamPc;
import io.github.gjaku1031.pocketop.notice.AndroidNotices;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter;
import io.github.gjaku1031.pocketop.phonescreen.PhoneDark;
import io.github.gjaku1031.pocketop.phonescreen.PhoneDarkFeed;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.pacesetter.PhoneCommand;
import io.github.gjaku1031.pocketop.phonefiles.PhoneFiles;
import io.github.gjaku1031.pocketop.phonefiles.PhoneStorage;
import io.github.gjaku1031.pocketop.screen.phone.PhoneScreen;
import io.github.gjaku1031.pocketop.screen.phone.PhoneScreenState;
import io.github.gjaku1031.pocketop.screen.settings.QuitLater;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.TileGrid;
import io.github.gjaku1031.pocketop.web.WebUrls;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 폰 화면의 기능에 닿는 명령들의 포트 구현 ({@link ScreenPorts}, ADR-0070 결정 2). 명령 전용의 둘째 구현을 두지 않는다:
 * 폰 화면의 타일·페이지·설정이 부르는 그 메서드(세션의 모니터 앱, 폰 터미널, 잡기, 즐겨찾기 책상, 설정 반영 표 …)를 그대로 부른다.
 * 화면(Activity)에 매인 것은 화면이 없으면 "폰에서 Pocketop 을 연 뒤" 라고 답한다. 메인 스레드의 것은 {@link #onMain} 으로 넘긴다.
 * <p>
 * 화면 층에 둔다: 명령은 화면을 모르고 포트({@link CommandScreen})만 안다. 앱({@code PocketopApp})이 이것을 명령에 넘기고,
 * 폰 화면(PocketopActivity)이 뜨고 질 때 {@link #attach}·{@link #detach} 한다 (docs/layers.md 꼴 4). 프로세스에 하나 ({@link #get}).
 */
public final class ScreenFeatures implements CommandScreen, MonitorCommands.Port, MediaCommands.Port, HomeCommands.Port, WorkCommands.Port, InputCommands.Port,
        DebugCommands.Port {
    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다 (화면은 detach 로 놓는다)
    private static ScreenFeatures instance;

    /**
     * 프로세스에 하나인 화면 쪽 기능 묶음을 얻는다. 처음 부를 때 만든다.
     *
     * @param c 아무 Context (앱의 것으로 바꿔 쓴다)
     * @return 프로세스에 하나인 것
     */
    public static synchronized ScreenFeatures get(Context c) {
        if (instance == null) instance = new ScreenFeatures(c.getApplicationContext());
        return instance;
    }

    /** 셸로 찍기를 기다리는 상한 */
    private static final long SHOT_SHELL_MS = 15_000;
    /** 셸로 키를 넣기를 기다리는 상한 (input --real) */
    private static final long INPUT_SHELL_MS = 10_000;
    /** 명령 {@code debug} 가 낱말의 답을 기다리는 상한 (초): 연결 순간 경주처럼 셸을 거치는 낱말이 있다 */
    private static final int DEBUG_WAIT_SEC = 60;

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** 지금 살아 있는 화면 (없으면 null). 메인 스레드에서만 읽고 쓴다 */
    private PocketopActivity activity;

    /** @param app 앱 Context */
    private ScreenFeatures(Context app) { this.app = app; }

    /**
     * 화면이 세션에 붙었다 (메인 스레드). 지난 프로세스가 남긴 알림이 있으면 명령이 이 화면의 머리줄에 낸다.
     *
     * @param a 붙은 화면
     */
    public void attach(PocketopActivity a) {
        activity = a;
        PocketopCommands.get(app).screenAttached();
    }

    /**
     * 화면이 떨어진다 (메인 스레드). 새 화면이 먼저 붙었으면 그대로 둔다.
     *
     * @param a 떨어지는 화면
     */
    public void detach(PocketopActivity a) { if (activity == a) activity = null; }

    /** @return 명령 표에 넣을 포트 묶음 */
    @Override public ScreenPorts ports() { return new ScreenPorts(this, this, this, this, this, this); }

    @Override public boolean open() { return activity != null; }

    @Override public void toast(PhoneHeadline.Toast kind, String text) { if (activity != null) activity.toast(kind, text); }

    @Override public void quitPocketop() { if (activity != null) activity.quitPocketop(true); }

    @Override public boolean monitorOpen() { return activity != null && activity.monitorOpen(); }

    /** 메인 스레드에서 돌리고 답을 기다린다 (명령과 같은 상한) */
    private <T> T onMain(Callable<T> c) { return PocketopCommands.get(app).onMain(c); }

    /**
     * 화면에 매인 일 하나를 메인 스레드에서. 답(안 된 까닭)은 글을 만드는 것으로 돌려준다: 글은 부른 스레드에서 꺼낸다
     * (결정 128: 명령줄에서 부르면 영어, 메인 스레드는 폰의 언어로 돈다). 됐으면 null
     */
    private interface OnScreen { java.util.function.Supplier<String> run(PocketopActivity a); }

    private String withScreen(OnScreen r) {
        java.util.function.Supplier<String> why = onMain(() -> {
            PocketopActivity a = activity;
            return a == null ? () -> Texts.get(R.string.cmd_no_screen) : r.run(a);
        });
        return why == null ? null : why.get();
    }

    /** @return 화면 층이 이미 만든 글(그 언어 그대로)을 {@link OnScreen} 의 답으로, null 이면 null */
    private static java.util.function.Supplier<String> fixed(String text) { return text == null ? null : () -> text; }

    /**
     * 읽어서 글로 엮기만 하는 일을 메인 스레드에서: 부른 쪽의 글 언어를 싣는다 (화면을 바꾸는 일은 {@link #onMain}).
     *
     * @param c 읽어서 글로 엮는 일
     * @param <T> 답의 형
     * @return 그 일의 답
     */
    private <T> T onMainText(Callable<T> c) { return onMain(Texts.carry(c)); }

    /** 화면에 매인 일 하나: 답은 글의 번호(0 이면 됨)라 글은 부른 스레드에서 꺼낸다 (결정 128: 명령줄에서 부르면 영어) */
    private interface OnScreenText { @androidx.annotation.StringRes int run(PocketopActivity a); }

    private String withScreenText(OnScreenText r) {
        int id = onMain(() -> {
            PocketopActivity a = activity;
            return a == null ? R.string.cmd_no_screen : r.run(a);
        });
        return id == 0 ? null : Texts.get(id);
    }

    private PhoneScreen phone(PocketopActivity a) { return a.pocketop; }

    // ================= 모니터 =================
    @Override public String openDesktop() {
        if (!GuestState.read().desktopUsable()) return Texts.get(R.string.ubuntu_no_desktop);
        String r = withScreen(a -> { a.openApp(MonitorApp.DESKTOP); return null; });
        if (r == null) r = monitorProblem();
        // Windows 프로그램 준비 동안은 데스크톱을 앞에 두되 끝나야 열린다 (모니터에는 'Windows 프로그램 준비 중' 안내)
        return r == null && UbuntuSetup.get(app).wineFinishing() ? Texts.get(R.string.wine_finish_opens_after) : r;
    }

    @Override public String closeDesktop() { return withScreen(a -> { a.quitDesktop(); return null; }); }

    @Override public String openStream(String pc) {
        String r = withScreen(a -> {
            MoonlightStream s = a.session.moonlight();
            if (s.pcs().isEmpty()) return () -> Texts.get(R.string.moon_cmd_no_pcs);
            if (!pc.isEmpty()) {
                StreamPc found = null;
                for (StreamPc p : s.pcs()) if (p.name.equalsIgnoreCase(pc) || p.uuid.equalsIgnoreCase(pc) || p.matches(pc)) found = p;
                if (found == null) return () -> Texts.get(R.string.cmd_no_pc, pc);
                s.select(found);   // 게임 스트리밍 페이지에서 PC 카드를 누른 것과 같다
            }
            a.openApp(MonitorApp.MOONLIGHT);
            return null;
        });
        return r == null ? monitorProblem() : r;
    }

    /** 모니터 화면이 뜨기를 기다리는 시한과 보는 사이. 포커스를 되찾거나 모니터가 깨어난 뒤에 뜨는 때가 있다 */
    private static final long MONITOR_WAIT_MS = 4_000, MONITOR_LOOK_MS = 200;

    /** 모니터 앱을 연 뒤: 모니터 화면이 떠 있으면 null, 뜨지 않으면 그 까닭. 화면 없이 '열림' 이라고 답하지 않게 한다 */
    private String monitorProblem() {
        for (long end = android.os.SystemClock.elapsedRealtime() + MONITOR_WAIT_MS; ; android.os.SystemClock.sleep(MONITOR_LOOK_MS)) {
            int why = onMain(() -> activity == null ? R.string.cmd_no_screen : activity.monitorProblem());
            if (why == 0) return null;
            boolean soon = why == R.string.monitor_retrying || why == R.string.monitor_waking;
            if (!soon || android.os.SystemClock.elapsedRealtime() >= end) return Texts.get(why);
        }
    }

    @Override public String closeStream() {
        return withScreen(a -> {
            if (a.session.moonlight().state() == MoonlightStream.State.IDLE) return () -> Texts.get(R.string.cmd_stream_not_connected);
            a.session.moonlight().disconnect();
            return null;
        });
    }

    @Override public String openTerminal() {
        return withScreen(a -> {
            a.phoneTerminal.open();
            return a.phoneTerminal.isOpen() ? null : () -> Texts.get(R.string.cmd_terminal_unable);
        });
    }

    @Override public String closeTerminal() {
        return withScreen(a -> {
            if (!a.phoneTerminal.isOpen()) return () -> Texts.get(R.string.cmd_terminal_not_open);
            a.phoneTerminal.close();
            return null;
        });
    }

    @Override public String secondScreenOn(boolean restart) {
        return withScreen(a -> {
            if (a.phoneOutput.on(restart)) return null;
            int why = a.phoneOutput.refusal();
            return () -> Texts.get(why == 0 ? R.string.cmd_second_needs_restart : why);
        });
    }

    @Override public String secondScreenOff() { return withScreen(a -> { a.phoneOutput.off(); return null; }); }

    @Override public String secondScreen() {
        return onMainText(() -> {
            PocketopActivity a = activity;
            if (a == null) return Texts.get(R.string.cmd_no_screen);
            return a.phoneOutput.status();
        });
    }

    @Override public String capture(boolean keyboard, Boolean on) {
        return withScreen(a -> {
            boolean now = keyboard ? a.capture.keyboard() : a.capture.mouse();
            if (keyboard && on != null && on == now) return null;
            if (keyboard) a.capture.toggleKeyboard(InputCapture.Cause.COMMAND);
            else a.capture.setMouse(on == null ? !now : on, InputCapture.Cause.COMMAND);
            return null;
        });
    }

    @Override public String captureState() {
        return onMainText(() -> {
            PocketopActivity a = activity;
            if (a == null) return Texts.get(R.string.cmd_no_screen);
            return Texts.get(R.string.cmd_capture_now, onOff(a.capture.mouse()), onOff(a.capture.keyboard())) + "\n" + clipState(a);
        });
    }

    /** 폰의 다른 앱에서 복사한 글이 언제 우분투로 가나 한 줄 */
    private static String clipState(PocketopActivity a) {
        if (!PocketopSettings.shellInput(a))
            return Texts.get(R.string.cmd_capture_clip_wait, Texts.get(R.string.cmd_capture_clip_off, Texts.get(R.string.setting_shell_input)));
        ClipAway.State s = a.clips.awayState();
        String why = s.why(new PocketopSettings(a).monitorHz());
        if (why != null) return Texts.get(R.string.cmd_capture_clip_wait, why);
        return Texts.get(s == ClipAway.State.OK ? R.string.cmd_capture_clip_now : R.string.cmd_capture_clip_untried);
    }

    private static String onOff(boolean on) { return Texts.get(on ? R.string.setting_on : R.string.setting_off); }

    @Override public String quit() {
        String busy = PocketopCommands.get(app).runningJob();
        if (busy == null) busy = GuestWork.PROCESS.now();
        if (busy != null) return Texts.get(R.string.ubuntu_work_busy, busy);
        return withScreen(a -> {
            // 답이 부른 쪽에 닿을 틈을 두고 종료 타일과 같은 길로 ('나중에' 로 미룬 우분투 일부터)
            main.postDelayed(() -> {
                PocketopActivity now = activity;
                if (now == null || QuitLater.of(now).run(now)) return;
                now.quitPocketop(true);
            }, Jobs.DELAY_MS);
            return null;
        });
    }

    @Override public List<String[]> tiles() {
        return onMainText(() -> {
            List<String[]> out = new ArrayList<>();
            PocketopActivity a = activity;
            if (a == null || phone(a) == null) return out;
            for (TileGrid.Tile t : phone(a).commandTiles())
                out.add(new String[]{t.id, t.label, t.sub == null ? "" : t.sub, t.on ? "on" : "off"});
            return out;
        });
    }

    @Override public String press(String id) {
        return withScreen(a -> {
            if (phone(a) == null) return () -> Texts.get(R.string.cmd_no_screen);
            return phone(a).pressTile(id) ? null : () -> Texts.get(R.string.cmd_no_tile, id);
        });
    }

    @Override public String monitor() {
        io.github.gjaku1031.pocketop.connectrace.HeldBack h = io.github.gjaku1031.pocketop.connectrace.ConnectRace.of(app).readHeldBack();
        String held = h.now() ? "\n" + Texts.get(R.string.cmd_monitor_held, h.goalHz() + "Hz", h.usedHz() + "Hz") : "";
        return onMainText(() -> String.join("\n", io.github.gjaku1031.pocketop.report.AndroidReport.monitor(app))) + held;
    }

    @Override public String retryRate() {
        return io.github.gjaku1031.pocketop.connectrace.ConnectRace.of(app).retryRate() ? null : Texts.get(R.string.cmd_monitor_retry_none);
    }

    /** 상주가 패널을 끄고 켰다고 답하기를 기다리는 시한과 보는 사이 */
    private static final long PHONE_DARK_WAIT_MS = 15_000, PHONE_DARK_LOOK_MS = 200;

    @Override public String phoneScreen(boolean on) {
        String no = onMainText(() -> {
            PhoneDark dark = PhoneDarkFeed.of(app).dark();
            if (!on) return io.github.gjaku1031.pocketop.screen.phone.PhoneDarkWords.no(dark.off());
            dark.on();
            return null;
        });
        if (no != null) return no;
        for (long end = android.os.SystemClock.elapsedRealtime() + PHONE_DARK_WAIT_MS; android.os.SystemClock.elapsedRealtime() < end; ) {
            if (onMain(() -> PhoneDarkFeed.of(app).dark().quiet())) break;
            android.os.SystemClock.sleep(PHONE_DARK_LOOK_MS);
        }
        return null;
    }

    @Override public String phoneScreenState() {
        return onMainText(() -> io.github.gjaku1031.pocketop.screen.phone.PhoneDarkWords.status(app));
    }

    // ================= 카메라·마이크·소리 =================
    @Override public List<String[]> cameras() {
        List<String[]> out = new ArrayList<>();
        for (io.github.gjaku1031.pocketop.camera.CameraList.Entry e : io.github.gjaku1031.pocketop.camera.CameraChoice.entries(app)) out.add(new String[]{e.key, e.label, e.cam == null ? "" : e.cam.id});
        return out;
    }

    @Override public String cameraUser() {
        MediaInUse.Snapshot s = MediaInUse.now();
        return !s.camera ? null : s.cameraApp == null ? "" : s.cameraApp;
    }

    @Override public List<String[]> mics() {
        List<String[]> out = new ArrayList<>();
        for (io.github.gjaku1031.pocketop.media.MicChoice.Entry e : io.github.gjaku1031.pocketop.media.Mic.entries(app)) out.add(new String[]{e.key, e.label, e.dev == null ? "" : String.valueOf(e.dev.id)});
        return out;
    }

    @Override public String micUser() {
        MediaInUse.Snapshot s = MediaInUse.now();
        return !s.mic ? null : s.micApp == null ? "" : s.micApp;
    }

    @Override public List<String[]> outputs() {
        // 묶음은 읽을 때마다 이름을 새로 짓는다: 부른 쪽의 언어로 읽는다
        return onMainText(() -> {
            List<String[]> out = new ArrayList<>();
            PocketopActivity a = activity;
            if (a == null || phone(a) == null) return out;
            for (PhoneScreenState.AudioRow r : phone(a).gather.state().audioRows()) out.add(new String[]{r.key, r.label, r.on ? "on" : "off"});
            return out;
        });
    }

    @Override public String useOutput(String key) { return withScreen(a -> { a.setAudioTarget(key); return null; }); }

    private AudioManager audio() { return (AudioManager) app.getSystemService(Context.AUDIO_SERVICE); }

    @Override public int volume() {
        AudioManager am = audio();
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        return max <= 0 ? 0 : Math.round(am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / max);
    }

    @Override public void setVolume(int percent) {
        AudioManager am = audio();
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(percent * max / 100f), 0);   // 소리 페이지의 음량 막대와 같다
    }

    @Override public boolean muted() { return audio().isStreamMute(AudioManager.STREAM_MUSIC); }

    @Override public void setMuted(boolean mute) {
        audio().adjustStreamVolume(AudioManager.STREAM_MUSIC, mute ? AudioManager.ADJUST_MUTE : AudioManager.ADJUST_UNMUTE, 0);   // 데스크톱 음소거가 따라간다 (media.GuestVolume)
    }

    // ================= 홈·모양 =================
    @Override public String addFavourite(String kind, String name, String value) {
        io.github.gjaku1031.pocketop.favourite.Favourite.Kind k = io.github.gjaku1031.pocketop.favourite.Favourite.Kind.valueOf(kind.toUpperCase(Locale.ROOT).replace('-', '_'));
        return withScreen(a -> phone(a) == null ? () -> Texts.get(R.string.cmd_no_screen) : fixed(phone(a).addFavourite(k, name, value)));
    }

    @Override public String removeFavourite(String id) {
        return withScreen(a -> phone(a) == null ? () -> Texts.get(R.string.cmd_no_screen) : phone(a).removeFavourite(id) ? null : () -> Texts.get(R.string.cmd_no_tile, id));
    }

    private Notices board() { return AndroidNotices.of(app).notices; }

    @Override public List<String[]> notices() {
        List<String[]> out = new ArrayList<>();
        SimpleDateFormat f = new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT);
        for (Notices.Past p : board().past()) out.add(new String[]{f.format(new Date(p.at())), p.title(), p.outcome() == null ? "" : Texts.get(p.outcome().label)});
        return out;
    }

    @Override public int waiting() { return board().waiting().size(); }

    @Override public void clearNotices() { board().clearPast(); }   // 알림 페이지의 '모두 지우기'와 같다 (바뀜으로 다시 그린다)

    @Override public String side(boolean on) {
        return withScreen(a -> {
            if (phone(a) == null) return () -> Texts.get(R.string.cmd_no_screen);
            phone(a).showSide(on);
            return null;
        });
    }

    @Override public String tileIcon(String tile, String guestPath) {
        Uri photo;
        try {
            photo = guestPath == null ? null : GuestPath.readable(app, guestPath);
        } catch (IOException e) {
            return io.github.gjaku1031.pocketop.failure.FailureText.text(e);
        }
        if (guestPath != null && photo == null) return Texts.get(R.string.pocketop_file_missing, guestPath);
        return withScreen(a -> {
            PhoneScreen p = phone(a);
            if (p == null) return () -> Texts.get(R.string.cmd_no_screen);
            if (p.homeTiles().stream().noneMatch(t -> t.id.equals(tile))) return () -> Texts.get(R.string.cmd_no_tile, tile);
            // 홈 타일을 꾹 눌러 '아이콘 이미지'·'기본 아이콘' 을 고른 것과 같다
            if (photo == null) p.dropTileIcon(tile);
            else p.pickedTileIcon(tile, photo);
            return null;
        });
    }

    @Override public String open(String url) {
        if (!WebUrls.allowed(url)) return Texts.get(R.string.web_refused, WebUrls.forLog(url));
        return withScreen(a -> {
            // 게스트의 pocketop-open 과 같은 길. 붙은 화면이 없으면 BrowserOpen 은 주소를 버린다: 열었다고 답하지 않는다
            if (!a.session.browser().attached()) return () -> Texts.get(R.string.cmd_no_screen);
            a.session.browser().open(url);
            return null;
        });
    }

    // ================= 진행 중인 일 =================
    @Override public String running() {
        List<String> lines = new ArrayList<>();
        String guest = GuestWork.PROCESS.now();
        if (guest != null) lines.add(Texts.get(R.string.cmd_job_ubuntu, guest, UbuntuSetup.get(app).running() ? UbuntuSetup.get(app).progress() : ""));
        String job = PocketopCommands.get(app).runningJob();
        if (job != null) lines.add(Texts.get(R.string.cmd_job_scheduled, job));
        String waiting = CommandStatus.waiting();
        if (waiting != null) lines.add(Texts.get(R.string.cmd_job_waiting, waiting));
        onMainText(() -> {
            PocketopActivity a = activity;
            if (a != null && a.session.moonlight().state() == MoonlightStream.State.PAIRING) lines.add(Texts.get(R.string.cmd_job_stream_pairing));
            PacesetterStatus p = MonitorPacesetter.of(app).status();
            if (p == PacesetterStatus.PAIRING || p == PacesetterStatus.INSTALLING || p == PacesetterStatus.WORKING) lines.add(Texts.get(R.string.cmd_job_pacesetter, p.sub()));
            return null;
        });
        return String.join("\n", lines);
    }

    @Override public String stop() {
        List<String> stopped = new ArrayList<>();
        // 설정 › 우분투의 '중지' (명령 ubuntu replace stop 과 같은 일)
        if (UbuntuSetup.get(app).cancelReplace()) stopped.add(Texts.get(R.string.ubuntu_replace_stop_title));
        // 페어링 PIN 알림에서 '거절' 을 누른 것과 같다
        boolean pairing = onMain(() -> {
            PocketopActivity a = activity;
            if (a == null || a.session.moonlight().state() != MoonlightStream.State.PAIRING) return false;
            a.session.moonlight().disconnect();
            return true;
        });
        if (pairing) stopped.add(Texts.get(R.string.cmd_job_stream_pairing));   // 답 글은 부른 스레드에서
        return stopped.isEmpty() ? null : String.join(", ", stopped);
    }

    @Override public String wine() {
        GuestState g = GuestState.read();
        String busy = GuestWork.PROCESS.now();
        UbuntuSetup.Wine wine = UbuntuSetup.get(app).wine();
        return Texts.get(wine == UbuntuSetup.Wine.ON ? R.string.cmd_wine_on : wine == UbuntuSetup.Wine.REMOVED ? R.string.cmd_wine_removed : R.string.cmd_wine_off)
                + (g.desktopUsable() ? "" : " · " + Texts.get(R.string.ubuntu_no_desktop))
                + (busy == null ? "" : " · " + Texts.get(R.string.ubuntu_work_busy, busy))
                + (UbuntuSetup.get(app).wineFinishNeeded() ? " · " + Texts.get(R.string.wine_finish_failed) : "");
    }

    // ================= 화면 찍기 =================
    @Override public String shot(String screen, String guestPath) throws Exception {
        boolean monitor = screen.equals("monitor");
        String path = guestPath.isEmpty()
                ? WorkCommands.SHOT_DIR + screen + "-" + new SimpleDateFormat("yyMMdd-HHmmss", Locale.ROOT).format(new Date()) + ".png"
                : GuestPath.guest(Guest.HOME, guestPath);
        File out = GuestPath.hostFile(path);
        // 1) 셸 권한(무선 디버깅 페어링)이 있으면 그 화면 전체: 폰의 다른 앱·커서·모달이 그대로 담긴다
        PhoneCommand.Result r = PhoneCommand.run(app, WorkCommands.shellShot(monitor, path), SHOT_SHELL_MS);
        if (r.ran()) {
            if (r.out().contains(WorkCommands.NO_DISPLAY)) throw new ShownFailure(Texts.get(R.string.cmd_shot_no_monitor));
            if (out == null || !out.isFile() || out.length() == 0) throw new ShownFailure(Texts.get(R.string.cmd_shot_failed, r.out().trim()));
            return Texts.get(R.string.cmd_shot_done_full, path);
        }
        // 2) 셸이 없으면 Pocketop 이 그린 창만 (폰 화면이나 모니터 화면)
        Bitmap bmp = windowShot(monitor);
        // 폰 파일 쓰기가 꺼져 있으면 앱은 폰 저장소에 경로로 쓰지 못한다 (F-180): 우분투의 임시 폴더에 둔다
        if (!PhoneFiles.on(app)) {
            path = WorkCommands.SHOT_DIR_UBUNTU + path.substring(path.lastIndexOf('/') + 1);
            out = GuestPath.hostFile(path);
        }
        if (out == null) {
            // 우분투의 파일을 폰에서 바로 열 수 없는 판
            java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
            if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, png)) throw new IOException("PNG 로 쓰지 못함");
            bmp.recycle();
            Guest.get().write(path, png.toByteArray());
            return Texts.get(R.string.cmd_shot_done_app, path, r.why());
        }
        if (path.startsWith(WorkCommands.SHOT_DIR_UBUNTU)) {
            // 우분투의 프로그램이 그 폴더를 링크로 바꿔 두었으면 앱이 링크 너머(폰, 앱 폴더)에 쓰게 된다
            if (java.nio.file.Files.isSymbolicLink(out.getParentFile().toPath())) throw new ShownFailure(Texts.get(R.string.pocketop_folder_failed, path));
            PhoneStorage.checkWrite(app, out);
        }
        File dir = out.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new ShownFailure(Texts.get(R.string.pocketop_folder_failed, path));
        File noMedia = new File(dir, WorkCommands.NO_MEDIA);   // 갤러리에 잡히지 않게 (셸 길은 touch 로 같은 일)
        if (!noMedia.isFile() && !noMedia.createNewFile()) throw new ShownFailure(Texts.get(R.string.pocketop_folder_failed, path));
        try (FileOutputStream o = new FileOutputStream(out)) {
            if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, o)) throw new IOException("PNG 로 쓰지 못함");
        } finally {
            bmp.recycle();
        }
        return Texts.get(R.string.cmd_shot_done_app, path, r.why());
    }

    /** Pocketop 의 창(폰 화면 또는 모니터의 Presentation)을 PixelCopy 로. 창이 없거나 찍지 못하면 ShownFailure */
    private Bitmap windowShot(boolean monitor) throws ShownFailure, InterruptedException {
        Window w = onMain(() -> {
            PocketopActivity a = activity;
            if (a == null) return null;
            if (!monitor) return a.getWindow();
            return a.presentation == null ? null : a.presentation.getWindow();
        });
        if (w == null) throw new ShownFailure(Texts.get(monitor ? R.string.cmd_shot_no_monitor : R.string.cmd_no_screen));
        int[] size = onMain(() -> new int[]{w.getDecorView().getWidth(), w.getDecorView().getHeight()});
        int width = size[0], height = size[1];
        if (width <= 0 || height <= 0) throw new ShownFailure(Texts.get(R.string.cmd_no_screen));
        Bitmap bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        CountDownLatch done = new CountDownLatch(1);
        int[] result = {PixelCopy.ERROR_UNKNOWN};
        onMain(() -> {
            PixelCopy.request(w, bmp, code -> { result[0] = code; done.countDown(); }, main);
            return null;
        });
        if (!done.await(10, TimeUnit.SECONDS) || result[0] != PixelCopy.SUCCESS) {
            bmp.recycle();
            throw new ShownFailure(Texts.get(R.string.cmd_shot_failed, "PixelCopy " + result[0]));
        }
        return bmp;
    }

    // ================= 입력 넣기 =================
    @Override public String keys(int[] codes, boolean real) {
        if (!real) {
            int[] scans = new int[codes.length];
            for (int i = 0; i < codes.length; i++) scans[i] = scanOf(codes[i]);
            return withScreenText(a -> a.injectKeys(codes, scans));
        }
        // 진짜 길: 안드로이드에 든 키는 앞에 있는 앱이 받는다. Pocketop 이 앞에 있고 기다리는 폰 허용 요청이 없을 때만.
        // 셸에 붙는 데 몇 초 걸리니 붙은 뒤 보내기 바로 전에 한 번 더 본다 (남는 틈은 셸이 키를 넣는 동안뿐: docs/DEBUGGING.md)
        String blocked = realBlocked();
        if (blocked != null) return blocked;
        if (codes.length > 1 && !io.github.gjaku1031.pocketop.capability.Api.android13()) return Texts.get(R.string.cmd_input_real_combo_old);
        PhoneCommand.Result r = PhoneCommand.run(app, InputCommands.shellLine(codes), INPUT_SHELL_MS, this::realBlocked);
        if (!r.ran()) return Texts.get(R.string.cmd_input_real_failed, r.why());
        return r.out().isBlank() ? null : Texts.get(R.string.cmd_input_real_failed, r.out().trim());
    }

    @Override public String click(int x, int y, String button) {
        int mask = button.isEmpty() ? 0 : button.equals("right") ? android.view.MotionEvent.BUTTON_SECONDARY
                : button.equals("middle") ? android.view.MotionEvent.BUTTON_TERTIARY : android.view.MotionEvent.BUTTON_PRIMARY;
        return withScreenText(a -> a.injectClick(x, y, mask));
    }

    /** {@code input --real} 을 지금 넣으면 안 되는 까닭 (부른 스레드의 언어), 넣어도 되면 null: Pocketop 이 앞이 아니거나 폰 허용 요청이 기다린다 */
    private String realBlocked() {
        if (!board().waiting().isEmpty()) return Texts.get(R.string.cmd_input_real_waiting);
        return withScreenText(a -> a.hasWindowFocus() ? 0 : R.string.cmd_input_not_front);
    }

    @NotShown("디버그 인텐트의 답")
    @Override public String ask(String area, String rest) {
        // 낱말은 메인 스레드에서 돈다: 메인에서 기다리면 영영 오지 않는다 (명령 코어는 뒷 스레드에서 부른다)
        if (Looper.myLooper() == Looper.getMainLooper()) return "실패: 메인 스레드에서 부름";
        java.util.concurrent.CompletableFuture<String> f = new java.util.concurrent.CompletableFuture<>();
        main.post(() -> {
            PocketopActivity a = activity;
            if (a == null) f.complete(DebugCommands.NO_SCREEN);
            else a.debugAsk(area, rest, f::complete);
        });
        try {
            return f.get(DEBUG_WAIT_SEC, java.util.concurrent.TimeUnit.SECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            return "실패: " + DEBUG_WAIT_SEC + "초 안에 답이 없음";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "실패: 기다리다 끊김";
        } catch (java.util.concurrent.ExecutionException e) {
            return "실패: " + e.getCause();
        }
    }

    /** 키코드의 스캔코드 (리눅스 evdev 번호): 데스크톱은 스캔코드로 받는다. 안드로이드 기본 키 표({@code Generic.kl})에서 처음 나오는 번호, 없으면 0 */
    private static int scanOf(int code) {
        for (int scan = 1; scan < 584; scan++) if (io.github.gjaku1031.pocketop.evdev.EvdevKeys.keyCode(scan) == code) return scan;
        return 0;
    }
}
