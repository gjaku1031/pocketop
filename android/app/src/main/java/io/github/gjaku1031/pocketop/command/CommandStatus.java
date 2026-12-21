package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 폰 머리줄이 읽는 명령 상태 (사람이 알아야 하는 상태는 폰 홈 머리줄의 짧은 글). 그리기는 폰 화면 몫이고 여기는 값만 낸다.
 * <ul>
 * <li>{@link #waiting}: 명령이 사람의 답을 기다리는 일 — 폰 모달의 허용·입력.</li>
 * <li>{@link #lastJob}: 예약하고 바로 답한 일(업데이트 설치·우분투 교체·백업 가져오기)의 마지막 결과. Pocketop 이 다시 떠도 남는다
 *     (files/mcp/last-job.json).</li>
 * </ul>
 * 읽기는 아무 스레드에서나. 바뀌면 {@link #addObserver} 로 단 것을 바꾼 스레드에서 부른다 (화면은 메인 스레드로 넘겨 그린다).
 */
public final class CommandStatus {
    /** 기다리는 일. 글은 읽을 때 읽는 쪽의 언어로 만든다 (폰 머리줄은 폰의 언어, 터미널의 pocketop status 는 영어: 결정 128) */
    private static final Map<Object, java.util.function.Supplier<String>> waits = new LinkedHashMap<>();
    private static final List<Runnable> observers = new CopyOnWriteArrayList<>();
    private static volatile java.util.function.Supplier<String> lastJob;

    private CommandStatus() { }

    /**
     * 사람의 답을 기다리는 일 한 줄. 여럿이면 가장 오래된 것. 아무 스레드에서나 부른다.
     *
     * @return 예: "백업 내보내기 허용", 없으면 null
     */
    public static String waiting() {
        synchronized (waits) {
            if (waits.isEmpty()) return null;
            String first = waits.values().iterator().next().get();
            return waits.size() > 1 ? Texts.get(R.string.wait_more, first, waits.size() - 1) : Texts.get(R.string.wait_one, first);
        }
    }

    /**
     * 예약한 일의 마지막 결과 한 줄.
     *
     * @return 예: "백업 가져오기: 끝났어요", 없으면 null
     */
    public static String lastJob() { java.util.function.Supplier<String> j = lastJob; return j == null ? null : j.get(); }

    /**
     * 상태가 바뀌면 부를 것을 단다 (폰 머리줄). 바꾼 스레드에서 불린다.
     *
     * @param r 부를 것. 같은 것을 두 번 달면 두 번 불린다
     */
    public static void addObserver(Runnable r) { observers.add(r); }
    /**
     * 단 것을 뗀다 (화면이 내려갈 때).
     *
     * @param r {@link #addObserver} 에 준 것
     */
    public static void removeObserver(Runnable r) { observers.remove(r); }

    /**
     * 기다리기 시작. 돌려준 표를 {@link #endWait} 에 넘겨 끝낸다.
     *
     * @param what 기다리는 일 한 줄 (읽는 스레드에서 꺼낸다)
     * @return 끝낼 때 줄 표
     */
    static Object beginWait(java.util.function.Supplier<String> what) {
        Object token = new Object();
        synchronized (waits) { waits.put(token, what); }
        changed();
        return token;
    }

    static void endWait(Object token) {
        boolean had;
        synchronized (waits) { had = waits.remove(token) != null; }
        if (had) changed();
    }

    /** @param line 마지막 결과 한 줄 (읽는 스레드에서 꺼낸다) */
    static void setLastJob(java.util.function.Supplier<String> line) {
        lastJob = line;
        changed();
    }

    /** 시험용: 기다리는 일들 */
    static List<String> waits() {
        synchronized (waits) {
            List<String> out = new ArrayList<>();
            for (java.util.function.Supplier<String> w : waits.values()) out.add(w.get());
            return out;
        }
    }

    private static void changed() { for (Runnable r : observers) r.run(); }
}
