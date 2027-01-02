package io.github.gjaku1031.pocketop.phonescreen;

import io.github.gjaku1031.pocketop.panel.PanelState;
import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 폰 화면 끄기의 규칙. 늘 어둡게(덮개와 최저 밝기)부터 하고, 일꾼 상주가 되면 그 위에 패널을 끈다. 그래서 상주가 없거나 실패해도 어두운 채로 남고,
 * 패널이 뜻밖에 켜져도 번쩍이지 않는다.
 * <p>
 * 켜기는 두 겹이다. 패널이 꺼진 동안 지킴이({@code panel.PanelGuard})가 제 눈으로 보고 켜고, 여기서도 같은 일과 앱만 아는 일(허용 창, 전화, 다른 화면)을
 * 보고 켠다. 끄라고 한 적이 있으면 켜졌다는 확인이 올 때까지 다시 부탁한다.
 * <p>
 * 모두 메인 스레드에서 부른다. 안드로이드 클래스를 쓰지 않는다 (JVM 시험).
 */
@NotShown("로그")
public final class PhoneDark {
    /** 모니터가 붙은 뒤 이만큼은 끄지 않는다: 연결 순간의 경주와 60Hz 판정이 폰 화면이 켜진 채 끝나게 */
    static final long SETTLE_MS = 15_000;
    /** 어두운 동안과 자리 잡기를 기다리는 동안 다시 보는 사이 */
    static final long DARK_LOOK_MS = 2_000, SETTLE_LOOK_MS = 5_000;
    /** 켜졌다는 확인이 없어도 이만큼 뒤에는 밝기를 되돌린다 */
    static final long BRIGHT_MS = 3_000;
    /** 켜기를 다시 부탁하는 사이 (처음, 끝) */
    static final long AGAIN_MS = 2_000, AGAIN_MAX_MS = 60_000;
    /** 켤 길이 있는지 모르는 것이 이만큼 이어지면 켠다: 앱이 무선 디버깅을 끄는 순간처럼 잠깐 모르게 된 것은 상주가 곧 다시 답한다 */
    static final long UNSURE_MS = 10_000;
    /**
     * 폰의 앞에서 내려간 것이 이만큼 이어지면 켠다. 우리 화면을 다시 부르면(adb 로 온 명령, 모니터에 빼앗긴 포커스 되찾기) 안드로이드는
     * 떠 있는 화면을 잠깐 내렸다 올린다
     */
    static final long AWAY_MS = 1_000;
    /** 이만큼 잇달아 켜지 못하면 사용자에게 할 일을 알린다 */
    static final int STUCK = 3;
    private static final long MINUTE_MS = 60_000;

    /** 폰 화면의 상태 */
    public enum Mode {
        /** 켜짐 */
        LIT,
        /** 어둡게: 덮개와 최저 밝기. 패널은 켜져 있다 */
        DIM,
        /** 패널이 꺼짐 */
        OFF
    }

    /** 끄지 않는 까닭 */
    public enum No {
        /** 모니터가 없다 */
        NO_MONITOR,
        /** 모니터가 붙어 자리 잡는 중 */
        SETTLING,
        /** 폰에 Pocketop 이 아닌 화면이 있다 */
        NOT_IN_FRONT,
        /** 폰을 둘째 화면으로 쓰는 중 */
        PHONE_IS_MONITOR,
        /** 통화 중이거나 전화·알람이 울린다 */
        CALL,
        /** 허용·본인 확인 창이 떠 있다 */
        ASKING
    }

    /** 켜는 까닭 (로그) */
    public enum Why {
        /** 명령이나 타일 */
        COMMAND,
        /** 덮개를 두 번 두드림 */
        TOUCH,
        /** 볼륨 위아래를 같이 누름 */
        VOLUME,
        /** 모니터가 뽑히거나 바뀜 */
        MONITOR,
        /** 허용·본인 확인 창 */
        ASKING,
        /** 전화 */
        CALL,
        /** 폰에 다른 화면이 앞으로 옴, 또는 이 화면이 끝남 */
        HIDDEN,
        /** 폰을 둘째 화면으로 쓰기 시작 */
        PHONE_IS_MONITOR,
        /** 안드로이드가 폰 화면을 끔 (전원 버튼) */
        POWER,
        /** 지킴이가 켰다 */
        GUARD,
        /** 지킴이의 소식이 끊김 */
        GUARD_LOST,
        /** 꺼진 동안 켤 길이 확실하지 않게 됨 ({@link Facts#bar}) */
        UNSURE
    }

