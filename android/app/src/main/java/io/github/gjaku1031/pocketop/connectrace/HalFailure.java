package io.github.gjaku1031.pocketop.connectrace;

/**
 * 디스플레이 HAL 을 부르지 못했다. why 는 던질 때 정한 한국어 한 줄이고 (로그·상태 줄에 그대로 쓴다),
 * 원래 예외는 던지는 쪽이 로그에 남긴다.
 */
final class HalFailure extends Exception {
    final String why;

    HalFailure(String why) {
        super(why);
        this.why = why;
    }
}
