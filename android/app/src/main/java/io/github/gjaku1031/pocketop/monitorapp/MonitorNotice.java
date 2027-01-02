package io.github.gjaku1031.pocketop.monitorapp;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 모니터 안내 (GLOSSARY): 모니터 앱이 데스크탑인데 데스크탑을 보일 수 없을 때 모니터에 띄우는 한 화면 (ADR-0031 결정 3).
 * 무엇을 보일지 한 곳에서 정한다. 순수 판정이다 (단위 테스트). 상태를 모으는 곳은 {@code MonitorPresentation.applyIdle}, 그리는 것은 {@code IdleView}.
 * <p>
 * 차례가 규칙이다: 우분투가 없으면 데스크탑을 물을 것도 없고, 데스크탑이 깔리지 않았으면 띄우는 중일 수 없다.
 * 백업·다시 설치처럼 Pocketop 이 일부러 내린 동안(hold)은 그 까닭이 먼저다.
 */
public final class MonitorNotice {
    /** '띄우는 중'이 이보다 길면 오래 걸린다고 하고 다시 띄우는 법을 말한다 (ms). 우분투가 켜지거나 디스크를 살피는 동안은 기다리라고만 한다 */
    public static final long STARTING_LIMIT_MS = 90_000;
    /** 우분투가 켜지는 데 이보다 오래 걸리면 (ms) 멈춘 것으로 보고 껐다 켜라고 한다. 아무도 답하지 않는 가상 머신은 그 앞(5분)에 스스로 꺼진다 */
    static final long UBUNTU_LIMIT_MS = 330_000;

    /** 안내의 종류. (a)·(b)·(c) 는 깨짐의 세 갈래 */
    public enum Kind {
        /** 안내 없음: 데스크탑이 보인다 */
        NONE,
        /** 데스크탑 띄우는 중 (검은 바탕, 가운데 작은 글과 진행 표시) */
        STARTING,
        /** Pocketop 이 일부러 내린 동안: 백업·다시 설치, 데스크탑 끄기 */
        HELD,
        /** (a) 우분투가 없거나 1단계가 끊김: 설정 › 우분투로 */
        NO_UBUNTU,
        /** (b) 우분투는 있는데 데스크탑이 깔리지 않음: 설정 › 우분투로 */
        NO_DESKTOP,
        /** (c) 깔렸는데 뜨지 않음: 너무 오래 걸리거나, 잇달아 끝나거나, 켜지 못했거나, 우분투가 꺼짐. 우분투 데스크탑 타일을 누르면 컴포지터째 다시 띄운다 */
        FAILED,
        /** 데스크탑은 떴고 게스트 브라우저를 앞으로 가져오는 중 */
        BROWSER
    }

    /** 띄우는 중의 어디인지 */
    public enum Step {
        /** 우분투가 켜지고 있다 */
        UBUNTU(R.string.notice_step_ubuntu),
        /** 디스크를 살피거나 고친다: 오래 걸릴 수 있고, 도중에 끄면 상한다 */
        DISK(R.string.notice_step_disk),
        /** 우분투는 켜졌고 데스크탑을 띄운다 */
        DESKTOP(R.string.notice_step_desktop);

        final int text;

        Step(int text) { this.text = text; }
    }

    /** 안내 하나를 정할 때의 상태 */
    public static final class State {
        /** 우분투가 없음 / 1단계가 끊김 / 설치 일이 도는 중 (앞의 둘이어도 아직 안 된 것뿐이다) */
        public boolean noUbuntu, ubuntuInterrupted, installing;
        /** 멈춰 있는 설치. 없거나 이 판이 가리지 못하면 null */
        public io.github.gjaku1031.pocketop.guest.InstallCut cut;
        /** 데스크탑을 띄울 수 있게 깔렸다 ({@code GuestState.desktopUsable}) */
        public boolean desktopInstalled;
        /** Pocketop 이 일부러 데스크탑을 내린 까닭 (없으면 null)과 그 아래 글 (null 이면 {@link #HELD_HINT}) */
        Integer held, heldHint;
        /** 게스트 데스크탑이 떴다 (중첩 KWin 이 받는다) */
        public boolean desktopUp;
        /** 컴포지터가 띄우기를 그만뒀다. 아래의 셋이 아니면 잇달아 끝난 것이다 */
        public boolean gaveUp;
        /** 그만둔 까닭이 이 폰에서 켜져 있는 다른 Pocketop 이다 */
        public boolean otherApp;
        /** 그만둔 까닭이 누가 우분투를 끈 것이다 */
        public boolean ubuntuOff;
        /** 그만둔 까닭이 켜기에 모자란 폰의 메모리면 모자란 양 (MB). 아니면 0 */
        public int shortMb;
        /** 그만둔 까닭이 돌다가 모자라진 폰의 메모리다 */
        public boolean ranOut;
        /** 되풀이해 죽은 것이 아니라 띄우지 못했다 */
        public boolean failed;
        /** 떠 있던 데스크탑이 스스로 끝났다: 열려 있던 프로그램이 닫혔다 */
        public boolean lost;
        /** 띄우는 중의 어디인지. 모르면 null */
        public Step step;
        /** 우분투가 켜지지 못했거나 꺼진 까닭의 글. 모르거나 우분투가 도는 중이면 null */
        public String why;
        /** {@link #why} 일 때 할 일의 글과 타일의 글 ({@code R.string}). 따로 없으면 0 */
        public int whyTodo, whyTile;
        /** 디스크를 읽거나 고치지 못해 우분투가 켜지다 말았다 */
        public boolean diskBroken;
        /** 띄우기 시작한 뒤, {@link #step} 을 알면 그 단계가 된 뒤 흐른 시간 (ms) */
        public long startingMs;
        /** 게스트 브라우저를 앞으로 가져오는 중 */
        public boolean browserStarting;
    }