    /** 패널 부탁의 답 */
    public enum Panel {
        /** 부탁대로 됐다 */
        DONE,
        /** 끄지 않았다: 패널은 켜져 있다 */
        LIT,
        /** 상주에 닿지 않았다 */
        UNREACHED,
        /** 됐는지 모른다 */
        UNKNOWN,
        /** 부탁하지 않았다: USB 디버깅이 꺼져 있어, 무선 연결이 끊기면 켜 줄 셸 프로세스가 모두 죽는다 */
        USB_OFF,
        /** 부탁하지 않았다: USB 디버깅이 켜져 있는지 모른다 */
        USB_UNKNOWN,
        /** 부탁하지 않았다: 전화가 오는지 읽지 못한다 */
        CALLS_UNKNOWN
    }

    /**
     * 지금의 폰.
     *
     * @param monitor        모니터 화면 id, 없으면 -1
     * @param settled        기준 화면 맞추기가 끝났다 (하는 중이 아니다)
     * @param front          폰의 앞에 Pocketop 의 화면이 있다 ({@link PhoneDarkFeed#front(boolean, boolean, boolean)})
     * @param asking         허용·본인 확인 창이 떠 있다
     * @param call           통화 중이거나 전화·알람이 울린다 ({@link Ringing})
     * @param phoneIsMonitor 폰을 둘째 화면으로 쓰는 중
     * @param bar            패널을 끄면 안 되는 까닭 (어둡게만 한다), 없으면 null
     */
    public record Facts(int monitor, boolean settled, boolean front, boolean asking, boolean call, boolean phoneIsMonitor, Panel bar) { }

    /** 규칙이 시키는 일과 읽는 것 */
    public interface Port {
        /** @return 지금의 폰 */
        Facts facts();

        /** @return 지금 (부팅 뒤 ms) */
        long now();

        /** @return 저절로 끄기까지의 분. 0 이면 하지 않는다 */
        int autoMinutes();

        /**
         * 검은 덮개를 얹거나 걷는다.
         *
         * @param on 얹는다
         */
        void cover(boolean on);

        /**
         * 밝기를 최저로 내리거나 안드로이드의 밝기로 되돌린다.
         *
         * @param on 내린다
         */
        void dim(boolean on);

        /**
         * 일꾼 상주에게 패널을 부탁한다. 부탁은 보낸 차례대로 하고, 답은 {@link PhoneDark#answer} 로 온다.
         *
         * @param ask 부탁의 번호
         * @param on  켠다
         */
        void panel(int ask, boolean on);

        /** @return 지킴이가 적은 상태, 없으면 null */
        PanelState guard();

        /**
         * 이만큼 뒤에 {@link PhoneDark#look} 을 부른다. 앞서 잡아 둔 것은 버린다.
         *
         * @param ms 그때까지. 음수면 잡지 않는다
         */
        void lookIn(long ms);

        /** 상태가 바뀌었다 */
        void changed();

        /** 켜 달라고 해도 켜졌다는 답이 없다: 사용자에게 할 일을 알린다 */
        void stuck();

        /**
         * 로그 한 줄.
         *
         * @param line 글
         */
        void log(String line);
    }

