package io.github.gjaku1031.pocketop.monitorapp;

/**
 * 모니터 앱: 모니터 화면에 지금 떠 있는 것 (GLOSSARY). 우분투 데스크탑과 문라이트다 (ADR-0031 결정 1).
 * 지금 값과 바꾸기는 모니터 앱 module {@link MonitorApps}, 앱마다의 켜고 끄기·입력은 그 adapter
 * ({@link DesktopApp}·{@link MoonlightApp}).
 * 데스크탑을 보일 수 없는 동안(뜨는 중·깨짐·Pocketop 이 내림)은 모니터 앱이 데스크탑인 채 모니터 안내가 덮는다 ({@link MonitorNotice})
 */
public enum MonitorApp {
    /** 데스크탑 타일: 게스트 KDE Plasma (처음 값) */
    DESKTOP("ubuntu"),
    /** 문라이트: 스트림 PC 의 화면을 모니터 전체에 (ADR-0016). 컴포지터를 거치지 않는다 */
    MOONLIGHT("moonlight");

    /** 디버그 인텐트(gui "app <id>", 폰 관문 RESTORE_APP)가 쓰는 이름 */
    public final String id;

    MonitorApp(String id) { this.id = id; }

    /**
     * 이름으로 찾는다.
     *
     * @param id {@link #id} 값 ("ubuntu"·"moonlight")
     * @return 그 앱. 없거나 모르는 이름이면 null (열지 않는다)
     */
    public static MonitorApp of(String id) {
        for (MonitorApp a : values()) if (a.id.equals(id)) return a;
        return null;
    }
}
