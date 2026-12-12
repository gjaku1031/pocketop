package io.github.gjaku1031.pocketop.update;

/**
 * {@link Updater} 의 실행 seam: 뒷 스레드 일, 메인 스레드로 넘기기, 타이머.
 * 운영은 {@link MainRunner} (Thread + 메인 Handler), 테스트는 시계를 손으로 돌리는 가짜 (#79).
 */
interface Runner {
    /** 뒷 스레드에서 돌린다 (name 은 스레드 이름) */
    void background(String name, Runnable work);

    /** 메인 스레드에서 돌린다 */
    void post(Runnable r);

    /** ms 뒤 메인 스레드에서 돌린다 */
    void postDelayed(Runnable r, long ms);

    /** 아직 돌지 않은 post·postDelayed 를 거둔다 */
    void cancel(Runnable r);
}
