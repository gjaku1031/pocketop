package io.github.gjaku1031.pocketop.update;

import java.util.function.IntConsumer;

/**
 * {@link Updater} 의 APK 설치 seam: 깔린 번호·설치 주체, 설치 세션 열기·써 넣기·커밋, 버리기.
 * 세션 결과는 이 seam 을 지나지 않는다: 시스템 → {@link InstallResultReceiver} → {@link SystemInstaller#result}
 * → {@link Updater#onInstallResult} 로 바로 간다.
 * 운영은 {@link SystemInstaller} (PackageInstaller), 테스트는 가짜 (#79).
 */
interface ApkInstaller {
    /** 깔린 Deck: versionCode(모르면 0)와 Deck 자신이 깔았는지 */
    Installed installed();

    /**
     * r 의 받아 둔 APK 로 설치 세션을 만들어 써 넣고 시스템에 보낸다 (뒷 스레드).
     * 결과가 commit 직후에 올 수 있으므로 commit 바로 전에 committing 에 세션 번호를 준다.
     * 써 넣다 실패하면 세션은 스스로 버리고 던진다 (committing 은 불리지 않음).
     */
    void install(Release r, IntConsumer committing) throws Exception;

    /** 세션을 버린다. 이미 끝난 세션이면 조용히 넘어간다 */
    void abandon(int session);
}
