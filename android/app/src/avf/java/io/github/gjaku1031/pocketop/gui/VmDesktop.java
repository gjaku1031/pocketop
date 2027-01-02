package io.github.gjaku1031.pocketop.gui;

import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.Surface;

import io.github.gjaku1031.pocketop.guest.Guest;
import io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputLayout;
import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayCommand;
import io.github.gjaku1031.pocketop.relay.RelayProcess;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.vm.VmClient;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * 가상 머신의 데스크탑 하나: 메인 프로세스가 보내는 것({@link DesktopStub})을 화면({@link ScreenOwner})·입력({@link GuestInput})·소리·클립보드·글자에
 * 나눠 주고, 데스크탑의 상태를 메인에 알린다. {@code :gpu} 프로세스에 하나다 ({@link GuiService})
 */
final class VmDesktop extends DesktopStub implements ScreenOwner.Port<Surface> {
    /** 게스트의 KDE 세션 (vm/system) */
    private static final String SESSION = "pocketop-desktop.service";
    /** 세션을 띄우거나 내리기를 기다리는 한도 (초). 내릴 때 프로그램들이 저장하고 끝날 틈 */
    private static final int SESSION_SECONDS = 15;
    /**
     * 끝내기를 기다리는 한도 (ms): 세션 내리기와 렌더러 끝내기. 우분투가 꺼지는 중이면 다 꺼질 때까지라, 앱의 종료가 그것을 기다리는 40초보다 길다
     */
    private static final long QUIT_MS = 45_000;

    private final ActivityManager phone;
    private final Context app;
    private final GuestVideo video;
    private final VmClient machine;
    private final MainReports reports = new MainReports();
    private final ScreenOwner<Surface> screen;
    private final Thread screenThread;
    private final GuestInput input;
    private final PhoneSpeaker speaker;
    private final DesktopSound sound;
    private final DesktopClip clip;
    private final DesktopMarks marks;
    private final DesktopSetting layout, cursorBlur;
    private final MonitorScale scale;
    private final SecondScreen<Surface> second;
    private final LayoutFeed screens;
    /** 꽂아 둔 둘째 화면의 {너비, 높이}. 없으면 둘 다 0 */
    private volatile int[] secondSize = {0, 0};
    private volatile boolean up;
    private final InputOrder order;
    private final DesktopBrowser browser = new DesktopBrowser(Guest.get(), reports::browserShown, DesktopBrowser.WAIT_MS);
    private final GpuDriver driver;
    /** 지금 이음. dump 만 본다 */
    private volatile RendererLink link;

    VmDesktop(Context c) {
        phone = c.getSystemService(ActivityManager.class);
        app = c.getApplicationContext();
        machine = new VmClient(c);
        driver = new GpuDriver(c.getFilesDir());
        GpuDriver.keepShaders(c.getCacheDir());
        video = new GuestVideo(machine, () -> GuestVideo.wanted(app));
        input = new GuestInput(machine);
        clip = new DesktopClip(machine, new DesktopClip.Phone() {
            @Override public void text(String s, boolean secret) { reports.clipboard(s, secret); }
            @Override public void movedOn() { reports.clipboardMovedOn(); }
        });
        marks = new DesktopMarks(machine, new File(c.getFilesDir(), ".wayland-rt"));
        screens = new LayoutFeed(machine, this::arranged);
        second = new SecondScreen<>(new SecondScreen.Port() {
            @Override public void state(int state) { reports.phone(state); }
            @Override public void plugged(int w, int h) { secondPlugged(w, h); }
        });
        layout = new DesktopSetting(machine, "/run/pocketop/bin/pocketop-keyboard-layout", "--live");
        cursorBlur = new DesktopSetting(machine, "/run/pocketop/bin/pocketop-cursor-blur");
        scale = new MonitorScale(machine);
        order = new InputOrder((code, a, b) -> {
            RendererLink l = link;
            if (l != null) l.touched();
            input.input(code, a, b);
        }, () -> new ImeLine(machine, input));
        screen = new ScreenOwner<>(this, new LinkEnds(new File(c.getFilesDir(), "link-ends"), era(c), now(), driver::failed), ScreenOwner.AGAIN_MS);
        screenThread = new Thread(screen, "pocketop-screen");
        speaker = new PhoneSpeaker(c);
        sound = new DesktopSound(machine, speaker);
        screenThread.start();
        machine.listen((now, why) -> {
            input.machine(now == VmClient.State.UP);
            screen.machine(now);
        });
        machine.listenUbuntu(screen::ubuntu);
    }

