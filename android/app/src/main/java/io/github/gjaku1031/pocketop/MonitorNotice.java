package io.github.gjaku1031.pocketop;

import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 모니터 안내 (GLOSSARY): 모니터 앱이 데스크탑인데 데스크탑을 보일 수 없을 때 모니터에 띄우는 한 화면 (ADR-0031 결정 3, #412 ②).
 * 무엇을 보일지 한 곳에서 정한다. 순수 판정이다 (단위 테스트). 상태를 모으는 곳은 {@code MonitorPresentation.applyIdle}, 그리는 것은 {@code IdleView}.
 * <p>
 * 차례가 규칙이다: 우분투가 없으면 데스크탑을 물을 것도 없고, 데스크탑이 깔리지 않았으면 띄우는 중일 수 없다.
 * 백업·다시 설치처럼 Pocketop 이 일부러 내린 동안(hold)은 그 까닭이 먼저다.
 */
final class MonitorNotice {
    /** '띄우는 중'이 이보다 길면 깨짐 (c) 으로 본다 (ms, #412 기술 결정 3c) */
    static final long STARTING_LIMIT_MS = 90_000;

    enum Kind {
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
        /** (c) 깔렸는데 뜨지 않음: 90초를 넘거나 잇달아 끝남. 우분투 데스크탑 타일을 누르면 컴포지터째 다시 띄운다 (#114) */
        FAILED,
        /** 데스크탑은 떴고 게스트 브라우저를 앞으로 가져오는 중 (#355) */
        BROWSER,
        /** 확장의 프로그램이 아직 창을 띄우지 않았다 (#40) */
        PROGRAM
    }

    /** 안내 하나를 정할 때의 상태 */
    static final class State {
        /** 우분투가 없음 / 1단계가 끊김 / 설치 일이 도는 중 (앞의 둘이어도 아직 안 된 것뿐이다) */
        boolean noUbuntu, ubuntuInterrupted, installing;
        /** 데스크탑을 띄울 수 있게 깔렸다 ({@code GuestState.desktopUsable}) */
        boolean desktopInstalled;
        /** Pocketop 이 일부러 데스크탑을 내린 까닭 (없으면 null)과 그 아래 글 (null 이면 {@link #HELD_HINT}) */
        Integer held, heldHint;
        /** 게스트 데스크탑이 떴다 (중첩 KWin 이 받는다) */
        boolean desktopUp;
        /** 컴포지터가 다시 띄우기를 그만뒀다 (잇달아 끝남) */
        boolean gaveUp;
        /** 떠 있던 데스크탑이 스스로 끝났다 (#114): 열려 있던 프로그램이 닫혔다 */
        boolean lost;
        /** 띄우기 시작한 뒤 흐른 시간 (ms) */
        long startingMs;
        /** 게스트 브라우저를 앞으로 가져오는 중 */
        boolean browserStarting;
    }

    final Kind kind;
    /** 가운데 제목 한 줄과 그 아래 글 (줄바꿈으로 여러 줄) */
    final String title, message;
    /** 이 안내가 뜰 때 폰 화면에도 잠깐 알릴 한 줄 (#114). 없으면 null */
    final String phone;

    private MonitorNotice(Kind kind, String title, String message) { this(kind, title, message, null); }

    private MonitorNotice(Kind kind, String title, String message, String phone) {
        this.kind = kind;
        this.title = title;
        this.message = message;
        this.phone = phone;
    }

    static final MonitorNotice NONE = new MonitorNotice(Kind.NONE, "", "");

    /** 확장의 프로그램을 띄우는 중 (#40). name 은 그 타일의 이름 */
    static MonitorNotice program(String name) { return new MonitorNotice(Kind.PROGRAM, Texts.get(R.string.notice_program, name), ""); }

    /** 진행 표시를 돌린다 (띄우는 중·브라우저 여는 중) */
    boolean progress() { return kind == Kind.STARTING || kind == Kind.BROWSER || kind == Kind.PROGRAM; }

    static MonitorNotice of(State s) {
        if (s.held != null) return new MonitorNotice(Kind.HELD, Texts.get(s.held), Texts.get(s.heldHint != null ? s.heldHint : HELD_HINT));
        if (s.installing && (s.noUbuntu || s.ubuntuInterrupted)) return new MonitorNotice(Kind.NO_UBUNTU, Texts.get(R.string.notice_installing), Texts.get(R.string.notice_installing_hint));
        if (s.noUbuntu) return new MonitorNotice(Kind.NO_UBUNTU, Texts.get(R.string.notice_no_ubuntu), Texts.get(UBUNTU_HINT));
        if (s.ubuntuInterrupted) return new MonitorNotice(Kind.NO_UBUNTU, Texts.get(R.string.notice_interrupted), Texts.get(UBUNTU_HINT));
        if (!s.desktopInstalled) return new MonitorNotice(Kind.NO_DESKTOP, Texts.get(R.string.notice_no_desktop), Texts.get(DESKTOP_HINT));
        if (!s.desktopUp && (s.gaveUp || s.startingMs > STARTING_LIMIT_MS))
            return new MonitorNotice(Kind.FAILED, Texts.get(s.gaveUp ? R.string.notice_stopped : R.string.notice_failed),
                    (s.lost ? Texts.get(LOST_HINT) + "\n" : "") + Texts.get(s.gaveUp ? FAILED_CRASH_HINT : FAILED_SLOW_HINT),
                    Texts.get(R.string.notice_stopped_phone));
        if (!s.desktopUp && s.lost)
            return new MonitorNotice(Kind.STARTING, Texts.get(R.string.notice_restarting), Texts.get(LOST_HINT), Texts.get(R.string.notice_restarting_phone));
        if (!s.desktopUp) return new MonitorNotice(Kind.STARTING, Texts.get(R.string.notice_starting), "");
        if (s.browserStarting) return new MonitorNotice(Kind.BROWSER, Texts.get(R.string.notice_browser), "");
        return NONE;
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