    public final Kind kind;
    /** 가운데 제목 한 줄과 그 아래 글 (줄바꿈으로 여러 줄) */
    public final String title, message;
    /** 이 안내가 뜰 때 폰 화면에도 잠깐 알릴 한 줄. 없으면 null */
    public final String phone;
    /** {@link Kind#FAILED} 일 때 폰의 우분투 데스크탑 타일에 적을 글 ({@code R.string}) */
    final int tile;
    /** 상태가 그대로여도 이만큼 (ms) 뒤에 다시 정해야 한다. 아니면 0 */
    public final long recheckMs;

    private MonitorNotice(Kind kind, String title, String message) { this(kind, title, message, null); }

    private MonitorNotice(Kind kind, String title, String message, String phone) { this(kind, title, message, phone, R.string.home_desktop_failed); }

    private MonitorNotice(Kind kind, String title, String message, String phone, int tile) { this(kind, title, message, phone, tile, 0); }

    private MonitorNotice(Kind kind, String title, String message, String phone, int tile, long recheckMs) {
        this.recheckMs = recheckMs;
        this.tile = tile;
        this.kind = kind;
        this.title = title;
        this.message = message;
        this.phone = phone;
    }

    static final MonitorNotice NONE = new MonitorNotice(Kind.NONE, "", "");

    /**
     * 진행 표시를 돌릴지.
     *
     * @return 띄우는 중·브라우저 여는 중이면 true
     */
    public boolean progress() { return kind == Kind.STARTING || kind == Kind.BROWSER; }

    static MonitorNotice of(State s) {
        if (s.held != null) return new MonitorNotice(Kind.HELD, Texts.get(s.held), Texts.get(s.heldHint != null ? s.heldHint : HELD_HINT));
        if (s.installing && (s.noUbuntu || s.ubuntuInterrupted)) return new MonitorNotice(Kind.NO_UBUNTU, Texts.get(R.string.notice_installing), Texts.get(R.string.notice_installing_hint));
        if (s.noUbuntu) return new MonitorNotice(Kind.NO_UBUNTU, Texts.get(R.string.notice_no_ubuntu), Texts.get(UBUNTU_HINT));
        if (s.ubuntuInterrupted) return new MonitorNotice(Kind.NO_UBUNTU, s.cut == null ? Texts.get(R.string.notice_interrupted) : s.cut.title(), cutHint(s.cut));
        if (!s.desktopInstalled) return new MonitorNotice(Kind.NO_DESKTOP, Texts.get(R.string.notice_no_desktop), Texts.get(DESKTOP_HINT));
        if (!s.desktopUp && s.otherApp)
            return new MonitorNotice(Kind.FAILED, Texts.get(R.string.notice_other_app), Texts.get(R.string.notice_other_app_hint), Texts.get(R.string.notice_other_app));
        if (!s.desktopUp && s.shortMb > 0)
            return new MonitorNotice(Kind.FAILED, Texts.get(R.string.notice_no_room), Texts.get(R.string.notice_no_room_hint, s.shortMb), Texts.get(R.string.notice_no_room_phone, s.shortMb), R.string.home_desktop_no_room);
        if (!s.desktopUp && s.ranOut)
            return new MonitorNotice(Kind.FAILED, Texts.get(R.string.notice_ran_out), Texts.get(LOST_HINT) + "\n" + Texts.get(QUIT_HINT), Texts.get(R.string.notice_ran_out), R.string.home_desktop_no_room);
        if (!s.desktopUp && s.diskBroken)
            return new MonitorNotice(Kind.FAILED, Texts.get(R.string.notice_disk_broken), Texts.get(R.string.notice_reopen_hint), Texts.get(R.string.notice_disk_broken), R.string.home_desktop_disk);
        if (!s.desktopUp && s.ubuntuOff) return new MonitorNotice(Kind.FAILED, Texts.get(R.string.notice_ubuntu_off), s.why == null ? Texts.get(QUIT_HINT) : why(s), s.why, tile(s));
        if (!s.desktopUp && s.gaveUp)
            return new MonitorNotice(Kind.FAILED, Texts.get(s.failed ? R.string.notice_failed : R.string.notice_stopped),
                    lost(s) + (s.why == null ? Texts.get(FAILED_CRASH_HINT) : why(s)), s.why == null ? Texts.get(R.string.notice_stopped_phone) : s.why, tile(s));
        if (!s.desktopUp) return starting(s);
        if (s.browserStarting) return new MonitorNotice(Kind.BROWSER, Texts.get(R.string.notice_browser), "");
        return NONE;
    }

