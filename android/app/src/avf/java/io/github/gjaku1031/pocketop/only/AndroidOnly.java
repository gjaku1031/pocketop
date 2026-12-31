package io.github.gjaku1031.pocketop.only;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup;
import io.github.gjaku1031.pocketop.monitorapp.MonitorApps;
import io.github.gjaku1031.pocketop.pacesetter.Monitor;
import io.github.gjaku1031.pocketop.pacesetter.MonitorFeed;
import io.github.gjaku1031.pocketop.session.Session;
import io.github.gjaku1031.pocketop.shellworker.ShellWorker;
import io.github.gjaku1031.pocketop.shellworker.WorkerDoor;
import io.github.gjaku1031.pocketop.shellworker.WorkerRequest;
import io.github.gjaku1031.pocketop.shellworker.WorkerVerb;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.vm.VmClient;
import io.github.gjaku1031.pocketop.vm.VmFacts;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

/** {@link OnlyMode} 를 이 폰의 모니터, 가상 머신, 일꾼 상주에 잇는다 */
final class AndroidOnly implements OnlyPort, OnlyMode.Port, OnlyMode.Store {
    private static final String TAG = "PocketopOnly", PREFS = "pocketop-only", ON = "on", OWED = "owed", KEEP = "keep", SQUEEZED = "squeezed";
    private static final String CHANNEL = "desktop-only";
    private static final int NOTICE = 0x0A11;
    /** 상주를 내리기 전에 되돌리기를 기다리는 한도 */
    private static final long LAST_MS = 20_000;

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final OnlyMode mode = new OnlyMode(this, this);
    private final List<Runnable> observers = new CopyOnWriteArrayList<>();
    private Handler worker;
    private boolean started;
    /** 모드를 켠 뒤에만 묶는다: 묶으면 {@code :vm} 프로세스가 뜬다. 메인 스레드에서만 */
    private VmClient vm;
    /** 데스크탑을 붙잡은 곳. 메인 스레드에서만 */
    private MonitorApps heldOn;

    AndroidOnly(Context app) { this.app = app; }

