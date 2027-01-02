package io.github.gjaku1031.pocketop.screen;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import io.github.gjaku1031.pocketop.PocketopActivity;
import io.github.gjaku1031.pocketop.command.PocketopCommands;
import io.github.gjaku1031.pocketop.PocketopService;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.RestartActivity;
import io.github.gjaku1031.pocketop.WatchdogJob;
import io.github.gjaku1031.pocketop.guest.Guest;
import io.github.gjaku1031.pocketop.session.PocketopOff;
import io.github.gjaku1031.pocketop.session.PocketopQuit;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 종료 타일의 기기 쪽 ({@link PocketopQuit.Device}). 순서는 {@link PocketopQuit} 가 정하고, 여기는 단계마다 안드로이드·Pocketop 의 일을 한다.
 * 뒷 스레드에서 불리며, 화면·세션 일은 메인 스레드에 넘기고 기다린다. 단계마다 기다림에 상한을 둔다: 끄려고 누른 것이라 하나가 막혀도 다음으로 간다.
 * 로그 태그 {@value #TAG}. 화면 층에 둔다: 폰 화면(Activity)을 닫고 서비스·감시 작업을 내리는, 화면에 매인 일이라서다 (docs/layers.md 꼴 4).
 */
public final class AndroidPocketopQuit implements PocketopQuit.Device {
    static final String TAG = "PocketopQuit";
    /** 경주 상주 내리기의 셸 시간 제한 (ms). 게스트 adb 로 붙는 데 보통 1~2초 */
    private static final long RACE_MS = 4_000;
    /** 기준 화면 풀기를 기다리는 시간 (ms) */
    private static final long PACESETTER_MS = 5_000;
    /**
     * 기준 화면 풀기와 일꾼 상주 내리기(같은 뒷 일)를 프로세스를 내리기 전까지 기다리는 전체 시한 (ms, 그 단계를 시작한 때부터).
     * 바쁜 상주를 다시 묻고(8초) 쉬었다 한 번 더(3초) 하는 것이 겹쳐도 들어가게
     */
    private static final long PACESETTER_TOTAL_MS = 15_000;
    /** 스트림 PC 가 PC 세션 끝내기에 답하기를 기다리는 시간 (ms). PC 가 꺼져 있으면 엔진의 시간 제한(10초)보다 먼저 넘어간다 */
    private static final long MOONLIGHT_MS = 3_000;
    /** 미룬 업데이트의 설치 확인 창에 답할 시간 */
    private static final long UPDATE_MS = 120_000;
    /** 메인 스레드 일 하나를 기다리는 시간 (ms) */
    private static final long MAIN_MS = 2_000;
    private final PocketopActivity act;
    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final int self = android.os.Process.myPid(), uid = android.os.Process.myUid();
    /** 컴포지터 프로세스의 이름 */
    private final String wayland;
    /** 기준 화면 단계가 남긴 뒷 일: 프로세스를 내리기 전에 마저 기다린다 */
    private QuitWait pacer;

    /**
     * Pocketop 끝내기를 만든다.
     *
     * @param act 폰 화면의 Activity (끝낼 때 닫는다)
     */
    public AndroidPocketopQuit(PocketopActivity act) {
        this.act = act;
        this.app = act.getApplicationContext();
        this.wayland = io.github.gjaku1031.pocketop.gui.DesktopProcess.name(app);
    }

    /** 메인 스레드에서 불린다 ({@link PocketopQuit#press}) */
    @Override public String longWork() {
        if (io.github.gjaku1031.pocketop.guest.UbuntuSetup.get(app).running()) return Texts.get(R.string.pocketop_quit_ubuntu);
        String job = PocketopCommands.get(app).runningJob();
        if (job != null) return job;
        if (io.github.gjaku1031.pocketop.backup.AndroidBackupPort.runner(app).busy()) return Texts.get(R.string.pocketop_quit_backup);   // 백업 진행 module: 내보내기·가져오기·시험 풀기
        return null;
    }

    /** 다음에 열 때 무선 디버깅을 다시 켠다: 상주를 내리기 전에 알아 둔 것 */
    private boolean wirelessComesBack;

    @Override public void markOff() {
        wirelessComesBack = io.github.gjaku1031.pocketop.pacesetter.AndroidWirelessReturn.comesBackAfterQuit(app);
        PocketopOff.set(app, true);
    }

    @NotShown("종료 단계의 로그")
    @Override public String run(PocketopQuit.Step s) throws Exception {
        switch (s) {
            case RACE:
                return onMain(() -> {
                    // 상주를 내리기 전에: 무선 디버깅 스스로 끄기가 내린 상주를 죽은 것으로 보고 다시 켜지 않게
                    io.github.gjaku1031.pocketop.pacesetter.WirelessAutoOff.of(app).stopForQuit();
                    // 입력 상주(ADR-0037)도 셸 uid 라 앱을 내려도 남는다: 입력 문으로 끝내라고 한다 (셸을 거치지 않아 기다릴 것이 없다)
                    io.github.gjaku1031.pocketop.shellinput.ShellInput.of(app).stopForQuit();
                    return io.github.gjaku1031.pocketop.connectrace.ConnectRace.of(app).stopForQuit(RACE_MS);
                }).get(RACE_MS + MAIN_MS, TimeUnit.MILLISECONDS);
            case PACESETTER: {
                long start = android.os.SystemClock.elapsedRealtime();
                java.util.concurrent.Future<String> work = onMain(() -> io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter.of(app).releaseForQuit());
                pacer = new QuitWait(work, start + PACESETTER_TOTAL_MS, android.os.SystemClock::elapsedRealtime);
                try {
                    return work.get(PACESETTER_MS, TimeUnit.MILLISECONDS);
                } catch (java.util.concurrent.TimeoutException e) {
                    // 다음 단계로 가되, 프로세스를 내리기 전에 남은 시한만큼 더 기다린다 (일꾼 상주가 풀기를 마치고 내려가게)
                    return "아직 도는 중 — 프로세스를 내리기 전에 더 기다린다";
                }
            }
            case MOONLIGHT: return moonlight();
            case DESKTOP:
                return onMain(() -> {
                    act.quitDesktop();          // 데스크탑 끄기 타일과 같은 길: 컴포지터가 데스크탑을 내리고 제 프로세스를 내린다
                    act.session.stopGuest();    // 로컬 터미널(폰 터미널)의 셸: 다시 뜨지 않게 멈춘다
                    return "컴포지터에 끝내기를 보냄, 로컬 터미널 셸 멈춤";
                });
            case GUEST_TERM: return signal(PocketopQuit.guests(procs(), self, uid, wayland), 15, "SIGTERM");
            case GUEST_KILL: return signal(PocketopQuit.guests(procs(), self, uid, null), 9, "SIGKILL");
            case WIRELESS_OFF: return wirelessOff();
            case NOTIFICATIONS:
                return onMain(() -> {
                    // 서비스를 먼저 멈춘다: START_STICKY 라 멈추지 않은 채 프로세스를 내리면 시스템이 다시 띄운다
                    act.stopService(new Intent(app, PocketopService.class));
                    clearNotices();
                    return "세션 서비스 멈춤, 알림 지움";
                });
            case WATCHDOG: WatchdogJob.cancel(app); return "취소함";
            case UPDATE: return update();
            case TASK: return onMain(() -> { act.finishAndRemoveTask(); return "닫음"; });
            case PROCESS: {
                // 기준 화면 풀기·일꾼 상주 내리기가 아직 돌면 남은 시한까지 (ADR-0073)
                if (pacer != null) Log.i(TAG, "기준 화면 뒷 일 → " + pacer.await());
                // 그 사이 다시 뜬 게스트 프로그램(사용량 읽기 등)이 남지 않게 한 번 더
                String last = signal(PocketopQuit.guests(procs(), self, uid, null), 9, "SIGKILL");
                // 알림도 한 번 더: 알림 단계 뒤에 온 알림(명령의 허용 요청)이 남아 그 단추가 Pocketop 을 다시 깨우지 않게
                clearNotices();
                // 기다리는 사이 사용자가 화면을 다시 열었으면(꺼둠 표시가 풀림) 그 화면째 내리지 않고, 내린 뒤 새 프로세스로 다시 연다
                // (리뷰 셋째 확인 1): 이 프로세스는 반쯤 꺼진 채라 그대로 쓸 수 없다. 다시 여는 길은 앱 재시작과 같다 (RestartActivity, F-59)
                if (PocketopQuit.last(PocketopOff.isOff(app)) == PocketopQuit.Last.REOPEN) {
                    Log.i(TAG, "종료 중에 화면을 다시 열었음: 프로세스를 내리고 다시 연다 (" + last + ")");
                    RestartActivity.restart(app);
                    return "다시 엶";
                }
                Log.i(TAG, "프로세스 내림 (" + last + ", 알림 다시 지움)");
                android.os.Process.killProcess(self);
                return "내림";
            }
            default: return "모르는 단계";
        }
    }

    /** 알림을 지운다. 되돌리지 못해 막힌 채 남은 앱과 켜진 채 남은 절전 모드의 알림은 남긴다: 끝낸 뒤에는 말해 줄 쪽이 없다 */
    private void clearNotices() {
        app.getSystemService(android.app.NotificationManager.class).cancelAll();
        io.github.gjaku1031.pocketop.appstop.DesktopOnly only = io.github.gjaku1031.pocketop.appstop.DesktopOnly.get();
        if (only != null) only.remind();
        io.github.gjaku1031.pocketop.cpulimit.CpuChoice cpu = io.github.gjaku1031.pocketop.cpulimit.CpuChoice.get();
        if (cpu != null) cpu.remind();
    }

    /**
     * 미룬 업데이트: 시스템 설치 확인 창을 띄우고 사람의 답을 기다린다. 깔리면 안드로이드가 이 프로세스를 내리고,
     * 꺼둠 표시가 있어 새 판은 스스로 뜨지 않는다. 취소하거나 {@value #UPDATE_MS}ms 안에 답이 없으면 그냥 끈다
     */
    @NotShown("종료 단계의 로그")
    private String update() throws Exception {
        io.github.gjaku1031.pocketop.update.Updater u = io.github.gjaku1031.pocketop.update.Updater.get(app);
        if (!onMain(() -> { boolean ready = PocketopCommands.get(app).updateAtQuit(); if (ready) u.install(); return ready; })) return "없음";
        long until = System.currentTimeMillis() + UPDATE_MS;
        while (System.currentTimeMillis() < until && u.state().phase == io.github.gjaku1031.pocketop.update.UpdateState.Phase.INSTALLING) Thread.sleep(200);
        return "설치하지 않음 (" + u.state().phase + ")";
    }

    /** 문라이트: 이 프로세스에 스트림이 있을 때만 (폰 화면을 그리면 생긴다). PC 의 답을 길어야 {@value #MOONLIGHT_MS}ms 기다린다 */
    @NotShown("종료 단계의 로그")
    private String moonlight() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<String> result = new AtomicReference<>("PC 의 답을 기다리지 않고 넘어감");
        String started = onMain(() -> {
            io.github.gjaku1031.pocketop.moonlight.MoonlightStream m = act.session.moonlightIfMade();
            if (m == null) return "문라이트를 쓰지 않음";
            m.quitForExit(r -> { result.set(r); done.countDown(); });
            return null;
        });
        if (started != null) return started;
        done.await(MOONLIGHT_MS, TimeUnit.MILLISECONDS);
        return result.get();
    }

    /** 무선 디버깅 끄기: WRITE_SECURE_SETTINGS 가 있을 때만 (연결 순간 경주의 셸 길이 pm grant 로 준다, SecureSettingsGrant). 없으면 건너뛴다 */
    @NotShown("종료 단계의 로그")
    private String wirelessOff() {
        boolean was = wirelessComesBack || io.github.gjaku1031.pocketop.pacesetter.WirelessDebugging.known(app) == io.github.gjaku1031.pocketop.pacesetter.Known.ON;
        io.github.gjaku1031.pocketop.pacesetter.WirelessDebugging.Failure why = io.github.gjaku1031.pocketop.pacesetter.WirelessDebugging.set(app, false);
        if (why == null) {
            if (was) io.github.gjaku1031.pocketop.pacesetter.AndroidWirelessReturn.turnedOffByQuit(app);
            return "끔";
        }
        return why == io.github.gjaku1031.pocketop.pacesetter.WirelessDebugging.Failure.NO_PERMISSION ? "건너뜀 (권한 없음: WRITE_SECURE_SETTINGS)" : "실패 (설정에 쓰지 못함)";
    }

    @Override public String guestOff() throws IOException { return Guest.get().powerOff(); }

    @Override public void awaitGuestExit(long ms) throws InterruptedException {
        long until = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < until) {
            if (PocketopQuit.awaited(procs(), self, uid, wayland).isEmpty()) return;
            Thread.sleep(100);
        }
    }

    @Override public void log(String line) { Log.i(TAG, line); }

    @Override public void failed(String line, Exception e) { Log.w(TAG, line, e); }

    @NotShown("종료 단계의 로그")
    private static String signal(List<Integer> pids, int sig, String name) {
        for (int pid : pids) android.os.Process.sendSignal(pid, sig);
        return name + " " + pids.size() + "개" + (pids.isEmpty() ? "" : " " + pids);
    }

    /**
     * 앱 프로세스(메인·:wayland)는 안드로이드에도 묻는다: release 종류에서는 앱 프로세스가 dumpable 이 아니라,
     * 남의 프로세스를 감추는 /proc(hidepid)에서 같은 uid 끼리도 보이지 않을 수 있다. 게스트 프로그램은 exec 를 거쳐 보인다
     */
    private List<PocketopQuit.Proc> procs() {
        List<PocketopQuit.Proc> out = scan();
        List<android.app.ActivityManager.RunningAppProcessInfo> apps = app.getSystemService(android.app.ActivityManager.class).getRunningAppProcesses();
        if (apps != null) for (android.app.ActivityManager.RunningAppProcessInfo p : apps)
            if (p.uid == uid && out.stream().noneMatch(x -> x.pid() == p.pid)) out.add(new PocketopQuit.Proc(p.pid, p.uid, p.processName, false));
        return out;
    }

    /** {@code /proc} 의 프로세스들 (Pocketop 은 같은 uid 의 것만 읽힌다). 사이에 끝난 것은 건너뛴다. 폴더 이름은 숫자(pid)뿐이다 */
    private static List<PocketopQuit.Proc> scan() {
        List<PocketopQuit.Proc> out = new ArrayList<>();
        String[] names = new File("/proc").list();
        if (names == null) return out;
        for (String n : names) {
            int pid;
            try { pid = Integer.parseInt(n); } catch (NumberFormatException e) { continue; }
            try {
                String status = new String(Files.readAllBytes(new File("/proc/" + pid + "/status").toPath()), StandardCharsets.UTF_8);
                byte[] cmd = Files.readAllBytes(new File("/proc/" + pid + "/cmdline").toPath());
                int end = 0;
                while (end < cmd.length && cmd[end] != 0) end++;
                out.add(new PocketopQuit.Proc(pid, PocketopQuit.uid(status), new String(cmd, 0, end, StandardCharsets.UTF_8), PocketopQuit.deaf(status)));
            } catch (IOException | SecurityException e) {
                // 그새 끝났거나 남의 프로세스다
            }
        }
        return out;
    }

    /** 메인 스레드에서 돌리고 결과를 기다린다 (길어야 {@value #MAIN_MS}ms) */
    private <T> T onMain(Callable<T> c) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<T> value = new AtomicReference<>();
        AtomicReference<Exception> failed = new AtomicReference<>();
        main.post(() -> {
            try { value.set(c.call()); } catch (Exception e) { failed.set(e); } finally { done.countDown(); }
        });
        if (!done.await(MAIN_MS, TimeUnit.MILLISECONDS)) throw new java.util.concurrent.TimeoutException("메인 스레드가 " + MAIN_MS + "ms 안에 답하지 않음");
        if (failed.get() != null) throw failed.get();
        return value.get();
    }
}
