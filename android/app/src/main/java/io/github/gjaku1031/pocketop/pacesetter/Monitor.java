package io.github.gjaku1031.pocketop.pacesetter;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 모니터 module: 모니터가 꽂혔는지·어느 화면인지·기준 화면이 모니터인지를 앱 수명 동안 쥐고, 바뀔 때만 알린다.
 * 모니터를 묻는 곳은 여기 하나다 — 기준 화면 일꾼({@link MonitorPacesetter}), 도는 주사율({@link ActualRefreshFeed}),
 * 메모리 몰아주기, 컴포지터·문라이트 엔진, 폰 머리줄, Activity 의 모니터 화면(과 폰 화면 설정의 모니터 요약)이 모두 이것을 구독하거나 읽는다.
 * <p>
 * 안드로이드 없이 돈다 (JVM 시험): 화면 목록은 {@link Displays} 로 받고, 안드로이드 쪽 adapter 는 {@link MonitorFeed}
 * (DisplayManager 리스너 하나, 기준 화면 관찰자). 메인 스레드 전용.
 */
public final class Monitor {
    /**
     * 모니터(첫 Presentation 화면) 하나를 본 것. 모드나 앱에 보이는 주사율이 바뀌어도 바뀜으로 친다 (도는 주사율이 다시 읽는다)
     * @param id      화면 id
     * @param name    화면 이름 (로그에는 가려서)
     * @param modeId  지금 모드의 id (모르면 0)
     * @param refresh 앱에 보이는 주사율 ({@code Display.getRefreshRate}, Hz)
     * @param awake 화면이 켜져 있다 ({@code Display.STATE_ON}). 폰 화면이 막 켜지는 중이면 꺼진 채 붙는다
     */
    public record Seen(int id, String name, boolean awake, int modeId, float refresh) { }

    /** 지금 꽂힌 모니터. 없으면 null (운영: {@code DisplayManager.getDisplays(DISPLAY_CATEGORY_PRESENTATION)} 의 첫 것) */
    public interface Displays {
        /**
         * 지금 꽂힌 첫 모니터를 읽는다.
         *
         * @return 본 것. 없으면 null
         */
        Seen first();
    }

    /** 구독자가 보는 한 벌. 이것이 달라질 때만 알린다 */
    private record State(Seen seen, boolean onPacesetter, double sfHz) { }

    private final Displays displays;
    private final List<Runnable> listeners = new ArrayList<>();
    private Seen seen;
    /** 기준 화면 일꾼이 마지막으로 낸, 거는 중이 아닌 상태가 '걸림'이었다 ({@link #pacesetter}) */
    private boolean applied;
    private double appliedSfHz;
    private State last;
    private boolean notifying, again;

    /**
     * 만들고 지금 화면을 한 번 읽는다. 운영은 {@link MonitorFeed} 가 하나 만든다.
     *
     * @param displays 화면 목록을 읽는 길
     */
    public Monitor(Displays displays) {
        this.displays = displays;
        seen = displays.first();
        last = state();
    }

    // ================= 들어오는 것 =================
    /** 화면이 붙음·떨어짐·바뀜 (어느 화면이든): 다시 읽는다 */
    public void displaysChanged() {
        seen = displays.first();
        update();
    }

    /**
     * 기준 화면 일꾼의 상태 ({@link MonitorPacesetter#status}·{@link MonitorPacesetter#sfHz}). '기준 화면 = 모니터' 판단은 이 한 곳이다.
     * APPLIED 면 모니터. 거는 중(WORKING)이면 앞 판단을 그대로 쥔다: 다시 거는 동안(명령의 다시 걸기·무선 디버깅 다시 켜짐) SF 의 강제 지정은
     * 그대로라 모니터 박자를 잊으면 게스트가 120→60→120 으로 흔들린다. 끄며 푸는 중도 WORKING 이라 그 1~2초는 앞 판단이 남는다.
     * 그 밖은 모니터가 아니다
     * @param status 기준 화면 일꾼의 지금 상태
     * @param sfHz 걸 때 SurfaceFlinger 에서 읽은 모니터의 지금 모드 주사율 (모르면 0)
     */
    public void pacesetter(PacesetterStatus status, double sfHz) {
        if (status == PacesetterStatus.WORKING) return;
        applied = status == PacesetterStatus.APPLIED;
        appliedSfHz = applied ? Math.max(0, sfHz) : 0;
        update();
    }

    // ================= 읽기 =================
    /**
     * 모니터가 꽂혀 있는지.
     *
     * @return 꽂혀 있으면 true (꺼져 있어도)
     */
    public boolean connected() { return seen != null; }
    /**
     * 모니터의 화면 id.
     *
     * @return id. 없으면 -1
     */
    public int displayId() { return seen == null ? -1 : seen.id(); }
    /**
     * 모니터가 켜져 있는지.
     *
     * @return 꽂혔고 STATE_ON 이면 true
     */
    public boolean awake() { return seen != null && seen.awake(); }
    /**
     * 마지막으로 본 모니터.
     *
     * @return 본 것. 없으면 null
     */
    public Seen seen() { return seen; }
    /**
     * 기준 화면이 모니터인지.
     *
     * @return 꽂혀 있고 걸려 있으면 true
     */
    public boolean onPacesetter() { return seen != null && applied; }
    /**
     * 기준 화면이 모니터일 때 걸면서 SF 에서 읽은 모니터의 모드 주사율.
     *
     * @return Hz. 모니터가 아니거나 모르면 0
     */
    public double sfHz() { return onPacesetter() ? appliedSfHz : 0; }

    /**
     * 바뀔 때 부를 것을 단다. 지금 값은 부르는 쪽이 한 번 읽는다.
     *
     * @param r 바뀔 때만 불린다 (메인 스레드)
     */
    public void listen(Runnable r) { listeners.add(r); }
    /**
     * {@link #listen} 으로 단 것을 뗀다.
     *
     * @param r 단 것과 같은 객체
     */
    public void unlisten(Runnable r) { listeners.remove(r); }

    /**
     * 사람이 읽는 한 줄 (모니터 이름은 가린다).
     *
     * @return 예: "모니터 … (2) · 기준 화면 모니터 120.00Hz"
     */
    @NotShown("로그와 디버그 답")
    public String describe() {
        if (seen == null) return "모니터 없음";
        return "모니터 " + io.github.gjaku1031.pocketop.log.Masked.of(seen.name()) + " (" + seen.id() + (seen.awake() ? "" : ", 꺼짐") + ") · 기준 화면 "
                + (onPacesetter() ? "모니터" + (appliedSfHz > 0 ? String.format(java.util.Locale.ROOT, " %.2fHz", appliedSfHz) : "") : "폰");
    }

    private State state() { return new State(seen, onPacesetter(), sfHz()); }

    /**
     * 달라졌으면 알린다. 알리는 사이 구독자가 다시 바꾸면(모니터를 빼자 기준 화면 일꾼이 상태를 바꿈) 겹쳐 부르지 않고,
     * 한 바퀴가 끝난 뒤 한 번 더 돈다
     */
    private void update() {
        State now = state();
        if (Objects.equals(now, last)) return;
        last = now;
        if (notifying) { again = true; return; }
        notifying = true;
        try {
            do {
                again = false;
                for (Runnable r : new ArrayList<>(listeners)) r.run();
            } while (again);
        } finally {
            notifying = false;
        }
    }
}