    private SharedPreferences prefs() { return app.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    /** 모드의 일은 모두 여기서 */
    private synchronized Handler worker() {
        if (worker == null) {
            HandlerThread t = new HandlerThread("pocketop-only");
            t.start();
            worker = new Handler(t.getLooper());
        }
        return worker;
    }

    @Override public void start() {
        if (started) return;   // 서비스만 다시 떴다
        started = true;
        Monitor m = MonitorFeed.of(app).monitor();
        boolean[] was = {false};
        Runnable seen = () -> {
            boolean now = m.connected();
            if (now == was[0]) return;
            was[0] = now;
            if (now) grab();
            worker().post(() -> mode.monitor(now));
        };
        m.listen(seen);
        seen.run();
        ShellWorker s = ShellWorker.of(app);
        s.addObserver(() -> { if (s.alive()) worker().post(mode::shell); });
        s.beforeQuit(this::shellEnds);
        Session.whenMade(made -> made.apps().beforeDesktop(() -> {
            if (UbuntuSetup.get(app).beforeDesktop()) return true;
            boolean mine = grab();
            worker().post(mode::reopened);
            return mine;
        }));
        if (on()) watchVm();
        worker().post(mode::settings);
    }

    /** 켜 둔 모드가 끄기 시작하기 전에 데스크탑이 먼저 켜지지 않게 바로 붙잡는다. 끌 일이 없으면 모드가 곧 푼다 */
    private boolean grab() {
        if (!on() || vmLive) return false;
        worker().post(mode::grabbed);
        hold(true);
        return true;
    }

    private volatile boolean vmLive;

    private void watchVm() {
        if (vm != null) return;
        vm = new VmClient(app);
        vm.listen((now, why) -> {
            boolean live = now != VmClient.State.OFF && now != VmClient.State.DIED;
            vmLive = live;
            worker().post(() -> mode.vm(live));
        });
    }

    private void shellEnds() {
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        worker().post(() -> {
            mode.shellEnds();
            done.countDown();
        });
        try {
            if (!done.await(LAST_MS, java.util.concurrent.TimeUnit.MILLISECONDS)) Log.w(TAG, "상주를 내리기 전에 다 되돌리지 못함: 상주가 끝나며 되돌린다");   // 앱의 표시는 남아 있다: remind 가 알린다
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override public void remind() { if (owed()) warn(squeezed()); }

    @Override public boolean giveBack(Runnable done) {
        if (!owed()) return false;
        worker().post(() -> {
            mode.shellEnds();
            done.run();
        });
        return true;
    }

    // ================= OnlyMode.Store =================
    @Override public boolean on() { return prefs().getBoolean(ON, false); }
    @Override public boolean owed() { return prefs().getBoolean(OWED, false); }
    @android.annotation.SuppressLint("ApplySharedPref")   // 앱이 죽어도 되돌릴 것이 남아야 한다
    @Override public void owed(boolean owed) { if (owed != owed()) prefs().edit().putBoolean(OWED, owed).commit(); }
    @Override public Set<String> squeezed() { return new TreeSet<>(prefs().getStringSet(SQUEEZED, Set.of())); }
    @android.annotation.SuppressLint("ApplySharedPref")   // 앱이 죽어도 되돌릴 것이 남아야 한다
    @Override public void squeezed(Set<String> apps) { prefs().edit().putStringSet(SQUEEZED, new HashSet<>(apps)).commit(); }

    private Set<String> chosen() { return new TreeSet<>(prefs().getStringSet(KEEP, Set.of())); }

    // ================= OnlyMode.Port =================
    @Override public long now() { return SystemClock.elapsedRealtime(); }
    @Override public void later(long ms, Runnable r) { worker().postDelayed(r, ms); }

    @Override public OnlyMode.Said ask(WorkerVerb verb, Collection<String> names) {
        ShellWorker s = ShellWorker.of(app);
        WorkerRequest r = names.isEmpty() ? WorkerRequest.of(verb) : WorkerRequest.named(verb, names);
        // 되돌리기는 무선 디버깅을 쓰지 않기로 한 뒤에도 한다
        WorkerDoor.Reply a = verb == WorkerVerb.APPS_RESTORE ? s.callToRelease(r) : s.call(r);
        return new OnlyMode.Said(a.reached(), a.ok(), a.out());
    }

    @Override public Set<String> keep() {
        Set<String> all = chosen();
        PackageManager pm = app.getPackageManager();
        for (ApplicationInfo a : pm.getInstalledApplications(0)) {
            if (all.size() >= WorkerRequest.MAX_NAMES) break;
            if (AuthApps.is(a.packageName, label(a))) all.add(a.packageName);
        }
        return all;
    }

    @Override public void hold(boolean on) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(() -> hold(on));
            return;
        }
        Session s = Session.ifMade();
        if (on && s != null) {
            heldOn = s.apps();
            heldOn.hold(R.string.only_holding, null);
        } else if (!on && heldOn != null) {
            heldOn.release(R.string.only_holding);
            heldOn = null;
        }
    }

    @Override public void cleared(boolean yes) { VmFacts.cleared(app, yes); }

    @Override public void warn(Set<String> stuck) {
        NotificationManager nm = app.getSystemService(NotificationManager.class);
        if (stuck.isEmpty()) {
            nm.cancel(NOTICE);
            return;
        }
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, Texts.get(R.string.only_title), NotificationManager.IMPORTANCE_DEFAULT));
        String text = Texts.get(R.string.only_stuck_notice, names(stuck));
        // Pocketop 이 뜨면 셸에 붙는 대로 이어서 되돌린다
        android.app.PendingIntent open = android.app.PendingIntent.getActivity(app, NOTICE, app.getPackageManager().getLaunchIntentForPackage(app.getPackageName()),
                android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(NOTICE, new Notification.Builder(app, CHANNEL).setContentIntent(open).setSmallIcon(android.R.drawable.stat_notify_error).setContentTitle(Texts.get(R.string.only_stuck_title))
                .setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).setOnlyAlertOnce(true).build());
    }

    @Override public void changed() { main.post(() -> { for (Runnable r : observers) r.run(); }); }

    @Override public void log(String line) { Log.i(TAG, line); }

    // ================= 화면과 명령 =================
    @Override public void addObserver(Runnable r) { observers.add(r); }
    @Override public void removeObserver(Runnable r) { observers.remove(r); }

    @Override public Look look() {
        OnlyMode.View v = mode.view();
        boolean on = on();
        String sub = !v.stuck().isEmpty() ? Texts.get(R.string.only_stuck, v.stuck().size())
                : !on ? null
                : v.problem() != null ? why(v.problem())
                : v.phase() == OnlyMode.Phase.SWEEPING ? Texts.get(R.string.only_holding)
                : v.phase() == OnlyMode.Phase.ON ? Texts.get(R.string.only_active) : Texts.get(R.string.only_waiting);
        return new Look(on, sub);
    }

    private static String why(OnlyMode.Problem p) {
        return Texts.get(switch (p) {
            case UNSUPPORTED -> R.string.only_why_android;
            case SHELL -> R.string.only_why_shell;
            case PHONE -> R.string.only_why_phone;
        });
    }

    @Override public String status() {
        OnlyMode.View v = mode.view();
        Look l = look();
        StringBuilder b = new StringBuilder(Texts.get(l.on() ? R.string.only_is_on : R.string.only_is_off));
        if (l.sub() != null) b.append('\n').append(l.sub());
        if (v.phase() != OnlyMode.Phase.OFF) {
            b.append('\n').append(Texts.get(R.string.only_stops, v.stops())).append('\n').append(Texts.get(R.string.only_memory, v.before(), v.now()));
            line(b, R.string.only_squeezed, v.squeezed());
            line(b, R.string.only_left, v.left());
            line(b, R.string.only_busy, v.busy());
        }
        line(b, R.string.only_stuck_apps, v.stuck());
        line(b, R.string.only_kept, chosen());
        return b.toString();
    }

    private void line(StringBuilder b, int text, Set<String> apps) { if (!apps.isEmpty()) b.append('\n').append(Texts.get(text, names(apps))); }

    private String names(Set<String> apps) { return apps.stream().map(p -> label(p) + " (" + p + ")").collect(Collectors.joining(", ")); }

    private String label(ApplicationInfo a) { return String.valueOf(app.getPackageManager().getApplicationLabel(a)); }

    private String label(String pkg) {
        try {
            return label(app.getPackageManager().getApplicationInfo(pkg, 0));
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    @Override public Plan plan() throws IOException {
        Set<String> chosen = chosen();
        OnlyMode.Said s = ask(WorkerVerb.APPS_LIST, keep());
        if (!s.ok()) {
            OnlyMode.Problem p = !s.reached() ? OnlyMode.Problem.SHELL : s.out().trim().equals("unsupported") ? OnlyMode.Problem.UNSUPPORTED : OnlyMode.Problem.PHONE;
            throw new ShownFailure(() -> why(p));
        }
        List<App> apps = new ArrayList<>();
        for (String l : s.out().split("\n")) {
            String[] w = l.trim().split(" ");
            if (w.length == 2 && w[0].equals("stop")) apps.add(new App(w[1], label(w[1]), Fate.STOP, null));
            else if (w.length == 2 && w[0].equals("busy")) apps.add(new App(w[1], label(w[1]), Fate.BUSY, null));
            else if (w.length == 3 && w[0].equals("keep"))
                apps.add(new App(w[2], label(w[2]), w[1].equals("asked") && chosen.contains(w[2]) ? Fate.CHOSEN : Fate.KEEP, kept(w[1], chosen.contains(w[2]))));
        }
        apps.sort(java.util.Comparator.comparing(App::label, String.CASE_INSENSITIVE_ORDER));
        int limit = VmFacts.limitMb();
        String memory = limit > VmFacts.USUAL_MB ? Texts.get(R.string.only_memory_grows, limit) : Texts.get(R.string.only_memory_same);
        return new Plan(Texts.get(R.string.only_notice) + "\n\n" + memory, apps);
    }

    private static String kept(String why, boolean chosen) {
        return Texts.get(switch (why) {
            case "own" -> R.string.only_keep_own;
            case "role" -> R.string.only_keep_role;
            case "keyboard" -> R.string.only_keep_keyboard;
            case "alarm" -> R.string.only_keep_alarm;
            case "vpn" -> R.string.only_keep_vpn;
            case "control" -> R.string.only_keep_control;
            case "asked" -> chosen ? R.string.only_keep_chosen : R.string.only_keep_auth;
            default -> R.string.only_keep_system;
        });
    }

    @Override public void turn(boolean on) throws IOException {
        if (on) plan();   // 되지 않는 폰에서 켜진 것처럼 두지 않는다
        prefs().edit().putBoolean(ON, on).apply();
        if (on) main.post(this::watchVm);
        worker().post(mode::settings);
        changed();
    }

    @Override public void keep(String pkg, boolean keep) throws IOException {
        Set<String> all = chosen();
        if (keep) {
            if (!WorkerRequest.name(pkg) || !installed(pkg)) throw new ShownFailure(() -> Texts.get(R.string.only_no_app, pkg));
            if (all.size() >= WorkerRequest.MAX_NAMES / 2) throw new ShownFailure(() -> Texts.get(R.string.only_keep_full));
            all.add(pkg);
        } else if (!all.remove(pkg)) throw new ShownFailure(() -> Texts.get(R.string.only_not_kept, pkg));
        prefs().edit().putStringSet(KEEP, all).apply();
        worker().post(mode::settings);
        changed();
    }

    private boolean installed(String pkg) {
        try {
            app.getPackageManager().getApplicationInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }
}
