package io.github.gjaku1031.pocketop.cpulimit;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 절전 모드를 켜면 나머지 절전 값도 따라 켜지는 폰 (S26 에서 잰 대로) */
public final class FakeCpuPhone implements CpuDesk.Port {
    static final String SAVER = "global low_power", PERCENT = "global restricted_device_performance", DATA = "global low_power_back_data_off", NET = "global psm_network_power_saving",
            NET_STATE = "global psm_network_power_saving_power_mode_state", CONNECTIVITY = "secure sm_connectivity_disable";
    final Map<String, String> settings = new TreeMap<>(Map.of(SAVER, "0", DATA, "1", NET, "0,1"));
    /** 쓴 것을 차례대로 */
    final List<String> wrote = new ArrayList<>();
    /** 뒤에서 도는 것 */
    final List<Runnable> back = new ArrayList<>();
    /** 그때가 되면 일어나는 일 */
    final TreeMap<Long, Runnable> events = new TreeMap<>();
    /** 앱이 돈다, 기록을 적지 못한다, 절전 모드가 바뀌지 않는다, 이 설정은 쓸 수 없다 */
    boolean app = true, diskBroken, stuck;
    String locked = "";
    String disk = "";
    long now = 1_000, stopAt = Long.MAX_VALUE;

    /** @return 다른 꾸러미의 시험이 쓰는 자리 */
    public static CpuDesk any() { return new CpuDesk(new FakeCpuPhone()); }

    /** 쌓인 것을 그만큼의 시간 동안 돌린다 */
    void pass(long ms) {
        stopAt = now + ms;
        List<Runnable> todo = new ArrayList<>(back);
        back.clear();
        todo.forEach(Runnable::run);
        stopAt = Long.MAX_VALUE;
    }

    @Override public String run(String... argv) throws IOException {
        String line = String.join(" ", argv);
        if (line.startsWith("settings get ")) return settings.getOrDefault(line.substring(13), "null") + "\n";
        wrote.add(line);
        if (line.startsWith("cmd power set-mode ")) saver(line.endsWith("1"));
        else {
            String key = argv[2] + " " + argv[3];
            if (key.equals(locked)) throw new IOException("막힘");
            if (argv[1].equals("put")) settings.put(key, argv[4]);
            else settings.remove(key);
        }
        return "";
    }

    void saver(boolean on) {
        if (stuck) return;
        settings.put(SAVER, on ? "1" : "0");
        for (String k : List.of(DATA, NET_STATE, CONNECTIVITY)) settings.put(k, on ? "1" : "0");
        settings.put(NET, on ? "1,1" : "0,0");
    }

    @Override public void inBack(Runnable r) { back.add(r); }
    @Override public boolean appRuns() { return app; }
    @Override public String recorded() { return disk; }

    @Override public void keepRecord(String text) throws IOException {
        if (diskBroken) throw new IOException("가득 참");
        disk = text.trim();
    }

    @Override public Map<Integer, Integer> clocks() { return new TreeMap<>(Map.of(0, 2_764_800, 9, "1".equals(settings.get(SAVER)) ? 2_688_000 : 3_801_600)); }
    @Override public long now() { return now; }

    @Override public void sleep(long ms) throws InterruptedException {
        now += ms;
        if (now > stopAt) throw new InterruptedException();
        while (!events.isEmpty() && events.firstKey() <= now) events.pollFirstEntry().getValue().run();
    }

    @Override public void log(String line, Throwable e) { }
}
