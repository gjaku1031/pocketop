package io.github.gjaku1031.pocketop.guest;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;

/**
 * 우분투 설치({@link GuestInstall})가 안드로이드에 묻고 시키는 것. 앱에서는 {@link AndroidInstallPort}, 시험은 가짜로 갈아 끼워 폰 없이 일의 차례를 본다.
 * 파일과 설정 저장소는 앱 Context 에서 바로 얻으므로 여기 없다
 */
interface InstallPort {
    /** @return 인터넷에 닿는 망이 있다 */
    boolean online();

    /** @return 받는 양을 세는 망이다 (모바일 데이터 등). 모르면 true */
    boolean metered();

    /** @return 이 판의 앱이 깔린 때 (밀리초). 모르면 0 */
    long installedAt();

    /**
     * @param path APK assets 안의 경로
     * @return 그 파일. 부른 쪽이 닫는다
     * @throws IOException 없거나 읽지 못한다
     */
    InputStream asset(String path) throws IOException;

    /**
     * @param argv 스크립트의 절대 게스트 경로와 넘길 인자
     * @return 그것을 우분투의 bash 로 돌릴 준비가 된 것. 아직 띄우지 않았다
     */
    ProcessBuilder script(String... argv);

    /**
     * @param packed 폰 쪽 경로의 .zst 파일
     * @return 그것을 우분투의 zstd 로 풀어 표준 출력으로 낼 준비가 된 것. 아직 띄우지 않았다
     */
    ProcessBuilder unzstd(File packed);

    /** @return 영상 하드웨어 해독이 켜져 있고 이 폰에서 된다 ({@link VideoDecode#on}) */
    boolean videoDecode();

    /**
     * 기한이 없다: 듣는 쪽이 멈춰 대기 줄이 차면 돌아오지 않는다 ({@link VideoDecodeLink} 로 부른다).
     *
     * @param socket 폰 쪽 경로의 유닉스 소켓
     * @return 듣는 프로그램이 있어 지금 이어진다
     */
    boolean connects(File socket);

    /** @return 데스크톱이 지금 돌고 있다. /proc 을 훑으므로 뒷 스레드에서 */
    boolean desktopRunning();

    /** @return 잠든 동안에도 가는 시계 (밀리초) */
    long now();

    /** @param ms 부른 스레드를 재울 시간 (밀리초) */
    void sleep(long ms);

    /**
     * @param r 메인 스레드에서 할 일
     * @param ms 지금부터 뒤로 미룰 시간 (밀리초). 폰이 잠든 동안은 가지 않는다
     */
    void later(Runnable r, long ms);

    /**
     * @param r 새 스레드에서 바로 할 일
     * @param name 스레드 이름 (15바이트까지만 보인다)
     */
    void thread(Runnable r, String name);
}
