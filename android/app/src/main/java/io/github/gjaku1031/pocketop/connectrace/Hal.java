package io.github.gjaku1031.pocketop.connectrace;

/**
 * 디스플레이 HAL 의 화면 하나(외부 화면)에 하는 호출. 운영은 {@link QtiDisplayConfig}, 시험은 가짜.
 * 번호는 HWC config 번호 = SurfaceFlinger 덤프의 hwcId.
 */
interface Hal {
    boolean connected() throws HalFailure;
    int configCount() throws HalFailure;
    int activeConfig() throws HalFailure;
    /** 그 번호의 모드. HAL 이 없다고 하면 null */
    HalMode mode(int index) throws HalFailure;
    /** SurfaceFlinger 를 거치지 않고 HWC 의 모드를 바로 바꾼다. {@link #mode} 로 확인한 번호만 넘긴다 (틀린 호출이 composer 를 죽일 수 있다) */
    void setActiveConfig(int index) throws HalFailure;
}
