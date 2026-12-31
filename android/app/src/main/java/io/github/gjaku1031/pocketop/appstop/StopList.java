package io.github.gjaku1031.pocketop.appstop;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.IOException;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 끌 앱과 남길 앱. 이름을 박아 두지 않고 폰에 묻는다. 지키려고 묻는 것이 하나라도 답하지 않으면 던진다: 무엇을 남길지 모르는 채 끄지 않는다.
 * 끄는 것은 사람이 깐 앱과, 아이콘이 있는 기본 앱이다. 아이콘 없는 시스템 앱은 무엇인지 모르므로 두고 {@link #keep} 에도 넣지 않는다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 *
 * @param stop 끌 앱 → uid
 * @param keep 끌 수 있었지만 남기는 앱 → 까닭
 */
@NotShown("셸 프로세스가 앱에 넘기는 낱말")
public record StopList(Map<String, Integer> stop, Map<String, Why> keep) {
    /** 셸 프로그램을 돌리는 길 */
    interface Shell {
        /**
         * 끝까지 돌린다.
         *
         * @param argv {@code /system/bin} 아래의 이름과 인자
         * @return 출력
         * @throws IOException 띄우지 못했거나 0 이 아닌 값으로 끝났다
         */
        String run(String... argv) throws IOException;
    }

    /** 남기는 까닭 */
    public enum Why {
        /** 우리 앱 */
        OWN,
        /** 안드로이드가 맡긴 역할: 전화, 문자, 홈 */
        ROLE,
        /** 쓰는 키보드 */
        KEYBOARD,
        /** 시계, 다음 알람을 울릴 앱 */
        ALARM,
        /** VPN 을 만드는 앱 */
        VPN,
        /** 접근성, 자동 입력, 기기 관리 */
        CONTROL,
        /** 재난 문자, 설정 */
        SYSTEM,
        /** 끌 수 없는 앱과 uid 를 함께 쓴다 */
        SHARED,
        /** 사람이나 앱이 남기라고 했다 */
        ASKED
    }

    /** 사람의 앱은 여기서 시작한다. 그 아래는 안드로이드의 것이다 */
    private static final int FIRST_APP = 10_000, LAST_APP = 19_999;
    /** 맡은 앱을 알 수 없으면 끄기를 시작하지 않는 역할과, 그 폰에 없을 수 있는 역할 */
    private static final List<String> ROLES = List.of("DIALER", "SMS", "HOME");
    private static final List<String> MORE_ROLES = List.of("EMERGENCY", "CALL_SCREENING", "CALL_REDIRECTION", "ASSISTANT", "WALLET");
    /** 안드로이드 15·16 은 {@code types=0x00000020}, 14 는 {@code types=00000020}, 13 은 이 말이 없다 */
    private static final Pattern TYPES = Pattern.compile("\\btypes=(?:0x)?([0-9A-Fa-f]+)");
    private static final Pattern PACKAGE = Pattern.compile("^package:(\\S+) uid:(\\d+)"), COMPONENT = Pattern.compile("([A-Za-z0-9_.]+)/[A-Za-z0-9_.$]+");
    private static final Pattern ADMIN = Pattern.compile("^\\s+([A-Za-z0-9_.]+)/[A-Za-z0-9_.$]+:\\s*$|ComponentInfo\\{([A-Za-z0-9_.]+)/");
    private static final Pattern ALARM = Pattern.compile("Alarm\\{\\S+ type \\d+ .*?([A-Za-z0-9_.]+)\\}"), RINGS = Pattern.compile("triggerTime=(.+)");

    /** 카메라·마이크·화면 녹화·통화를 하는 포그라운드 서비스의 종류 ({@code ServiceInfo.FOREGROUND_SERVICE_TYPE_*}) */
    private static final long BUSY_TYPES = 0x04 | 0x20 | 0x40 | 0x80;

    /**
     * 폰에 물어 정한다.
     *
     * @param sh    셸
     * @param own   우리 앱의 패키지
     * @param family 우리 앱의 모든 판이 함께 쓰는 이름의 앞부분
     * @param asked 남기라고 한 앱들
     * @return 정한 것
     * @throws IOException 묻지 못한 것이 있다
     */
    static StopList read(Shell sh, String own, String family, Collection<String> asked) throws IOException {
        Map<String, Integer> all = packages(sh.run("cmd", "package", "list", "packages", "-U", "--user", "0"));
        Set<String> byHand = packages(sh.run("cmd", "package", "list", "packages", "-3", "-U", "--user", "0")).keySet();
        Set<String> icons = query(sh, "query-activities", "android.intent.action.MAIN", "android.intent.category.LAUNCHER");
        if (all.isEmpty() || icons.isEmpty()) throw new IOException("the phone listed no apps");

        Map<String, Why> safe = new TreeMap<>();
        for (String p : all.keySet()) if (p.equals(own) || p.equals(family) || p.startsWith(family + ".")) safe.put(p, Why.OWN);
        for (String role : ROLES) {
            Set<String> held = holders(sh, role);
            held.retainAll(all.keySet());
            if (held.isEmpty()) throw new IOException("no app holds the role " + role);
            for (String p : held) safe.putIfAbsent(p, Why.ROLE);
        }
        for (String role : MORE_ROLES) {
            try {
                for (String p : holders(sh, role)) safe.putIfAbsent(p, Why.ROLE);
            } catch (IOException e) {
                // 이 폰에 없는 역할이다
            }
        }
        for (String p : query(sh, "query-activities", "android.intent.action.MAIN", "android.intent.category.HOME")) safe.putIfAbsent(p, Why.ROLE);
        Set<String> keyboard = components(secure(sh, "default_input_method"));
        if (keyboard.isEmpty()) throw new IOException("the keyboard in use is unknown");
        keyboard.addAll(components(secure(sh, "enabled_input_methods")));
        for (String p : keyboard) safe.putIfAbsent(p, Why.KEYBOARD);
        for (String p : query(sh, "query-activities", "android.intent.action.SET_ALARM", null)) safe.putIfAbsent(p, Why.ALARM);
        String next = nextAlarm(sh.run("dumpsys", "alarm"));
        if (next != null) safe.putIfAbsent(next, Why.ALARM);
        for (String p : query(sh, "query-services", "android.net.VpnService", null)) safe.putIfAbsent(p, Why.VPN);
        for (String s : List.of("enabled_accessibility_services", "autofill_service", "credential_service", "credential_service_primary"))
            for (String p : components(secure(sh, s))) safe.putIfAbsent(p, Why.CONTROL);
        for (String p : admins(sh.run("dumpsys", "device_policy"))) safe.putIfAbsent(p, Why.CONTROL);
        for (String p : query(sh, "query-activities", "android.settings.SETTINGS", null)) safe.putIfAbsent(p, Why.SYSTEM);
        for (String p : query(sh, "query-receivers", "android.provider.action.SMS_EMERGENCY_CB_RECEIVED", null)) safe.putIfAbsent(p, Why.SYSTEM);
        for (String p : asked) safe.putIfAbsent(p, Why.ASKED);

        Set<Integer> held = new HashSet<>();
        all.forEach((p, uid) -> { if (safe.containsKey(p) || !byHand.contains(p) && !icons.contains(p)) held.add(uid); });
        Map<String, Integer> stop = new TreeMap<>();
        Map<String, Why> keep = new TreeMap<>();
        all.forEach((p, uid) -> {
            if (!byHand.contains(p) && !icons.contains(p) || uid < FIRST_APP || uid > LAST_APP) return;
            Why w = safe.get(p);
            if (w == null && held.contains(uid)) w = Why.SHARED;
            if (w == null) stop.put(p, uid);
            else keep.put(p, w);
        });
        return new StopList(stop, keep);
    }

    private static Set<String> holders(Shell sh, String role) throws IOException {
        Set<String> out = new HashSet<>();
        for (String p : sh.run("cmd", "role", "get-role-holders", "--user", "0", "android.app.role." + role).trim().split("[;\\s]+")) if (!p.isEmpty()) out.add(p);
        return out;
    }

    private static String secure(Shell sh, String name) throws IOException { return sh.run("settings", "--user", "0", "get", "secure", name); }

    private static Set<String> query(Shell sh, String what, String action, String category) throws IOException {
        String out = category == null ? sh.run("cmd", "package", what, "--brief", "--components", "--user", "0", "-a", action)
                : sh.run("cmd", "package", what, "--brief", "--components", "--user", "0", "-a", action, "-c", category);
        return components(out);
    }

    /** {@code package:com.example uid:10123} 줄들 */
    static Map<String, Integer> packages(String out) {
        Map<String, Integer> all = new TreeMap<>();
        for (String l : out.split("\n")) {
            Matcher m = PACKAGE.matcher(l.trim());
            if (m.find()) all.put(m.group(1), Integer.parseInt(m.group(2)));
        }
        return all;
    }

    /** 글 안의 {@code 패키지/클래스} 에서 패키지만 */
    static Set<String> components(String out) {
        Set<String> all = new HashSet<>();
        for (Matcher m = COMPONENT.matcher(out); m.find(); ) all.add(m.group(1));
        return all;
    }

    /** {@code dumpsys device_policy} 의 켜진 기기 관리 앱과 기기·프로필의 주인 */
    static Set<String> admins(String dump) {
        Set<String> all = new HashSet<>();
        for (String l : dump.split("\n")) for (Matcher m = ADMIN.matcher(l); m.find(); ) all.add(m.group(1) != null ? m.group(1) : m.group(2));
        return all;
    }

    /** {@code dumpsys alarm} 에서 가장 먼저 울릴 알람 시계의 주인. 시각은 글로 견준다 (연-월-일 차례라 그대로 앞뒤다). 없으면 null */
    static String nextAlarm(String dump) {
        String owner = null, first = null, at = null;
        boolean clock = false;
        for (String l : dump.split("\n")) {
            Matcher a = ALARM.matcher(l);
            if (a.find()) {
                owner = a.group(1);
                clock = false;
            } else if (l.trim().equals("Alarm clock:")) clock = true;
            else if (clock) {
                Matcher t = RINGS.matcher(l);
                if (!t.find()) continue;
                if (at == null || t.group(1).compareTo(at) < 0) {
                    at = t.group(1);
                    first = owner;
                }
                clock = false;
            }
        }
        return first;
    }

    /**
     * 지금 통화하거나 마이크·카메라·화면 녹화를 쓰는 앱.
     *
     * @param sh 셸
     * @return 패키지들
     * @throws IOException 묻지 못했다
     */
    static Set<String> busy(Shell sh) throws IOException {
        Set<String> all = recording(sh.run("dumpsys", "appops", "--op", "RECORD_AUDIO"));
        all.addAll(recording(sh.run("dumpsys", "appops", "--op", "CAMERA")));
        all.addAll(busyServices(sh.run("dumpsys", "activity", "services")));
        return all;
    }

    static Set<String> recording(String dump) {
        Set<String> all = new HashSet<>();
        String p = null;
        for (String l : dump.split("\n")) {
            String t = l.trim();
            if (t.startsWith("Package ") && t.endsWith(":")) p = t.substring(8, t.length() - 1);
            else if (t.startsWith("Uid ")) p = null;
            else if (p != null && t.contains("Running start at:")) all.add(p);
        }
        return all;
    }

    static Set<String> busyServices(String dump) {
        Set<String> all = new HashSet<>();
        String p = null;
        for (String l : dump.split("\n")) {
            String t = l.trim();
            if (t.startsWith("* ServiceRecord{")) p = null;
            else if (t.startsWith("packageName=")) p = t.substring(12);
            else if (p != null && t.startsWith("isForeground=true")) {
                Matcher m = TYPES.matcher(t);
                // 종류를 모르면 쓰는 중으로 본다: 녹화하던 파일을 잃는 것보다 하나 덜 끄는 것이 낫다
                if (!m.find() || (Long.parseLong(m.group(1), 16) & BUSY_TYPES) != 0) all.add(p);
            }
        }
        return all;
    }
}