    private static MonitorNotice starting(State s) {
        boolean slow = s.startingMs > STARTING_LIMIT_MS, booting = s.step == Step.UBUNTU || s.step == Step.DISK;
        if (s.step == Step.UBUNTU && s.startingMs > UBUNTU_LIMIT_MS)
            return new MonitorNotice(Kind.FAILED, Texts.get(R.string.notice_ubuntu_stuck), lost(s) + Texts.get(R.string.notice_reopen_hint), Texts.get(R.string.notice_ubuntu_stuck), R.string.home_desktop_stuck);
        if (slow && !booting)
            return new MonitorNotice(Kind.FAILED, Texts.get(R.string.notice_slow), lost(s) + Texts.get(FAILED_SLOW_HINT), Texts.get(R.string.notice_slow_phone), R.string.home_desktop_slow);
        int title = slow ? R.string.notice_slow : s.lost ? R.string.notice_restarting : R.string.notice_starting;
        return new MonitorNotice(Kind.STARTING, Texts.get(title), (lost(s) + (s.step == null ? "" : Texts.get(s.step.text))).trim(),
                s.lost ? Texts.get(R.string.notice_restarting_phone) : null, R.string.home_desktop_failed,
                !slow ? Math.max(1000, STARTING_LIMIT_MS - s.startingMs + 500) : s.step == Step.UBUNTU ? Math.max(1000, UBUNTU_LIMIT_MS - s.startingMs + 500) : 0);
    }

    private static String lost(State s) { return s.lost ? Texts.get(LOST_HINT) + "\n" : ""; }

    private static String why(State s) { return s.why + (s.whyTodo == 0 ? "" : "\n" + Texts.get(s.whyTodo)); }

    private static int tile(State s) { return s.whyTile == 0 ? R.string.home_desktop_failed : s.whyTile; }

    /**
     * 우분투 데스크탑 타일에도 같은 것이 보이는지.
     *
     * @param o 앞의 안내. 없으면 null
     * @return 종류나 타일의 글이 다르면 false
     */
    public boolean sameTile(MonitorNotice o) { return o != null && kind == o.kind && tile == o.tile; }

    private static String cutHint(io.github.gjaku1031.pocketop.guest.InstallCut c) {
        if (c == null) return Texts.get(UBUNTU_HINT);
        return (c.note().isEmpty() ? "" : c.note() + "\n") + (c.stopped() ? Texts.get(R.string.cut_todo_monitor) : c.todo());
    }

    /** 데스크탑을 다시 띄울 때 */
    static final int HELD_HINT = R.string.notice_held_hint;
    /** 데스크탑 끄기 뒤의 까닭 (폰 데스크탑 페이지 타일·디버그 gui quit) */
    static final int QUIT = R.string.notice_quit;
    static final int QUIT_HINT = R.string.notice_quit_hint;
    static final int UBUNTU_HINT = R.string.notice_ubuntu_hint;
    static final int DESKTOP_HINT = R.string.notice_desktop_hint;
    static final int LOST_HINT = R.string.notice_lost_hint;
    static final int FAILED_CRASH_HINT = R.string.notice_crash_hint;
    static final int FAILED_SLOW_HINT = R.string.notice_slow_hint;

    @NotShown("로그와 디버그 인텐트의 답")
    @Override public String toString() { return kind == Kind.NONE ? "없음" : kind + " " + title; }
}
