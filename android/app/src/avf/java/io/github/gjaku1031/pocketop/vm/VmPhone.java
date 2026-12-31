package io.github.gjaku1031.pocketop.vm;

import java.io.File;

/** 가상 머신을 켜기 전과 도는 동안 살피는 폰의 사정. 폰에서는 {@link AndroidVmPhone} */
interface VmPhone {
    /** @return 이 폰이나 이 프로세스에서 켤 수 없는 까닭. 켤 수 있으면 null */
    VmWhy refusal();

    /** @return 줄 수 있는 가장 큰 메모리 (MB, {@link Chip}) */
    int limitMb();

    /** @return 폰의 코어 수 */
    int cores();

    /** @return 앱들이 더 쓸 수 있는 폰의 메모리 (MB) */
    long availableMb();

    /**
     * 저장 공간.
     *
     * @param dir 볼 폴더
     * @return 앱이 더 쓸 수 있는 자리 (MB)
     */
    long freeMb(File dir);

    /**
     * 다른 프로세스가 이 파일을 쓰려고 열어 두었는지. 안드로이드는 디스크를 잠그지 않고 가상 머신에 주므로, 죽은 앞 가상 머신이 다 끝나기 전에
     * 새로 켜면 둘이 한 디스크에 쓴다.
     *
     * @param disk 디스크 이미지
     * @return 열려 있으면 true. 알 수 없으면 false
     */
    boolean inUse(File disk);
}