    private final Port port;
    private Mode mode = Mode.LIT;
    /** 패널을 끄지 못하고 어둡게만 한 까닭. 아직 모르거나 껐으면 null */
    private Panel dimWhy;
    private int monitor = -1;
    private long monitorSince, touchedAt, litAt, busyAt;
    /** 패널이 꺼져 있을 수 있다: 끄라고 한 뒤로 켜졌다는 확인이 없다 */
    private boolean maybeOff;
    /** 마지막 끄기 앞에도 켜졌다는 확인이 없었다: 이번에 끄지 못했다고 켜진 것이 아니다 */
    private boolean wasMaybeOff;
    private boolean dimmed;
    /** 마지막으로 보았을 때 끌 수 있었다. 끌 수 없다가 풀린 때부터 저절로 끄기를 센다 */
    private boolean free;
    private int ask;
    private boolean asked, waiting;
    private int fails;
    private long againAt;
    /** 켤 길이 있는지 모르게 된 때, 알면 -1 */
    private long unsureSince = -1;
    /** 어두운 동안 폰의 앞에서 내려간 때, 앞이면 -1 */
    private long awaySince = -1;
    /** 답을 아직 받지 못한 끄기 부탁이 있다. 그 뒤의 켜기에 밀렸어도 늦게 꺼질 수 있다 */
    private int offAsk;
    private boolean offOut;
    /** 안드로이드가 폰 화면의 전원을 내린 것을 보았다 */
    private boolean androidOff;
    /** 끄기가 모두 끝난 뒤에 안드로이드가 전원을 내렸다 올렸다 */
    private boolean androidLit;
    /** 그것을 믿은 때. 이보다 앞에 적힌 꺼짐은 옛것이다 */
    private long provenAt = -1;

    /**
     * 만든다. 켜진 상태에서 시작하되, 앞의 앱 프로세스가 꺼 둔 패널이 남아 있으면 켜졌다는 확인이 올 때까지 켜 달라고 한다.
     *
     * @param port 시키는 일과 읽는 것
     */
    public PhoneDark(Port port) {
        this.port = port;
        touchedAt = litAt = busyAt = port.now();
        maybeOff = asked = darkOnFile();
    }

    /** @return 지금 상태 */
    public Mode mode() { return mode; }

    /** @return 패널을 끄지 못하고 어둡게만 한 까닭. 껐거나 아직 모르면 null */
    public Panel dimWhy() { return mode == Mode.DIM ? dimWhy : null; }

    /** @return 켰지만 패널이 켜졌다는 확인을 기다린다 */
    public boolean turningOn() { return mode == Mode.LIT && maybeOff; }

    /** @return 켜 달라고 했지만 켜졌다는 확인을 받지 못했다: 켜졌는지 모른다 */
    public boolean unconfirmed() { return turningOn() && fails > 0; }

    /** @return 부탁의 답을 기다리지 않는다 */
    public boolean quiet() { return !waiting; }

    /**
     * 끈다 (명령·타일).
     *
     * @return 끄지 않는 까닭, 껐으면(또는 이미 어두우면) null
     */
    public No off() {
        Facts f = facts();
        No no = refusal(f);
        if (mode != Mode.LIT) return null;
        if (no != null) return no;
        darken("명령·타일", f);
        return null;
    }

    /**
     * 켠다. 켜져 있으면 아무 일도 하지 않는다.
     *
     * @param why 까닭
     */
    public void light(Why why) {
        if (mode == Mode.LIT) return;
        port.log("폰 화면 켜기: " + why + (maybeOff ? " (패널도)" : ""));
        mode = Mode.LIT;
        dimWhy = null;
        litAt = port.now();
        port.cover(false);
        fails = 0;
        if (maybeOff) send(true);
        else bright();
        port.changed();
        look();
    }

    /** 켠다 (명령). 켜져 있다고 알아도 늘 부탁을 보낸다: 여기서 아는 것과 진짜 패널이 다를 때 사람이 쓰는 길이다 */
    public void on() {
        if (mode != Mode.LIT) {
            light(Why.COMMAND);
        } else if (!waiting) {
            send(true);
            port.changed();
        }
    }

    /** 사용자가 폰 화면을 만졌다 */
    public void touched() { touchedAt = port.now(); }

    /** 저절로 끄기의 설정이 바뀌었다: 지금부터 센다 */
    public void autoChanged() {
        busyAt = port.now();
        look();
    }

    /**
     * 안드로이드가 폰 화면을 껐다가 다시 켰다고 한다. 패널이 켜졌다는 뜻은 아니다: 꺼지는 그림이 도는 사이(0.4초) 깨어나면 안드로이드는 패널에
     * 손대지 않는다. 그래서 켜졌다는 확인({@link #display} 도 확인이다)이 없으면 바로 다시 부탁한다.
     */
    public void cycled() {
        look();
        if (mode != Mode.LIT || !maybeOff || waiting) return;
        send(true);
        look();
    }

