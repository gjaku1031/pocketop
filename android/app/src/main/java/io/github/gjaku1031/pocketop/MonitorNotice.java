package io.github.gjaku1031.pocketop;

/**
 * 모니터 안내 (GLOSSARY): 모니터 앱이 데스크탑인데 데스크탑을 보일 수 없을 때 모니터에 띄우는 한 화면 (ADR-0031 결정 3, #412 ②).
 * 무엇을 보일지 한 곳에서 정한다. 순수 판정이다 (단위 테스트). 상태를 모으는 곳은 {@code MonitorPresentation.applyIdle}, 그리는 것은 {@code IdleView}.
 * <p>
 * 차례가 규칙이다: 우분투가 없으면 데스크탑을 물을 것도 없고, 데스크탑이 깔리지 않았으면 띄우는 중일 수 없다.
 * 백업·다시 설치처럼 Deck 이 일부러 내린 동안(hold)은 그 까닭이 먼저다.
 */
final class MonitorNotice {
    /** '띄우는 중'이 이보다 길면 깨짐 (c) 으로 본다 (ms, #412 기술 결정 3c) */
    static final long STARTING_LIMIT_MS = 90_000;

    enum Kind {
        /** 안내 없음: 데스크탑이 보인다 */
        NONE,
        /** 데스크탑 띄우는 중 (검은 바탕, 가운데 작은 글과 진행 표시) */
        STARTING,
        /** Deck 이 일부러 내린 동안: 백업·다시 설치, 데스크탑 끄기 */
        HELD,
        /** (a) 우분투가 없거나 1단계가 끊김: adb 로 */
        NO_UBUNTU,
        /** (b) 우분투는 있는데 데스크탑이 깔리지 않음: Claude 에게 */
        NO_DESKTOP,
        /** (c) 깔렸는데 뜨지 않음: 90초를 넘거나 1분 안에 3번 죽음 */
        FAILED,
        /** 데스크탑은 떴고 게스트 Chrome 을 앞으로 가져오는 중 (#355) */
        CHROME
    }

    /** 안내 하나를 정할 때의 상태 */
    static final class State {
        /** 우분투가 없음 / 1단계가 끊김 */
        boolean noUbuntu, ubuntuInterrupted;
        /** 데스크탑을 띄울 수 있게 깔렸다 ({@code GuestState.desktopUsable}) */
        boolean desktopInstalled;
        /** Deck 이 일부러 데스크탑을 내린 까닭 (없으면 null)과 그 아래 글 (null 이면 {@link #HELD_HINT}) */
        String held, heldHint;
        /** 게스트 데스크탑이 떴다 (중첩 KWin 이 받는다) */
        boolean desktopUp;
        /** 컴포지터가 다시 띄우기를 그만뒀다 (1분 안에 3번 죽음) */
        boolean gaveUp;
        /** 띄우기 시작한 뒤 흐른 시간 (ms) */
        long startingMs;
        /** 게스트 Chrome 을 앞으로 가져오는 중 */
        boolean chromeStarting;
    }

    final Kind kind;
    /** 가운데 제목 한 줄과 그 아래 글 (줄바꿈으로 여러 줄) */
    final String title, message;

    private MonitorNotice(Kind kind, String title, String message) {
        this.kind = kind;
        this.title = title;
        this.message = message;
    }

    static final MonitorNotice NONE = new MonitorNotice(Kind.NONE, "", "");

    /** 진행 표시를 돌린다 (띄우는 중·Chrome 여는 중) */
    boolean progress() { return kind == Kind.STARTING || kind == Kind.CHROME; }

    static MonitorNotice of(State s) {
        if (s.held != null) return new MonitorNotice(Kind.HELD, s.held, s.heldHint != null ? s.heldHint : HELD_HINT);
        if (s.noUbuntu) return new MonitorNotice(Kind.NO_UBUNTU, "우분투가 없어요", ADB_HINT);
        if (s.ubuntuInterrupted) return new MonitorNotice(Kind.NO_UBUNTU, "우분투 설치가 끊겼어요", ADB_HINT);
        if (!s.desktopInstalled) return new MonitorNotice(Kind.NO_DESKTOP, "데스크탑이 깔리지 않았어요", CLAUDE_INSTALL_HINT);
        if (!s.desktopUp && (s.gaveUp || s.startingMs > STARTING_LIMIT_MS))
            return new MonitorNotice(Kind.FAILED, "데스크탑이 뜨지 않아요", s.gaveUp ? FAILED_CRASH_HINT : FAILED_SLOW_HINT);
        if (!s.desktopUp) return new MonitorNotice(Kind.STARTING, "데스크탑 띄우는 중", "");
        if (s.chromeStarting) return new MonitorNotice(Kind.CHROME, "Chrome 여는 중", "");
        return NONE;
    }

    /** 데스크탑을 다시 띄울 때 */
    static final String HELD_HINT = "끝나면 데스크탑을 다시 띄워요";
    /** 데스크탑 끄기 뒤의 까닭 (폰 데스크탑 페이지 타일·디버그 gui quit) */
    static final String QUIT = "데스크탑 꺼짐";
    static final String QUIT_HINT = "폰의 우분투 데스크탑 타일로 다시 띄워요";
    static final String ADB_HINT = "개발 PC 에서 adb 로 설치하세요 — gui \"guest base\" 뒤 gui \"guest desktop\"\n그동안은 폰 터미널을 쓰세요";
    static final String CLAUDE_INSTALL_HINT = "폰 터미널에서 Claude 에게 '데스크탑 설치해 줘' 라고 하세요";
    static final String FAILED_CRASH_HINT = "1분 안에 세 번 꺼졌어요. 폰 터미널에서 Claude 에게 '데스크탑 로그 보고 고쳐 줘' 라고 하세요";
    static final String FAILED_SLOW_HINT = "90초가 지났어요. 폰 터미널에서 Claude 에게 '데스크탑 로그 보고 고쳐 줘' 라고 하세요";

    @Override public String toString() { return kind == Kind.NONE ? "없음" : kind + " " + title; }
}
