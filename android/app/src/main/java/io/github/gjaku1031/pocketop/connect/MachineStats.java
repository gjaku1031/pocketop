package io.github.gjaku1031.pocketop.connect;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 머신 한 번 들여다본 값 (#372): 게스트 ssh 로 머신에서 돌린 {@code guest/assets/linux/pocketop-machine-probe} 의 출력을 읽는다.
 * 출력은 "@이름" 줄로 나뉜 칸이고 @t0·@t1 아래에 /proc/stat·/proc/net/dev·/proc/uptime 이 한 번씩 있어, 그 사이(0.5초)로 CPU 사용률과
 * 망 속도를 잰다. 칸이 없거나 깨졌으면 그 값만 모름(NaN·-1·빈 글)이다. 안드로이드 API 를 쓰지 않는다 (MachineStatsTest).
 */
public final class MachineStats {
    /** 폰과 머신 사이 Tailscale 길 (머신의 {@code tailscale status} 에서 폰 줄) */
    public enum Path {
        UNKNOWN(0), DIRECT(R.string.path_direct), RELAY(R.string.path_relay);
        private final int text;
        Path(int text) { this.text = text; }
        public String text() { return text == 0 ? "" : Texts.get(text); }
    }

    /** 전체 CPU 사용률 0..1 (모르면 NaN) */
    public final double cpu;
    /** 코어마다 사용률 0..1 (cpu0, cpu1 … 차례, 모르면 빈 배열) */
    public final double[] cores;
    /** 메모리·스왑 (kB, 모르면 -1). 쓰는 메모리 = 전체 - MemAvailable */
    public final long memTotalKb, memAvailKb, swapTotalKb, swapFreeKb;
    /** load 1·5·15분 (모르면 NaN) */
    public final double load1, load5, load15;
    /** 켜진 지 (초, 모르면 NaN) */
    public final double uptimeSec;
    /** / 디스크 (kB, 모르면 -1) */
    public final long diskTotalKb, diskUsedKb;
    /** 망 받기·보내기 (바이트/초, lo 뺀 모든 인터페이스 합, 모르면 NaN) */
    public final double rxBps, txBps;
    /** OS 이름 ("Ubuntu 24.04.1 LTS", 모르면 빈 글) */
    public final String os;
    /** 도는 herdr 세션 수 (herdr 가 없으면 -1) */
    public final int herdrSessions;
    /** 머신의 Tailscale 이름·IP (tailscale 이 없으면 빈 글) */
    public final String tsName, tsIp;
    public final Path tsPath;

    private MachineStats(Builder b) {
        cpu = b.cpu; cores = b.cores;
        memTotalKb = b.memTotal; memAvailKb = b.memAvail; swapTotalKb = b.swapTotal; swapFreeKb = b.swapFree;
        load1 = b.load[0]; load5 = b.load[1]; load15 = b.load[2];
        uptimeSec = b.uptime;
        diskTotalKb = b.diskTotal; diskUsedKb = b.diskUsed;
        rxBps = b.rx; txBps = b.tx;
        os = b.os; herdrSessions = b.herdr;
        tsName = b.tsName; tsIp = b.tsIp; tsPath = b.tsPath;
    }

    /** 쓰는 메모리 비율 0..1 (모르면 NaN) */
    public double memFrac() { return frac(memTotalKb - memAvailKb, memTotalKb, memAvailKb >= 0); }
    /** 쓰는 스왑 비율 (스왑이 없으면 NaN) */
    public double swapFrac() { return frac(swapTotalKb - swapFreeKb, swapTotalKb, swapFreeKb >= 0); }
    /** / 디스크 쓴 비율 */
    public double diskFrac() { return frac(diskUsedKb, diskTotalKb, diskUsedKb >= 0); }

    private static double frac(long used, long total, boolean known) {
        if (!known || total <= 0) return Double.NaN;
        return Math.max(0, Math.min(1, used / (double) total));
    }

    private static final class Builder {
        double cpu = Double.NaN;
        double[] cores = new double[0];
        long memTotal = -1, memAvail = -1, swapTotal = -1, swapFree = -1, diskTotal = -1, diskUsed = -1;
        double[] load = {Double.NaN, Double.NaN, Double.NaN};
        double uptime = Double.NaN, rx = Double.NaN, tx = Double.NaN;
        String os = "", tsName = "", tsIp = "";
        int herdr = -1;
        Path tsPath = Path.UNKNOWN;
    }

    /** probe 출력 → 값. null·빈 글이면 모두 모름 */
    public static MachineStats parse(String out) {
        Map<String, List<String>> sec = sections(out == null ? "" : out);
        Builder b = new Builder();
        // CPU: 두 번의 /proc/stat 차이
        Map<String, long[]> s0 = cpuLines(sec.get("t0/stat")), s1 = cpuLines(sec.get("t1/stat"));
        b.cpu = busy(s0.get("cpu"), s1.get("cpu"));
        List<Double> cores = new ArrayList<>();
        for (int i = 0; s1.containsKey("cpu" + i); i++) cores.add(busy(s0.get("cpu" + i), s1.get("cpu" + i)));
        b.cores = new double[cores.size()];
        for (int i = 0; i < cores.size(); i++) b.cores[i] = cores.get(i);
        // 망: 두 번의 바이트 합 차이를 그 사이 uptime 으로 나눈다
        double up0 = firstNumber(sec.get("t0/uptime")), up1 = firstNumber(sec.get("t1/uptime"));
        b.uptime = up1;
        long[] n0 = netBytes(sec.get("t0/net")), n1 = netBytes(sec.get("t1/net"));
        double dt = up1 - up0;
        if (n0 != null && n1 != null && dt > 0) {
            b.rx = Math.max(0, n1[0] - n0[0]) / dt;
            b.tx = Math.max(0, n1[1] - n0[1]) / dt;
        }
        for (String l : lines(sec.get("mem"))) {
            String[] f = l.split("[:\\s]+");
            if (f.length < 2) continue;
            long v = parseLong(f[1]);
            switch (f[0]) {
                case "MemTotal": b.memTotal = v; break;
                case "MemAvailable": b.memAvail = v; break;
                case "SwapTotal": b.swapTotal = v; break;
                case "SwapFree": b.swapFree = v; break;
                default: break;
            }
        }
        List<String> load = lines(sec.get("load"));
        if (!load.isEmpty()) {
            String[] f = load.get(0).trim().split("\\s+");
            for (int i = 0; i < 3 && i < f.length; i++) b.load[i] = parseDouble(f[i]);
        }
        List<String> disk = lines(sec.get("disk"));
        if (!disk.isEmpty()) {
            // "Filesystem 1024-blocks Used Available Capacity Mounted" 의 값 줄. 장치 이름에 빈칸이 없다고 본다
            String[] f = disk.get(0).trim().split("\\s+");
            if (f.length >= 3) { b.diskTotal = parseLong(f[1]); b.diskUsed = parseLong(f[2]); }
        }
        List<String> os = lines(sec.get("os"));
        if (!os.isEmpty()) b.os = os.get(0).trim();
        List<String> herdr = lines(sec.get("herdr"));
        if (!herdr.isEmpty()) { long n = parseLong(herdr.get(0).trim()); b.herdr = n < 0 ? -1 : (int) n; }
        List<String> self = lines(sec.get("ts-self"));
        if (!self.isEmpty()) {
            String[] f = self.get(0).trim().split("\\s+");
            if (f.length >= 2 && isTailscaleIp(f[0])) { b.tsIp = f[0]; b.tsName = f[1]; }
        }
        List<String> peer = lines(sec.get("ts-peer"));
        if (!peer.isEmpty()) b.tsPath = path(peer.get(0));
        return new MachineStats(b);
    }

    /** tailscale status 의 한 줄에서 길: "active; direct 192.0.2.4:41641, tx …" · "active; relay \"tok\", …" */
    static Path path(String statusLine) {
        String l = statusLine == null ? "" : statusLine;
        if (l.contains("; direct ") || l.contains("; direct,")) return Path.DIRECT;
        if (l.contains("; relay ") || l.contains("; relay,")) return Path.RELAY;
        return Path.UNKNOWN;
    }

    /** Tailscale 이 주는 주소(100.64.0.0/10)인가 */
    public static boolean isTailscaleIp(String ip) {
        String[] p = ip == null ? new String[0] : ip.split("\\.");
        if (p.length != 4) return false;
        int[] n = new int[4];
        for (int i = 0; i < 4; i++) {
            if (p[i].isEmpty() || p[i].length() > 3 || !p[i].chars().allMatch(Character::isDigit)) return false;
            n[i] = Integer.parseInt(p[i]);
            if (n[i] > 255) return false;
        }
        return n[0] == 100 && n[1] >= 64 && n[1] <= 127;
    }

    // ---- 칸 나누기 ----

    /** "@t0" 아래의 "@stat" 은 "t0/stat", 그 밖은 "@이름" 그대로 */
    private static Map<String, List<String>> sections(String out) {
        Map<String, List<String>> m = new HashMap<>();
        String phase = null;
        List<String> cur = null;
        for (String l : out.split("\r?\n")) {
            if (l.startsWith("@")) {
                String name = l.substring(1).trim();
                if (name.equals("t0") || name.equals("t1")) { phase = name; cur = null; continue; }
                boolean inSnap = name.equals("stat") || name.equals("net") || name.equals("uptime");
                if (!inSnap) phase = null;
                String key = inSnap && phase != null ? phase + "/" + name : name;
                cur = new ArrayList<>();
                m.put(key, cur);
                continue;
            }
            if (cur != null && !l.trim().isEmpty()) cur.add(l);
        }
        return m;
    }

    private static List<String> lines(List<String> l) { return l == null ? new ArrayList<>() : l; }

    /** "cpu  1 2 3 4 …" 줄들 → 이름 → 값들 */
    private static Map<String, long[]> cpuLines(List<String> ls) {
        Map<String, long[]> m = new HashMap<>();
        for (String l : lines(ls)) {
            String[] f = l.trim().split("\\s+");
            if (f.length < 5 || !f[0].startsWith("cpu")) continue;
            long[] v = new long[f.length - 1];
            boolean ok = true;
            for (int i = 1; i < f.length; i++) { v[i - 1] = parseLong(f[i]); ok &= v[i - 1] >= 0; }
            if (ok) m.put(f[0], v);
        }
        return m;
    }

    /** 두 /proc/stat 줄 사이의 바쁜 비율: idle(4째)·iowait(5째) 말고 전부. guest 칸은 user 에 이미 들어 있어 뺀다 */
    private static double busy(long[] a, long[] b) {
        if (a == null || b == null) return Double.NaN;
        int n = Math.min(Math.min(a.length, b.length), 8);   // user nice system idle iowait irq softirq steal
        long total = 0, idle = 0;
        for (int i = 0; i < n; i++) {
            long d = b[i] - a[i];
            total += d;
            if (i == 3 || i == 4) idle += d;
        }
        if (total <= 0) return 0;
        return Math.max(0, Math.min(1, (total - idle) / (double) total));
    }

    /** /proc/net/dev → [받은 바이트 합, 보낸 바이트 합] (lo 빼고). 줄이 없으면 null */
    private static long[] netBytes(List<String> ls) {
        long rx = 0, tx = 0;
        boolean any = false;
        for (String l : lines(ls)) {
            int c = l.indexOf(':');
            if (c < 0) continue;
            String name = l.substring(0, c).trim();
            if (name.isEmpty() || name.contains("|") || name.equals("lo")) continue;
            String[] f = l.substring(c + 1).trim().split("\\s+");
            if (f.length < 9) continue;
            long r = parseLong(f[0]), t = parseLong(f[8]);
            if (r < 0 || t < 0) continue;
            rx += r; tx += t; any = true;
        }
        return any ? new long[]{rx, tx} : null;
    }

    private static double firstNumber(List<String> ls) {
        List<String> l = lines(ls);
        if (l.isEmpty()) return Double.NaN;
        return parseDouble(l.get(0).trim().split("\\s+")[0]);
    }

    private static long parseLong(String s) {
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return -1; }
    }

    private static double parseDouble(String s) {
        try { return Double.parseDouble(s); } catch (NumberFormatException e) { return Double.NaN; }
    }

    // ---- 글 ----

    /** kB → "512M" · "10.8G" · "1.9T" */
    public static String size(long kb) {
        if (kb < 0) return "—";
        double m = kb / 1024.0;
        if (m < 1000) return String.format(Locale.US, "%.0fM", m);
        double g = m / 1024;
        if (g < 1000) return String.format(Locale.US, g < 10 ? "%.1fG" : "%.0fG", g);
        return String.format(Locale.US, "%.1fT", g / 1024);
    }

    /** 바이트/초 → "0B/s" · "12K/s" · "1.2M/s" */
    public static String rate(double bps) {
        if (Double.isNaN(bps)) return "—";
        if (bps < 1000) return Math.round(bps) + "B/s";
        double k = bps / 1024;
        if (k < 1000) return String.format(Locale.US, "%.0fK/s", k);
        double m = k / 1024;
        return String.format(Locale.US, m < 10 ? "%.1fM/s" : "%.0fM/s", m);
    }

    /** 0..1 → "42%" (모르면 —) */
    public static String pct(double frac) { return Double.isNaN(frac) ? "—" : Math.round(frac * 100) + "%"; }
}
