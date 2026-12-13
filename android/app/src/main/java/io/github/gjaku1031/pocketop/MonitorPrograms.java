package io.github.gjaku1031.pocketop;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;
import java.util.function.LongSupplier;

/**
 * 모니터 앱으로 뜬 확장의 프로그램들 (#40, 규격 3.5 의 monitor): 무엇이 떠 있고 그 가운데 무엇이 앞인가. 타일마다 하나다.
 * 뒤로 가도 돌고, 프로그램이 끝나면 빠진다. 모니터에 보이고 키를 받는 일은 {@link ProgramApp} 과 {@link MonitorApps} 가 한다.
 * 세션이 쥔다. 안드로이드 클래스를 쓰지 않는다 (단위 시험). 메인 스레드 전용.
 */
final class MonitorPrograms {
    /** 폰의 것 */
    interface Port {
        /** 컴포지터가 뜨기를 기다려 띄운다. 끝나면 (띄우지 못했으면 바로) 메인 스레드에서 코드를 준다 */
        void start(String key, IntConsumer ended);
        /** 그것과 그것이 낳은 것을 끝낸다 */
        void stop(String key);
    }

    /** 끝난 것을 듣는 쪽. failed 는 뜨자마자 실패했다는 뜻이다 ({@link CommandTerminals#START_MS}) */
    interface Ended { void ended(String key, boolean failed); }

    private static final class Program {
        final String label;
        final long since;
        boolean shown;
        Program(String label, long since) { this.label = label; this.since = since; }
    }

    /** 실행 표시의 앞부분. 같은 타일이 데스크탑에 띄운 창(tile-desktop)과 갈린다 */
    private static final String MARK = "tile-monitor:";

    private final Port port;
    private final LongSupplier clock;
    private final Map<String, Program> live = new LinkedHashMap<>();
    private Ended ended = (key, failed) -> { };
    private String front;

    /** @param clock 흐른 시각 (ms) */
    MonitorPrograms(Port port, LongSupplier clock) {
        this.port = port;
        this.clock = clock;
    }

    void listen(Ended ended) { this.ended = ended; }

    /** 앞으로 낸다. 떠 있지 않으면 띄운다. label 은 뜨는 동안의 안내에 쓸 타일의 이름 */
    void open(String key, String label) {
        front = key;
        if (live.containsKey(key)) return;
        Program p = new Program(label, clock.getAsLong());
        live.put(key, p);
        port.start(key, code -> {
            if (!live.remove(key, p)) return;   // 우리가 내렸다
            if (key.equals(front)) front = null;
            ended.ended(key, code != 0 && clock.getAsLong() - p.since < CommandTerminals.START_MS);
        });
    }

    boolean isEmpty() { return live.isEmpty(); }
    boolean running(String key) { return live.containsKey(key); }

    /** 앞인 프로그램의 타일 이름. 없으면 null */
    String front() { return front; }

    /** 앞인 프로그램의 실행 표시 (ext_engine.py 의 POCKETOP_RUN). 없으면 빈 글 */
    String mark() { return front == null ? "" : mark(front); }

    static String mark(String key) { return MARK + key; }

    /** 앞인 프로그램의 이름 (안내에). 없으면 빈 글 */
    String label() { Program p = live.get(front); return p == null ? "" : p.label; }

    /** 앞인 프로그램의 창이 떴나 */
    boolean shown() { Program p = live.get(front); return p != null && p.shown; }

    /** 컴포지터가 그 실행 표시의 창이 떴다고 알렸다. 달라졌으면 true */
    boolean shown(String mark) {
        Program p = live.get(mark.startsWith(MARK) ? mark.substring(MARK.length()) : mark);
        if (p == null || p.shown) return false;
        return p.shown = true;
    }

    /** 띄운 차례로 다음 것을 앞으로 (전환 단축키). 앞인 것이 없으면 처음 것. 마지막이면 false 이고 앞은 그대로다 */
    boolean next() {
        List<String> keys = new ArrayList<>(live.keySet());
        int i = keys.indexOf(front) + 1;
        if (i == keys.size()) return false;
        front = keys.get(i);
        return true;
    }

    /** 모니터가 다른 앱으로 갔다: 다음에 전환으로 돌아오면 처음 것부터 */
    void rest() { front = null; }

    /** 그 확장의 것을 내린다 (지우거나 올릴 때). ext 가 null 이면 모두 (백업, 다시 설치) */
    void stop(String ext) {
        for (String key : new ArrayList<>(live.keySet())) {
            if (ext != null && !key.startsWith(ext + "/")) continue;
            live.remove(key);
            if (key.equals(front)) front = null;
            port.stop(key);
            ended.ended(key, false);
        }
    }
}
