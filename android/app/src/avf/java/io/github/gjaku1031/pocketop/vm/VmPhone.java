package io.github.gjaku1031.pocketop.vm;

import io.github.gjaku1031.pocketop.text.GuestLanguage;

import java.io.File;

/** 가상 머신을 켜기 전과 도는 동안 살피는 폰의 사정. 폰에서는 {@link AndroidVmPhone} */
interface VmPhone {
    /** @return 이 폰이나 이 프로세스에서 지금 켤 수 없는 까닭. 켤 수 있으면 null */
    VmWhy refusal();

    /** @return 줄 수 있는 가장 큰 메모리 (MB, {@link Chip}) */
    int limitMb();

    /** @return 폰이 지금 쓰는 네트워크 */
    Net net();

    /** @return 우분투를 깔 때 정할 언어 ({@code ko_KR.UTF-8}). 켤 때마다 묻는다: 설치 가이드에서 방금 바꿨을 수 있다 */
    default String lang() { return GuestLanguage.lang(); }

    /** @return 폰의 코어 수 */
    int cores();

    /** @return 앱들이 더 쓸 수 있는 폰의 메모리 (MB) */
    long availableMb();

    /** @return 폰의 스왑(zram)에 남은 자리 (MB). 알 수 없으면 -1 */
    default long zramFreeMb() { return -1; }

    /** @return 안드로이드가 이 앱의 메모리에 건 한도 (MB, {@link SwapPlan#APP_MB}). 없으면 {@link Integer#MAX_VALUE} */
    default int appLimitMb() { return Integer.MAX_VALUE; }

    /** @return 폰의 메모리 쪽의 크기 (바이트) */
    default int pageBytes() { return SwapPlan.PAGE_BYTES; }

    /** @return 폰의 메모리의 몫들. 기록과 켤 때의 셈에 쓴다 */
    default PhoneMemory memory() { return PhoneMemory.NONE; }

    /**
     * 폰에서 쉬는 앱들을 정리해 달라고 부탁한다. 바로 돌아오고, 다 하면 {@link VmEngine#roomMade} 로 온다. 보이는 앱, 소리를 내는 앱, 알림을 띄우고 도는 앱은 남는다.
     *
     * @return 부탁할 곳이 있다
     */
    default boolean makeRoom() { return false; }

    /** @return 폰이 움직이지 못하게 붙잡은 메모리 (MB): 가상 머신이 만진 것이 든다. 이 폰이 읽게 해 주지 않으면 -1 */
    default long pinnedMb() { return -1; }

    /**
     * 잡아서 넘긴 뜻밖의 예외를 문제 보고가 볼 곳에 남긴다.
     *
     * @param e 예외
     */
    default void caught(Throwable e) { }

    /** @return 데스크탑 전용 모드가 다른 앱을 껐다: 우분투에 정해진 크기보다 더 줄 수 있다 */
    default boolean cleared() { return false; }

    /**
     * 저장 공간.
     *
     * @param dir 볼 폴더
     * @return 앱이 더 쓸 수 있는 자리 (MB)
     */
    long freeMb(File dir);

    /**
     * 폰의 시각과, 폰이 깨어 있던 시간의 차이 (ms). 폰의 시각을 바꾸거나 폰이 자고 나면 달라지고, 그 밖에는 그대로다.
     *
     * @return 차이. 크기에는 뜻이 없다
     */
    default long clock() { return System.currentTimeMillis() - System.nanoTime() / 1_000_000; }

    /**
     * 다른 프로세스가 이 파일을 쓰려고 열어 두었는지. 안드로이드는 디스크를 잠그지 않고 가상 머신에 주므로, 죽은 앞 가상 머신이 다 끝나기 전에
     * 새로 켜면 둘이 한 디스크에 쓴다.
     *
     * @param disk 디스크 이미지
     * @return 열려 있는지. 물어볼 수 없으면 {@link Held#UNKNOWN}
     */
    Held held(File disk);

    /** {@link #held} 의 답 */
    enum Held { NO, YES, UNKNOWN }

    /**
     * 폰이 지금까지 켜진 횟수. 가상 머신은 폰이 다시 켜지면 남지 못하므로, 켰을 때와 다르면 앞의 것은 없다.
     *
     * @return 횟수. 알 수 없으면 -1
     */
    int boots();

    /** @return 폰이 켜진 뒤 흐른 시간 (ms). 폰이 자는 동안도 센다 */
    long upMs();
}
