package io.github.gjaku1031.pocketop.guest;

import java.io.IOException;

/**
 * 이미 깔린 우분투에서 부품 하나를 이 판에 맞추는 일 (드라이버·KWin·Wine). 앱을 올려도 우분투 안의 것은 옛 판이라 따로 맞춘다.
 * 언제 부를지와 한 번에 하나만 도는 것은 {@link GuestInstall} 이 맡고, 여기는 무엇을 볼지·어떻게 바꿀지·언제로 미룰지를 안다.
 * 데스크톱이 떠 있으면 어느 것도 닫지 않고 미룬다
 */
interface AfterInstall {
    /** @return 이 일을 설치 일의 줄에 세울 때의 이름 */
    GuestInstall.Job job();

    /** 앱이 떴다: 맞출 것이 있으면 시작하거나 미룬다. 받는 일은 줄 밖에서 하므로 망이 느려도 다른 일을 막지 않는다. 뒷 스레드 */
    void check();

    /** {@link #job} 의 몸통. 설치 스레드에서, 줄을 잡은 채 */
    void run() throws IOException;

    /** {@link #job} 이 끝났다 (실패해도). 아직 도는 중으로 보이는 때라, 붙잡은 데스크톱을 여기서 푼다 */
    default void release() { }

    /**
     * 우분투 일 하나가 끝나 줄이 비었다: 그것 때문에 미룬 것이 있으면 새 스레드에서 다시 본다.
     *
     * @param ended   끝난 일
     * @param failure 그 일이 실패했거나 멈춘 까닭 (사용자 글), 끝까지 됐으면 null
     */
    default void jobEnded(GuestInstall.Job ended, String failure) { }

    /**
     * 꺼 둔 데스크톱을 다시 띄우기 직전: 그때로 미뤄 둔 것이 있으면 시작해 데스크톱을 붙잡는다. 메인 스레드라 디스크를 오래 읽지 않는다.
     *
     * @return 시작했다 (데스크톱은 끝난 뒤 열린다)
     */
    default boolean beforeDesktop() { return false; }

    /** @return 아직 맞추지 못한 까닭 (상태 글에 붙는다, 부른 스레드의 언어). 없으면 null */
    default String note() { return null; }
}