    /**
     * 안드로이드가 아는 폰 화면의 전원 ({@code Display.getState}). 방송과 달리 꺼지는 그림이 끝나 전원을 정말 내릴 때 바뀌고, 다시 올릴 때 SF 에도
     * 켜라고 한다. 그래서 내렸다 올린 것은 패널이 켜졌다는 확인이다: 셸이 모두 죽어 물을 데가 없을 때 쓴다.
     *
     * @param on 켜짐
     */
    public void display(boolean on) {
        if (on == !androidOff) return;
        androidOff = !on;
        if (!on) return;
        androidLit = asked && !offOut;
        busyAt = port.now();   // 사람이 막 켰다: 저절로 끄기는 지금부터 센다
        look();
    }

    /**
     * 패널 부탁의 답.
     *
     * @param n 부탁의 번호. 마지막 부탁의 것이 아니면 버린다
     * @param r 답
     */
    public void answer(int n, Panel r) {
        if (n == offAsk) offOut = false;
        if (n != ask || !waiting) return;
        waiting = false;
        if (asked) {
            // 상주가 켜지 못했다고 하거나 꺼짐이 적혀 있으면, 켜졌다고 알고 있었어도 꺼져 있는 것이다
            maybeOff |= r == Panel.UNKNOWN || darkOnFile();
            if (r == Panel.DONE || r == Panel.LIT) lit();
            else if (maybeOff) failed(r);
            // 상주가 보고도 켜졌다고 하지 못했다: 안드로이드의 소식보다 이것이 맞다
            if (r == Panel.UNKNOWN) androidLit = false;
        } else {
            port.log("패널 끄기 → " + r);
            if (mode == Mode.DIM) {
                if (r == Panel.DONE) mode = Mode.OFF;
                else dimWhy = r;
            }
            maybeOff = wasMaybeOff || r == Panel.DONE || r == Panel.UNKNOWN;
            if (maybeOff && r != Panel.DONE) send(true);
        }
        port.changed();
        look();
    }

    /** 지금의 폰을 보고 할 일을 한다: 무엇이든 바뀌었을 때와 {@link Port#lookIn} 의 때에 */
    public void look() {
        Facts f = facts();
        long now = port.now();
        if (mode != Mode.LIT) {
            Why why = why(f);
            if (why != Why.HIDDEN) awaySince = -1;
            else if (awaySince < 0) awaySince = now;
            long stay = awaySince < 0 ? 0 : AWAY_MS - (now - awaySince);
            if (stay > 0) why = null;
            if (why == null && mode == Mode.OFF) why = unsure(f.bar(), now) ? Why.UNSURE : guard(now);
            if (why != null) {
                light(why);
                return;
            }
            again(now);
            port.lookIn(stay > 0 ? stay : DARK_LOOK_MS);
            return;
        }
        if (maybeOff && androidLit && !waiting && !guarded(now)) {
            port.log("안드로이드가 폰 화면을 껐다 켬: 켜짐으로 봄");
            provenAt = now;
            lit();
            port.changed();
        }
        if (maybeOff) {
            if (now - litAt >= BRIGHT_MS) bright();
            again(now);
            port.lookIn(AGAIN_MS);
            return;
        }
        auto(f, now);
    }

    // ================= 끄기 =================
    private void auto(Facts f, long now) {
        int minutes = port.autoMinutes();
        No no = refusal(f);
        if (minutes <= 0 || no != null) {
            // 자리 잡기와 통화는 끝났다는 소식이 오지 않을 수 있어 다시 본다. 나머지는 바뀔 때 불린다
            port.lookIn(minutes > 0 && (no == No.SETTLING || no == No.CALL) ? SETTLE_LOOK_MS : -1);
            return;
        }
        long due = Math.max(touchedAt, Math.max(litAt, busyAt)) + minutes * MINUTE_MS;
        if (now >= due) darken("저절로 " + minutes + "분", f);
        else port.lookIn(due - now);
    }

