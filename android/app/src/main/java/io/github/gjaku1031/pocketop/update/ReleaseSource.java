package io.github.gjaku1031.pocketop.update;

/**
 * {@link Updater} 의 릴리스 읽기 seam: 최신 릴리스, APK 받기, 받아 둔 APK.
 * 운영은 {@link GitHubSource} (공개 GitHub Release + 앱 캐시), 테스트는 가짜.
 * "뒷 스레드" 라고 적힌 것은 네트워크·파일을 쓰므로 메인 스레드에서 부르지 않는다.
 */
interface ReleaseSource {
    /**
     * 고른 채널의 최신 릴리스를 읽는다 (뒷 스레드).
     *
     * @return 최신 릴리스
     * @throws Exception 읽지 못했다 (보통 {@link UpdateFailure})
     */
    Release latest() throws Exception;

    /**
     * 옛 APK 를 지우고 r 의 APK 를 받아 이 앱의 그 번호·같은 서명인지 확인한다. 실패하면 받던 파일은 지운다 (뒷 스레드).
     *
     * @param r        받을 릴리스
     * @param progress 진행을 받을 곳
     * @throws Exception 받지 못했거나 확인에 실패했다
     */
    void fetchApk(Release r, GitHubReleases.Progress progress) throws Exception;

    /**
     * r 의 APK 가 캐시에 그대로 있는지.
     *
     * @param r 릴리스
     * @return 있으면 true
     */
    boolean hasApk(Release r);

    /** 받아 둔 APK 를 모두 지운다 */
    void clearApks();
}
