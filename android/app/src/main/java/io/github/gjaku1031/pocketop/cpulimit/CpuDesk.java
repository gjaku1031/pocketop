package io.github.gjaku1031.pocketop.cpulimit;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 일꾼 상주 안에서 폰의 절전 모드를 켜 CPU 를 낮추고, 처음 값으로 되돌리는 자리 (ADR-0088). 삼성 폰의 설정 값을 쓴다.
 * <p>
 * 손대기 전에 처음 값을 디스크에 적고, 적지 못하면 손대지 않는다. 되돌리는 때는 넷이다: 앱의 부탁({@link #release}), 앱이 {@link #GONE_MS} 동안 없음, 상주가 새로 뜸({@link #recover}:
 * 앞 상주가 죽었거나 폰이 다시 켜졌다), 상주를 내리기 전. 다 되돌리지 못하면 기록이 남아 {@link #TICK_MS} 마다 다시 한다.
 * <p>
 * 절전 모드는 사용자의 것이기도 하다. 이미 켜져 있으면 아무것도 바꾸지 않고, 우리가 켠 것을 사용자가 끄면 나머지 값만 되돌리고 다시 켜지 않는다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
@NotShown("상주가 앱에 넘기는 낱말과 로그")
public final class CpuDesk {
    /** {@link #limit}·{@link #state} 의 답: 우리가 절전 모드를 켜 두었다 */
    public static final String HELD = "held";
    /** 우리가 켠 것을 사용자가 껐다. 다음 {@link #limit} 까지 이 답이 남는다 */
    public static final String LET_GO = "let-go";
    /** 우리가 켜 둔 것이 없다 */
    public static final String NONE = "none";
    /** {@link #limit} 의 답: 사용자가 이미 절전 모드를 켜 두어 아무것도 바꾸지 않았다 */
    public static final String YOURS = "yours";
    /** 하지 못했다 */
    public static final String FAILED = "failed";
    /** {@link #state} 의 둘째 줄부터: {@code saver 0|1}, 클럭 묶음마다 {@code clock <번호> <걸기 전 kHz> <지금 kHz>}. 모르면 0 */
    public static final String SAVER = "saver", CLOCK = "clock";

    /** 절전 모드가 켜지고 꺼지기를 기다리는 한도와, 보는 틈 */
    static final long SWITCH_MS = 3_000, LOOK_MS = 250;
    /** 절전 모드를 켜거나 끈 뒤 삼성의 앱이 나머지 값을 따라 바꾸기를 기다리는 시간. S26 에서는 3초 안에 바뀌었다 */
    static final long FOLLOW_MS = 2_000;
    /** 값을 쓰고 그대로 있는지 보기까지, 그리고 되풀이 */
    static final long STAY_MS = 1_000;
    static final int ROUNDS = 3;
    /** 늦게 따라 바뀐 값을 한 번 더 고치기까지 */
    static final long AGAIN_MS = 5_000;
    /** 절전 모드와 앱을 보는 틈 */
    static final long TICK_MS = 30_000;
    /** 앱이 이만큼 없으면 죽은 것으로 본다: 앱이 다시 뜨는 사이에 껐다 켜지 않게 */
    static final long GONE_MS = 10_000;

    /**
     * 부탁의 답.
     *
     * @param ok   했고, 되돌릴 것이 남지 않았거나 켜 두었다
     * @param text 첫 줄이 위의 낱말 하나
     */
    public record Answer(boolean ok, String text) { }

    /** 상주가 폰에 닿는 길 */
    interface Port {
        /** 프로그램을 돌려 출력을 받는다. 종료 값이 0 이 아니면 던진다 */
        String run(String... argv) throws IOException;

        /** @return 앱의 메인 프로세스가 돈다 */
        boolean appRuns();

        /** @return 되돌릴 것의 기록. 없으면 빈 글 */
        String recorded();

        /** 기록을 갈아 쓴다. 돌아오면 디스크에 있다 */
        void keepRecord(String text) throws IOException;

        /** @return 클럭 묶음의 번호 → 지금의 한도 (kHz). 읽지 못하면 비어 있다 */
        Map<Integer, Integer> clocks();

        /** 뒷 스레드에서 돌린다 */
        void inBack(Runnable r);

        long now();
        void sleep(long ms) throws InterruptedException;
        void log(String line, Throwable e);
    }

    /** 안드로이드 설정 하나와, CPU 를 낮추는 동안 둘 값 */
    private record Setting(String table, String name, String limited) { }

    /** 절전 모드가 무엇을 할지 고르는 값: CPU 를 70% 로, 화면 주사율은 그대로. 절전 모드보다 먼저 둔다 */
    private static final Setting PERCENT = new Setting("global", "restricted_device_performance", "1,1");
    /** 절전 모드를 켜면 저절로 켜지는 나머지 절전: 배경 데이터와 네트워크. 켠 <b>뒤에</b> 끈다 */
    private static final List<Setting> REST = List.of(new Setting("global", "low_power_back_data_off", "0"), new Setting("global", "psm_network_power_saving", "0,0"),
            new Setting("global", "psm_network_power_saving_power_mode_state", "0"), new Setting("secure", "sm_connectivity_disable", "0"));
    private static final List<Setting> ALL = java.util.stream.Stream.concat(java.util.stream.Stream.of(PERCENT), REST.stream()).toList();

    /**
     * 디스크의 기록.
     *
     * @param saver 절전 모드를 우리가 켰고 아직 끄지 않았다. 끈 뒤에 켜진 절전 모드는 사용자의 것이라 끄면 안 된다
     * @param first 설정마다 처음 값. 없던 설정은 null
     */
    private record Kept(boolean saver, Map<Setting, String> first) {
        String text() {
            StringBuilder b = new StringBuilder(saver ? SAVER + "\n" : "");
            first.forEach((s, v) -> b.append(s.table).append(' ').append(s.name).append(v == null ? "" : " " + v).append('\n'));
            return b.toString();
        }

        /** @return 적힌 것이 없으면 null */
        static Kept of(String text) {
            boolean saver = false;
            Map<Setting, String> first = new LinkedHashMap<>();
            for (String l : text.split("\n")) {
                if (l.equals(SAVER)) saver = true;
                String[] w = l.split(" ", 3);
                for (Setting s : ALL) if (w.length > 1 && w[0].equals(s.table) && w[1].equals(s.name)) first.put(s, w.length == 3 ? w[2] : null);
            }
            return saver || !first.isEmpty() ? new Kept(saver, first) : null;
        }
    }

    private final Port port;
    /** 걸기 전의 클럭 한도 */
    private Map<Integer, Integer> before = Map.of();
    /** 지켜보는 스레드가 있다, 앱이 이 상주에 걸라고 한 적이 있다, 우리가 켠 것을 사용자가 껐다 */
    private boolean watching, asked, letGo;
    private long goneSince = -1;

    CpuDesk(Port port) { this.port = port; }

    // ================= 부탁 =================
    /**
     * 절전 모드를 켜 CPU 를 낮춘다. 이미 걸어 두었으면 그대로 둔다. 몇 초 막힌다.
     *
     * @return {@link #HELD}, {@link #YOURS}, {@link #LET_GO}, {@link #FAILED} 가운데 하나
     */
    public synchronized Answer limit() {
        asked = true;
        letGo = false;
        try {
            Kept k = kept();
            if (k != null && k.saver) {
                watch();   // 앞 상주가 걸어 둔 것을 이어받았으면 지켜보는 쪽이 아직 없다
                return look();
            }
            if (saver()) return new Answer(true, YOURS);
            before = port.clocks();
            // 앞에서 다 되돌리지 못했으면 처음 값은 그 기록에 있다
            port.keepRecord(new Kept(true, k != null ? k.first : now()).text());
        } catch (IOException e) {
            port.log("CPU 를 낮추지 못함: 처음 값을 읽거나 적지 못함", e);
            return new Answer(false, FAILED);
        }
        try {
            write(PERCENT, PERCENT.limited);
            port.run("cmd", "power", "set-mode", "1");
            if (!saverBecomes(true)) throw new IOException("절전 모드가 켜지지 않음");
            port.sleep(FOLLOW_MS);
            if (!settle(limited())) port.log("나머지 절전 값이 꺼진 채로 있지 않음", null);
        } catch (IOException | InterruptedException e) {
            port.log("CPU 를 낮추지 못함", e);
            release();
            return new Answer(false, FAILED);
        }
        port.log("절전 모드로 CPU 를 낮춤: " + before + " → " + port.clocks(), null);
        watch();
        return new Answer(true, HELD);
    }

    /**
     * 처음 값으로 되돌린다. 되돌릴 것이 없으면 아무 일도 하지 않는다. 몇 초 막힌다.
     *
     * @return 남은 것이 있으면 {@link Answer#ok} 가 거짓이고, 상주가 뒤에서 다시 한다
     */
    public synchronized Answer release() {
        try {
            Kept k = kept();
            if (k == null) return new Answer(true, NONE);
            if (k.saver) {
                if (saver()) {
                    port.run("cmd", "power", "set-mode", "0");
                    if (!saverBecomes(false)) throw new IOException("절전 모드가 꺼지지 않음");
                }
                k = new Kept(false, k.first);
                port.keepRecord(k.text());
                port.sleep(FOLLOW_MS);
            }
            if (!settle(k.first)) throw new IOException("처음 값으로 있지 않음");
            port.keepRecord("");
            port.log("CPU 를 처음 값으로 되돌림", null);
            return new Answer(true, NONE);
        } catch (IOException | InterruptedException e) {
            port.log("절전 모드를 다 되돌리지 못함 (다시 한다)", e);
            watch();
            return new Answer(false, FAILED);
        }
    }

    /**
     * 지금 어떤지. 우리가 켠 절전 모드를 사용자가 껐으면 여기서 알아채고 나머지 값을 되돌린다.
     *
     * @return {@link #HELD}, {@link #LET_GO}, {@link #NONE} 가운데 하나와 절전 모드, 클럭의 줄들
     */
    public synchronized Answer state() {
        try {
            Answer a = look();
            StringBuilder b = new StringBuilder(a.text).append('\n').append(SAVER).append(saver() ? " 1" : " 0");
            port.clocks().forEach((policy, khz) -> b.append('\n').append(CLOCK).append(' ').append(policy).append(' ').append(before.getOrDefault(policy, 0)).append(' ').append(khz));
            return new Answer(a.ok, b.toString());
        } catch (IOException e) {
            port.log("절전 모드를 읽지 못함", e);
            return new Answer(false, FAILED);
        }
    }

    /** 앞 상주가 남긴 것이 있으면 되돌린다. 뒤에서 한다: 문이 늦게 열리지 않게. 그 사이 앱이 걸라고 했으면 앱의 것이다 */
    void recover() {
        if (Kept.of(port.recorded()) == null) return;
        port.inBack(() -> {
            synchronized (this) {
                if (asked) return;
                port.log("앞에서 켜 둔 절전 모드를 되돌림", null);
                if (!letGoByUser()) release();
            }
        });
    }

    // ================= 지켜보기 =================
    private Answer look() throws IOException {
        if (letGoByUser()) return new Answer(kept() == null, LET_GO);
        Kept k = kept();
        return new Answer(k == null || k.saver, k != null && k.saver ? HELD : letGo ? LET_GO : NONE);
    }

    /** @return 우리가 켠 절전 모드를 사용자가 꺼 두었다. 나머지 값은 되돌렸다 */
    private boolean letGoByUser() {
        try {
            Kept k = kept();
            if (k == null || !k.saver || saver()) return false;
        } catch (IOException e) {
            port.log("절전 모드를 읽지 못함", e);
            return false;
        }
        port.log("켜 둔 절전 모드를 사용자가 끔", null);
        letGo = true;
        release();
        return true;
    }

    private void watch() {
        if (watching) return;
        watching = true;
        port.inBack(() -> {
            try {
                port.sleep(AGAIN_MS);
                synchronized (this) {
                    Kept k = kept();
                    if (k != null && k.saver && saver()) settle(limited());
                }
            } catch (IOException e) {
                port.log("나머지 절전 값을 다시 보지 못함", e);
            } catch (InterruptedException e) {
                return;
            }
            while (tick()) {
                try {
                    port.sleep(goneSince < 0 ? TICK_MS : GONE_MS);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
    }

    /** @return 계속 지켜본다 */
    private synchronized boolean tick() {
        Kept k = kept();
        if (k == null) return watching = false;
        if (!k.saver) release();   // 덜 되돌린 것
        else if (!letGoByUser()) {
            if (port.appRuns()) goneSince = -1;
            else if (goneSince < 0) goneSince = port.now();
            else if (port.now() - goneSince >= GONE_MS) {
                port.log("앱이 없음", null);
                release();
                goneSince = -1;
            }
        }
        return watching = kept() != null;
    }

    // ================= 설정 값 =================
    private Kept kept() { return Kept.of(port.recorded()); }

    private boolean saver() throws IOException { return "1".equals(read("global", "low_power")); }

    private boolean saverBecomes(boolean on) throws IOException, InterruptedException {
        for (long until = port.now() + SWITCH_MS; ; port.sleep(LOOK_MS)) {
            if (saver() == on) return true;
            if (port.now() >= until) return false;
        }
    }

    private Map<Setting, String> now() throws IOException {
        Map<Setting, String> all = new LinkedHashMap<>();
        for (Setting s : ALL) all.put(s, read(s.table, s.name));
        return all;
    }

    private static Map<Setting, String> limited() {
        Map<Setting, String> all = new LinkedHashMap<>();
        for (Setting s : REST) all.put(s, s.limited);
        return all;
    }

    /** 값들을 두고 그대로 있는지 본다: 삼성의 앱이 절전 모드를 따라 늦게 바꿀 수 있다 */
    private boolean settle(Map<Setting, String> want) throws IOException, InterruptedException {
        for (int n = 0; n < ROUNDS; n++) {
            for (Map.Entry<Setting, String> w : want.entrySet()) write(w.getKey(), w.getValue());
            port.sleep(STAY_MS);
            boolean stays = true;
            for (Map.Entry<Setting, String> w : want.entrySet()) stays &= java.util.Objects.equals(read(w.getKey().table, w.getKey().name), w.getValue());
            if (stays) return true;
        }
        return false;
    }

    /** @return 값. 없는 설정이면 null */
    private String read(String table, String name) throws IOException {
        String v = port.run("settings", "get", table, name).trim();
        return v.isEmpty() || v.equals("null") ? null : v;
    }

    private void write(Setting s, String value) throws IOException {
        if (value == null) port.run("settings", "delete", s.table, s.name);
        else port.run("settings", "put", s.table, s.name, value);
    }
}
