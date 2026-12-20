package io.github.gjaku1031.pocketop.screen.phone;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.screen.monitor.MonitorShow;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.List;

/**
 * 케이블 안내 (#143): 모니터를 쓰려는 화면에서 외부 화면이 없으면 '모니터가 안 보여요?' 를 두고, 누르면 확인할 차례를 보인다.
 * 안드로이드는 케이블의 종류도 영상이 되는지도 알려 주지 않는다: 케이블 탓이라고 판정하지 않고 차례만 안내한다.
 * <p>
 * 이 객체는 USB-C 에 꽂힌 것이 보이는데({@link UsbPlug}) 모니터가 {@value #WAIT_MS}ms 넘게 없는지를 센다. 충전기만 꽂은 것과
 * 가르지 못해, 그때도 창이나 알림을 스스로 띄우지 않고 위의 화면에서 글만 바꾼다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험). 메인 스레드 전용.
 */
final class CableHelp {
    /** 모니터는 꽂고 몇 초 뒤에야 잡히기도 한다 */
    static final long WAIT_MS = 5_000;

    /** 확인할 것 하나 */
    record Step(String title, String text) { }

    private final MonitorShow.Timer timer;
    private final Runnable task;
    private final Runnable changed;
    /** 꽂힌 것은 보이는데 모니터가 없다 */
    private boolean waiting;
    private boolean late;

    /** @param changed {@link #late} 가 바뀌었다 */
    CableHelp(MonitorShow.Timer timer, Runnable changed) {
        this.timer = timer;
        this.changed = changed;
        task = () -> set(true);
    }

    /**
     * 지금 본 것. 같은 것을 몇 번 알려도 처음부터 다시 세지 않는다.
     * @param monitor 모니터가 잡혀 있다
     * @param plugged USB-C 에 꽂힌 것이 보인다
     */
    void seen(boolean monitor, boolean plugged) {
        boolean wait = plugged && !monitor;
        if (wait == waiting) return;
        waiting = wait;
        timer.remove(task);
        if (wait) timer.post(task, WAIT_MS);
        else set(false);
    }

    /** 꽂힌 것은 보이는데 모니터가 한참 없다 */
    boolean late() { return late; }

    void stop() { timer.remove(task); }

    private void set(boolean now) {
        if (late == now) return;
        late = now;
        changed.run();
    }

    // ================= 보일 것 =================
    /** 모니터를 쓰려는 화면. 이 밖의 페이지로 옮기면 안내 창을 닫는다 */
    static boolean on(PhoneScreenTiles.Page p) {
        return p == PhoneScreenTiles.Page.DESKTOP || p == PhoneScreenTiles.Page.MOONLIGHT || p == PhoneScreenTiles.Page.SETTINGS;
    }

    /** 머리줄 안에 둘 주황 글 (따로 된 줄이 아니다: 타일 크기가 그대로이게). 없으면 null. 설정에서는 모니터 묶음의 줄이 대신한다 ({@link SettingsPage}) */
    static String bar(PhoneScreenTiles.Page p, MonitorSummary m) {
        if (!on(p) || p == PhoneScreenTiles.Page.SETTINGS || m.connected()) return null;
        return spoken(m) + "  ›";
    }

    /**
     * 읽어 주기 글: {@link #bar} 의 글에서 '›' 를 뺀 것 (화면 읽기가 기호 이름을 읽지 않게)
     * @param m 지금 모니터
     * @return 꽂힌 것이 보이는지에 맞는 안내 글
     */
    static String spoken(MonitorSummary m) { return Texts.get(m.plugged() ? R.string.cable_help_plugged : R.string.cable_help); }

    /** 모니터 상태 창에서 안내로 가는 단추의 글. 모니터가 있는 문제(깨어나는 중, 띄우지 못함)면 null */
    static String link(MonitorSummary m) { return m.connected() ? null : Texts.get(R.string.cable_help) + "  ›"; }

    /** 확인할 차례 */
    static List<Step> steps() {
        return List.of(step(R.string.cable_help_video, R.string.cable_help_video_text), step(R.string.cable_help_input, R.string.cable_help_input_text),
                step(R.string.cable_help_replug, R.string.cable_help_replug_text), step(R.string.cable_help_other, R.string.cable_help_other_text));
    }

    private static Step step(int title, int text) { return new Step(Texts.get(title), Texts.get(text)); }
}
