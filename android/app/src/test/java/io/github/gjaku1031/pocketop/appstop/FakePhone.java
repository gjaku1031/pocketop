package io.github.gjaku1031.pocketop.appstop;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** 셸 명령에 폰처럼 답하는 가짜. 지어낸 앱들이다 */
class FakePhone implements StopDesk.Port {
    static final String OWN = "io.github.gjaku1031.pocketop.avf", FAMILY = "io.github.gjaku1031.pocketop";
    final Map<String, Integer> packages = new TreeMap<>();
    final Set<String> byHand = new TreeSet<>(), icons = new TreeSet<>();
    /** 명령의 앞부분 → 답 */
    final Map<String, String> answers = new HashMap<>();
    /** 이 앞부분의 명령은 실패한다 */
    final Set<String> fails = new HashSet<>();
    final Map<String, Integer> running = new HashMap<>();
    /** 꺼도 바로 다시 뜨는 앱. 막으면 뜨지 않는 것과, 막아도 뜨는 것 */
    final Set<String> stubborn = new HashSet<>(), immortal = new HashSet<>();
    final Map<String, String> ops = new HashMap<>();
    final List<String> ran = new ArrayList<>();
    Set<String> disk = new TreeSet<>();
    boolean diskBroken, app = true, wrote;
    long now;

    FakePhone() {
        add("com.example.chat", 10101, true, true);
        add("com.example.game", 10102, true, true);
        add("com.example.store", 10103, false, true);
        add("com.example.sys.hidden", 10104, false, false);
        add(OWN, 10105, true, true);
        add("com.example.dialer", 10106, false, true);
        add("com.example.sms", 10107, false, true);
        add("com.example.home", 10108, false, true);
        add("com.example.keys", 10109, true, true);
        add("com.example.clock", 10110, false, true);
        add("com.example.vpn", 10111, true, true);
        add("com.example.reader", 10112, true, true);
        add("com.example.admin", 10113, true, true);
        add("com.example.settings", 1000, false, true);
        add("com.example.alarmer", 10114, true, true);
        answers.put("cmd role get-role-holders --user 0 android.app.role.DIALER", "com.example.dialer\n");
        answers.put("cmd role get-role-holders --user 0 android.app.role.SMS", "com.example.sms\n");
        answers.put("cmd role get-role-holders --user 0 android.app.role.HOME", "com.example.home\n");
        answers.put("settings --user 0 get secure default_input_method", "com.example.keys/.Ime\n");
        answers.put("settings --user 0 get secure enabled_accessibility_services", "com.example.reader/com.example.reader.Svc\n");
        answers.put("cmd package query-activities --brief --components --user 0 -a android.intent.action.SET_ALARM", "com.example.clock/.Set\n");
        answers.put("cmd package query-services --brief --components --user 0 -a android.net.VpnService", "com.example.vpn/.Vpn\n");
        answers.put("dumpsys device_policy", "Enabled Device Admins (User 0, provisioningState: 0):\n  com.example.admin/com.example.admin.Receiver:\n    uid=10113\n");
        answers.put("dumpsys alarm", "  RTC_WAKEUP #1: Alarm{abc type 0 origWhen 5 whenElapsed 5 com.example.alarmer}\n    tag=x\n    Alarm clock:\n      triggerTime=2026-12-31 07:00:00.000\n"
                + "  RTC_WAKEUP #2: Alarm{abd type 0 origWhen 9 whenElapsed 9 com.example.chat}\n    Alarm clock:\n      triggerTime=2026-12-31 09:00:00.000\n");
        answers.put("cmd activity help", "  stop-app [--user <USER_ID> | all | current] <PACKAGE>\n");
    }

    final void add(String p, int uid, boolean hand, boolean icon) {
        packages.put(p, uid);
        if (hand) byHand.add(p);
        if (icon) icons.add(p);
    }

    @Override public synchronized String run(String... argv) throws IOException {
        String c = String.join(" ", argv);
        ran.add(c);
        for (String f : fails) if (c.startsWith(f)) throw new IOException(f);
        if (c.startsWith("cmd package list packages")) {
            StringBuilder b = new StringBuilder();
            packages.forEach((p, uid) -> { if (!c.contains("-3") || byHand.contains(p)) b.append("package:").append(p).append(" uid:").append(uid).append('\n'); });
            return b.toString();
        }
        if (c.contains("category.LAUNCHER")) return String.join("/.Main\n", icons) + "/.Main\n";
        if (c.startsWith("cmd activity stop-app")) {
            String p = argv[5];
            boolean back = immortal.contains(p) || stubborn.contains(p) && !"ignore".equals(ops.get(p));
            if (!back) running.remove(p);
            return "";
        }
        if (c.startsWith("cmd appops get")) return "RUN_ANY_IN_BACKGROUND: " + ops.getOrDefault(argv[5], "allow") + "\n";
        if (c.startsWith("cmd appops set")) {
            ops.put(argv[5], argv[7]);
            return "";
        }
        return answers.getOrDefault(c, "");
    }

    @Override public synchronized List<StopDesk.Proc> processes() {
        List<StopDesk.Proc> all = new ArrayList<>();
        running.forEach((p, adj) -> all.add(new StopDesk.Proc(packages.get(p), adj)));
        return all;
    }

    @Override public synchronized boolean appRuns() { return app; }
    @Override public synchronized Set<String> recorded() { return new TreeSet<>(disk); }

    @Override public synchronized boolean hasRecord() { return wrote || !disk.isEmpty(); }

    @Override public synchronized void keepRecord(Set<String> apps) throws IOException {
        if (diskBroken) throw new IOException("disk");
        ran.add("record " + String.join(",", apps));
        disk = new TreeSet<>(apps);
        wrote = true;
    }

    @Override public long availableMb() { return 4000; }
    /** 볼 때마다 한 바퀴의 틈보다 많이 지난다 */
    @Override public synchronized long now() { return now += 3_000; }
    @Override public void sleep(long ms) { }
    @Override public void log(String line, Throwable e) { }

    synchronized long count(String prefix) { return ran.stream().filter(c -> c.startsWith(prefix)).count(); }
}
