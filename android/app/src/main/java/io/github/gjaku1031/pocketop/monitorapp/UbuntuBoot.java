package io.github.gjaku1031.pocketop.monitorapp;

/** 우분투가 어디까지 켜졌는지와 켜지지 못한 까닭을 모니터 안내에 대는 쪽. 모두 메인 스레드 */
public interface UbuntuBoot {
    /**
     * 아는 것을 더한다.
     *
     * @param s 데스크탑의 상태를 이미 읽어 둔 것
     */
    void read(MonitorNotice.State s);

    /**
     * {@link #read} 의 답이 바뀔 때마다 듣는다.
     *
     * @param r 메인 스레드에서 부를 것
     */
    void watch(Runnable r);

    /**
     * {@link #watch} 를 그만둔다.
     *
     * @param r 넘겼던 것
     */
    void unwatch(Runnable r);
}