    /** 폰이 켜진 번째와 앱을 깐 때 ({@link LinkEnds}) */
    private static String era(Context c) {
        long installed = 0;
        try {
            installed = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).lastUpdateTime;
        } catch (PackageManager.NameNotFoundException e) {
            Log.w(DesktopCodes.TAG, "앱을 깐 때를 모름", e);
        }
        return Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, 0) + "/" + installed;
    }

    /** 폰에서 보는 것 (dumpsys, docs/DEBUGGING.md) */
    @NotShown("dumpsys 의 답")
    String describe() {
        RendererLink l = link;
        return screen.describe() + "\n" + second.describe() + "\n" + sound + (l == null ? "" : "\n지난번에 물은 뒤: " + l.stats());
    }

    // ================= 메인이 보내는 것 =================
    @Override void surface(Surface s, int w, int h, OutputRefresh hz, int dpi) {
        if (s != null && s.isValid()) screen.surface(s, w, h, hz, dpi);
    }

    @Override void refresh(float activeHz) { screen.refresh(activeHz); }

    @Override void clear() {
        screen.clear();
        order.reset();   // 뗌이 더 오지 않을 수 있다
    }

    @Override void move(int x, int y) { order.input(DesktopCodes.T_MOVE, x, y); }
    @Override void button(int button, int down) { order.input(DesktopCodes.T_BUTTON, button, down); }
    @Override void axis(int vertical, int horizontal) { order.input(DesktopCodes.T_AXIS, vertical, horizontal); }
    @Override void key(int code, int down) { order.input(DesktopCodes.T_KEY, code, down); }
    @Override void commit(String s) { order.text('C', s == null ? "" : s); }
    @Override void preedit(String s) { order.text('P', s); }
    @Override void awaitField() { order.text('F', ""); }
    @Override void keyboardLayout(String xkb) { layout.set(xkb); }
    @Override void cursorBlur(boolean on) { cursorBlur.set(on ? "on" : "off"); }
    @Override void clipboard(String s, boolean secret) { clip.phoneCopied(s, secret); }
    @Override void audioTarget(String target) { speaker.setTarget(target); }
    @Override void guestVolume(int raw) { sound.volume(raw); }

    @Override void phoneOn(boolean on) { second.on(on); }

    @Override void phoneSize(String spec) {
        String[] f = spec.split(" ");
        second.size(Integer.parseInt(f[0]), Integer.parseInt(f[1]));
    }

    @Override void phoneSurface(Surface s, int w, int h) {
        boolean there = s != null && s.isValid();
        second.surface(there ? s : null, w, h);
    }

    @Override void phoneTouch(int action, int x, int y) {
        order.input(action == 0 ? DesktopCodes.T_PHONE_DOWN : action == 1 ? DesktopCodes.T_PHONE_UP : DesktopCodes.T_PHONE_MOVE, x, y);
    }

    @Override void openBrowser(String url) { browser.open(url); }

    @Override void watch(IBinder main) {
        reports.to(main);
        second.tell();   // 데스크탑이 떴다는 말보다 먼저: 메인은 그때 둘째를 켤 수 있는지 본다
        screen.wanted(true);   // 새로 붙은 메인은 데스크탑을 바란다고 안다. 다르면 이 뒤에 오는 원하는 상태가 바꾼다 (GuiLink)
        if (screen.up()) state(DesktopCodes.DESKTOP_UP);
    }

    @Override void desktopWanted(boolean on) { screen.wanted(on); }
    @Override void installed() { screen.installed(); }

    @Override void quit() {
        Log.i(DesktopCodes.TAG, "종료");
        screen.quit();
        new Thread(() -> {
            try {
                screenThread.join(QUIT_MS);
            } catch (InterruptedException ignored) {
                // 어차피 아래에서 프로세스째 끝낸다
            }
            die();
        }, "pocketop-quit").start();
    }

    // ================= 화면의 주인이 시키는 것 =================
    @Override public void startMachine() { machine.start(); }
    @Override public void die() { Process.killProcess(Process.myPid()); }

    @Override public ScreenOwner.Link<Surface> open(int w, int h, float hz) throws IOException { return link = new RendererLink(app, phone, machine, screen, second, w, h, hz, driver); }

    @Override public void session(boolean on) throws IOException {
        if (on) link.decode(video.settle());   // 세션보다 먼저: 프로그램은 뜰 때의 환경만 안다
        RelayProcess p = new Relay(machine).start(new RelayCommand("systemctl", on ? "start" : "stop", on ? "--no-block" : "--quiet", SESSION).user("root").mergeErrors());
        try {
            if (!p.waitFor(SESSION_SECONDS, TimeUnit.SECONDS)) throw new IOException("systemctl is still running");
            if (p.exitValue() != 0) throw new IOException(new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8)).readLine());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            p.destroy();
        }
    }

    @Override public void state(int state) {
        boolean up = this.up = state == DesktopCodes.DESKTOP_UP;
        if (!up) order.reset();   // 끝난 데스크탑에 밀린 것이 다음 데스크탑에 들어가지 않게
        sound.up(up);
        clip.up(up);
        marks.up(up);
        layout.up(up);
        cursorBlur.up(up);
        scale.up(up);
        if (!up) {
            second.on(false);   // 메인도 끈다 (PhoneOutputLife.changed). 다음 데스크탑에 잠깐 꽂혔다 빠지지 않게
            oneScreen();
        }
        second.desktop(up ? link : null);
        reports.desktop(up || state == DesktopCodes.DESKTOP_STARTING ? state : why(state));
    }

    /** 우분투가 왜 없는지 가상 머신이 더 잘 알면 그것으로 */
    private int why(int state) {
        if (machine.blockedByOther()) return DesktopCodes.DESKTOP_OTHER_APP;
        int shortMb = machine.shortMb();
        return shortMb < 0 ? state : shortMb == 0 ? DesktopCodes.DESKTOP_RAN_OUT : DesktopCodes.DESKTOP_NO_ROOM | shortMb << DesktopCodes.DESKTOP_MB_SHIFT;
    }

    @Override public void fit(ScreenFit fit) {
        Log.i(DesktopCodes.TAG, "게스트의 화면 " + fit);
        input.fit(fit);
    }

    @Override public void monitor(int w, int h, int dpi) { scale.monitor(w, h, dpi); }

    // ================= 둘째 화면 =================
    /** 뺄 때도 KWin 이 정말 거둘 때까지는 듣는다: 그때까지 마우스는 두 화면의 셈으로 가야 한다 */
    private void secondPlugged(int w, int h) {
        secondSize = new int[] {w, h};
        reports.phoneLayout(null);   // 앞 배치로 마우스가 넘어가지 않게
        if (w != 0) screens.on(true);
        else if (!up) oneScreen();
    }

    /** KWin 이 두 화면을 이렇게 놓았다 */
    private void arranged(PhoneOutputLayout l) {
        int[] size = secondSize;
        if (size[0] == 0) {
            if (!l.enabled) oneScreen();
            return;
        }
        Log.i(DesktopCodes.TAG, "배치: " + l);
        input.screens(l, size[0], size[1]);
        reports.phoneLayout(l.line());
    }

    private void oneScreen() {
        screens.on(false);
        input.screens(null, 0, 0);
    }

    @Override public long now() { return SystemClock.elapsedRealtime(); }
}