    private void darken(String why, Facts f) {
        port.log("폰 화면 끄기: " + why + (f.bar() != null ? " (어둡게만: " + f.bar() + ")" : ""));
        mode = Mode.DIM;
        dimWhy = f.bar();
        dimmed = true;
        port.cover(true);
        port.dim(true);
        fails = 0;
        unsureSince = awaySince = -1;
        if (f.bar() == null) {
            wasMaybeOff = maybeOff;
            maybeOff = true;
            send(false);
        }
        port.changed();
        port.lookIn(DARK_LOOK_MS);
    }

    private No refusal(Facts f) {
        if (f.monitor() < 0) return No.NO_MONITOR;
        if (f.phoneIsMonitor()) return No.PHONE_IS_MONITOR;
        if (f.call()) return No.CALL;
        if (f.asking()) return No.ASKING;
        if (!f.front()) return No.NOT_IN_FRONT;
        return !f.settled() || port.now() - monitorSince < SETTLE_MS ? No.SETTLING : null;
    }

    /** 지금의 폰을 읽고, 모니터가 바뀐 때와 끌 수 없던 마지막 때를 적어 둔다 */
    private Facts facts() {
        Facts f = port.facts();
        long now = port.now();
        if (f.monitor() != monitor) {
            monitor = f.monitor();
            monitorSince = now;
            // 어두운 동안 모니터가 바뀌었으면 새 모니터의 경주·판정이다
            if (mode != Mode.LIT) light(Why.MONITOR);
        }
        boolean can = refusal(f) == null;
        if (!can || !free) busyAt = now;
        free = can;
        return f;
    }

    // ================= 켜기 =================
    /** 상태 파일에 꺼짐이 남아 있다. 폰을 다시 켜기 전에 적은 것(앞날의 시각)은 세지 않는다 */
    private boolean darkOnFile() {
        PanelState s = port.guard();
        return s != null && s.dark() && s.at() <= port.now() && s.at() > provenAt;
    }

    /** 지킴이가 살아 꺼짐을 적고 있다: 켜지면 지킴이가 보고 적는다 */
    private boolean guarded(long now) {
        PanelState s = port.guard();
        return s != null && s.dark() && s.fresh(now);
    }

    /** 켤 길이 없거나, 있는지 모르는 것이 이어졌다 */
    private boolean unsure(Panel bar, long now) {
        if (bar == null) unsureSince = -1;
        else if (unsureSince < 0) unsureSince = now;
        return bar == Panel.USB_OFF || bar != null && now - unsureSince >= UNSURE_MS;
    }

    private static Why why(Facts f) {
        if (f.monitor() < 0) return Why.MONITOR;
        if (f.phoneIsMonitor()) return Why.PHONE_IS_MONITOR;
        if (f.call()) return Why.CALL;
        if (f.asking()) return Why.ASKING;
        return f.front() ? null : Why.HIDDEN;
    }

    /** 지킴이의 소식으로 켤 까닭. 다른 것이 패널을 자꾸 켜서 그만둔 것이면 어둡게로 남는다 */
    private Why guard(long now) {
        PanelState s = port.guard();
        if (s == null || s.dark() && !s.fresh(now)) return Why.GUARD_LOST;
        if (s.dark()) return null;
        maybeOff = false;
        if (!s.why().equals("relit")) return Why.GUARD;
        mode = Mode.DIM;
        dimWhy = Panel.LIT;
        port.changed();
        return null;
    }

    private void send(boolean on) {
        ask++;
        asked = on;
        waiting = true;
        if (!on) {
            offAsk = ask;
            offOut = true;
            androidLit = false;
        }
        port.panel(ask, on);
    }

    private void again(long now) {
        if (maybeOff && mode != Mode.OFF && !waiting && asked && now >= againAt) send(true);
    }

    private void failed(Panel r) {
        fails++;
        againAt = port.now() + Math.min(AGAIN_MS << Math.min(fails - 1, 10), AGAIN_MAX_MS);
        port.log("패널 켜기 → " + r + " (" + fails + "번째)");
        if (fails == STUCK) port.stuck();
    }

    private void lit() {
        maybeOff = false;
        fails = 0;
        if (mode == Mode.LIT) bright();
    }

    private void bright() {
        if (!dimmed) return;
        dimmed = false;
        port.dim(false);
    }
}
