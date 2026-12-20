package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.headline.PhoneHeadline;

/**
 * 명령이 닿는 폰 화면 (docs/layers.md 꼴 4). 명령은 화면을 모르고 이 포트만 안다: 화면 층({@code screen.ScreenFeatures})이 구현해
 * 앱({@link PocketopCommands.Host#commandScreen})을 거쳐 넘긴다. 화면(Activity)이 없어도 이 포트는 있고, 그때 화면에 매인 일은 하지 않는다.
 * {@link #fontReadable} 밖의 것은 메인 스레드에서만 부른다 ({@link #ports} 의 포트는 스스로 메인 스레드로 넘긴다).
 */
public interface CommandScreen {
    /** @return 폰 화면의 기능에 닿는 명령의 포트 묶음 (명령 표에 넣는다) */
    ScreenPorts ports();

    /** @return 지금 화면(Activity)이 세션에 붙어 있다 */
    boolean open();

    /**
     * 화면의 머리줄에 잠깐 알린다. 화면이 없으면 버린다.
     *
     * @param kind 안내·경고
     * @param text 알릴 글
     */
    void toast(PhoneHeadline.Toast kind, String text);

    /** 종료 타일과 같은 길로 끈다. 화면이 없으면 끌 길이 없어 그대로 둔다 */
    void quitPocketop();

    /** @return 모니터 앱(데스크탑·문라이트)이 열려 있다. 화면이 없으면 컴포지터도 놓아 열린 것이 없다 */
    boolean monitorOpen();

    /**
     * 받은 글꼴 파일을 터미널이 그릴 수 있는지 (화면이 쓰는 글꼴 짜기와 같은 길로 본다). 아무 스레드에서나.
     *
     * @param f 글꼴 파일
     * @return 읽고 글꼴로 짤 수 있다
     */
    boolean fontReadable(java.io.File f);
}
