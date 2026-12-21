package io.github.gjaku1031.pocketop.pacesetter;

import android.util.Log;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 모니터를 한 번 뽑을 때의 기록: 우리가 풀기 전에 SurfaceFlinger 에 강제 기준 화면이 남아 있었는지, 푼 뒤와 몇 초 뒤의 값. SF 가 뽑힌 화면의 지정을
 * 스스로 지우는지가 우리 실기(12-05: 남는다)와 다른 조사(지운다)에서 엇갈려, 사람이 뽑기만 하면 답이 남게 한다 (FINDINGS F-01).
 * 푸는 순서 안에서는 글을 쥐어 두기만 하고 적는 것은 {@link #save} 다: 푸는 것을 늦추지 않는다. 최근 {@link #KEPT} 번을 남긴다.
 */
@NotShown("문제 보고의 기록 줄과 로그")
final class UnplugRecord implements PacesetterFlow.Look {
    /** 저장하는 자리 (운영은 SharedPreferences) */
    interface Store {
        String get();
        void put(String text);
    }

    static final int KEPT = 3;
    /** 뽑힘 하나의 줄들은 들여 쓴다: 머리 줄이 새 뽑힘이다 */
    private static final String INDENT = "  ";

    private final Store store;
    private final long at;
    private final String before;
    private final boolean held;
    private final List<String> lines = new ArrayList<>();
    private boolean seen;
    private int logged;

    /**
     * 막 뽑혔다. 앞의 기록을 읽어 둔다.
     *
     * @param store  저장하는 자리
     * @param at     뽑힌 것을 안 시각 (ms)
     * @param status 그때의 기준 화면 상태. 걸려 있던 것(APPLIED·IGNORED)이 아니면 강제가 없어도 SF 가 지운 것이 아니다
     * @param busy   다른 일(걸기 등)이 도는 중에 뽑혔다
     */
    UnplugRecord(Store store, long at, PacesetterStatus status, boolean busy) {
        this.store = store;
        this.at = at;
        held = status == PacesetterStatus.APPLIED || status == PacesetterStatus.IGNORED;
        before = last(store.get(), KEPT - 1);
        lines.add(new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT).format(new Date(at)) + " 뽑힘 (기준 화면 " + status + (busy ? ", 다른 일이 도는 중" : "") + ")");
    }

    private synchronized void add(String line) { lines.add(INDENT + line); }

    @Override public synchronized void before(SfDump.Scheduler s, long ms) {
        // 상주의 길이 중간에 끊겨 셸 길로 처음부터 다시 하면 두 번 온다: 풀기 전의 값은 처음 읽은 것이다
        if (seen) { add("다시 읽음: " + say(s)); return; }
        seen = s != null;
        String verdict = s == null || !held ? "" : s.forced() == null ? " → SF 가 스스로 지웠다" : " → SF 가 지우지 않았다";
        add("풀기 전 (뽑힌 뒤 " + (System.currentTimeMillis() - at) + "ms, 읽기 " + ms + "ms): " + say(s) + verdict);
    }

    @Override public void after(SfDump.Scheduler s) { add("푼 뒤: " + say(s)); }

    /**
     * 몇 초 뒤의 읽기를 받는 쪽.
     *
     * @return 읽은 값을 한 줄로 적는 것
     */
    PacesetterFlow.Look later() {
        return new PacesetterFlow.Look() {
            @Override public void before(SfDump.Scheduler s, long ms) { add("뽑힌 뒤 " + (System.currentTimeMillis() - at) + "ms: " + say(s)); }
            @Override public void after(SfDump.Scheduler s) { }
        };
    }

    /**
     * 읽지 못하고 지나갔다.
     *
     * @param why 까닭
     */
    void unseen(String why) { add("강제 지정을 보지 못함: " + why); }

    private static String say(SfDump.Scheduler s) {
        if (s == null) return "읽지 못함";
        return "강제 " + (s.forced() == null ? "없음" : "남음 " + Long.toUnsignedString(s.forced())) + ", 기준 " + (s.pacesetter() == null ? "모름" : Long.toUnsignedString(s.pacesetter()));
    }

    /** 지금까지의 줄을 저장하고, 새 줄을 앱 로그에도 적는다 */
    synchronized void save() {
        if (lines.size() == 1) add("강제 지정을 보지 못함: 붙지 못함");
        for (; logged < lines.size(); logged++) Log.i(MonitorPacesetter.TAG, "뽑을 때의 기록: " + lines.get(logged).trim());
        store.put((before.isEmpty() ? "" : before + "\n") + String.join("\n", lines));
    }

    /** 저장한 글에서 마지막 n 번의 뽑힘 */
    private static String last(String text, int n) {
        List<String> all = lines(text);
        int from = all.size();
        for (int heads = 0; from > 0 && heads < n; ) if (!all.get(--from).startsWith(INDENT)) heads++;
        return String.join("\n", all.subList(from, all.size()));
    }

    /**
     * 저장한 글의 줄들.
     *
     * @param text {@link Store} 의 글
     * @return 줄들, 없으면 빈 목록
     */
    static List<String> lines(String text) { return text.isEmpty() ? List.of() : List.of(text.split("\n")); }
}
