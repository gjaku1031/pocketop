package io.github.gjaku1031.pocketop;

/**
 * 모니터 앱: 모니터 화면에 지금 떠 있는 것 (GLOSSARY). 우분투 데스크탑과 문라이트 (ADR-0031 결정 1), 확장이 띄운 프로그램이다 (#40).
 * 지금 값과 바꾸기는 모니터 앱 module {@link MonitorApps}, 앱마다의 켜고 끄기·입력은 그 adapter
 * ({@link DesktopApp}·{@link MoonlightApp}·{@link ProgramApp}).
 * 데스크탑을 보일 수 없는 동안(뜨는 중·깨짐·Pocketop 이 내림)은 모니터 앱이 데스크탑인 채 모니터 안내가 덮는다 ({@link MonitorNotice})
 */
enum MonitorApp {
    /** 데스크탑 타일: 게스트 KDE Plasma (처음 값) */
    DESKTOP("ubuntu"),
    /** 문라이트: 스트림 PC 의 화면을 모니터 전체에 (ADR-0016). 컴포지터를 거치지 않는다 */
    MOONLIGHT("moonlight"),
    /** 확장의 프로그램 (#40): 데스크탑 없이 게스트 프로그램 하나가 모니터를 채운다. 어느 것인지는 {@link MonitorPrograms} */
    PROGRAM("program");

    /** 디버그 인텐트(gui "app <id>", 폰 관문 RESTORE_APP)가 쓰는 이름 */
    final String id;

    MonitorApp(String id) { this.id = id; }

    /**
     * 없앤 모니터 앱의 옛 이름: 브라우저 타일(#153)과 모니터 터미널(#412 ②). 옛 도구·기록(폰 관문 RESTORE_APP 등)이 보내면
     * 데스크탑으로 연다 (ADR-0031 결정 1)
     */
    static final String OLD_BROWSER = "browser", OLD_TERMINAL = "terminal";

    /** 이름으로 찾는다. 옛 이름(terminal·browser)은 데스크탑, 없거나 모르는 이름이면 null (열지 않는다). 확장의 프로그램은 이름만으로 열 수 없다 */
    static MonitorApp of(String id) {
        if (OLD_BROWSER.equals(id) || OLD_TERMINAL.equals(id)) return DESKTOP;
        for (MonitorApp a : values()) if (a != PROGRAM && a.id.equals(id)) return a;
        return null;
    }
}
