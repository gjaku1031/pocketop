package io.github.gjaku1031.pocketop.update;

import java.time.Instant;

/**
 * {@link Updater} 의 릴리스 읽기 seam: 토큰(있으면 쓴다), 최신 릴리스, APK 받기, 받아 둔 APK.
 * 운영은 {@link GitHubSource} (GitHub + Keystore 토큰 + 앱 캐시), 테스트는 가짜 (#79).
 * "뒷 스레드" 라고 적힌 것은 네트워크·Keystore·파일을 쓰므로 메인 스레드에서 부르지 않는다.
 */
interface ReleaseSource {
    /** 저장된 토큰이 있는지 (풀어 보지 않는다, 메인 스레드용) */
    boolean hasToken();

    /** 토큰을 암호화해 저장한다 (뒷 스레드) */
    void saveToken(String token) throws Exception;

    void clearToken();

    /** 토큰이 있는데 저장소가 공개돼 쓰지 않는다 (마지막 확인에서 본 것) */
    boolean tokenUnneeded();

    /** 마지막 확인에서 본 토큰 만료 시각 (모르거나 토큰을 쓰지 않으면 null) */
    Instant tokenExpiry();

    /** 고른 채널의 최신 릴리스를 읽고, 토큰을 썼으면 만료 시각도 적어 둔다 (뒷 스레드) */
    Release latest() throws Exception;

    /** 옛 APK 를 지우고 r 의 APK 를 받아 이 앱의 그 번호·같은 서명인지 확인한다. 실패하면 받던 파일은 지운다 (뒷 스레드) */
    void fetchApk(Release r, GitHubReleases.Progress progress) throws Exception;

    /** r 의 APK 가 캐시에 그대로 있는지 */
    boolean hasApk(Release r);

    void clearApks();
}
