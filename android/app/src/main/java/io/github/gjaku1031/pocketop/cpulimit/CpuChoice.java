package io.github.gjaku1031.pocketop.cpulimit;

/**
 * 설정 'CPU 성능' 의 앱 쪽: 설정의 줄과 명령 {@code pocketop cpu …} 가 읽고 바꾸는 것. 삼성 폰의 avf 판만 꽂는다.
 * 다른 폰에는 CPU 를 낮추는 이 길이 없다.
 */
public interface CpuChoice {
    /**
     * 설정의 줄.
     *
     * @param cool '발열 줄이기' 를 골랐다
     * @param sub  지금 상태나 안 되는 까닭 (화면의 글). 없으면 null
     */
    record Look(boolean cool, String sub) { }

    /** @return 설정의 줄. 싸다 (메인 스레드) */
    Look look();

    /**
     * 고른다. '보통' 이면 걸어 둔 것을 바로 되돌리기 시작한다.
     *
     * @param cool '발열 줄이기'
     */
    void choose(boolean cool);

    /** @return 여러 줄의 지금 상태: 고른 것, 절전 모드, 클럭 한도. 상주에 묻느라 막힌다: 뒷 스레드에서만 */
    String status();

    /** 앱의 알림을 모두 지운 뒤에: 되돌리지 못한 절전 모드가 남아 있으면 그 알림을 다시 띄운다. 아무 스레드 */
    void remind();

    /**
     * Pocketop 이 스스로 뜨지 않을 때(폰이 다시 켜졌는데 자동 시작을 껐거나 종료해 둠): 앞에서 되돌리지 못한 것을 한 번 되돌려 보고, 못 하면 바로 알린다.
     *
     * @param done 끝나면 뒷 스레드에서 불린다
     * @return 할 일이 있었다. 거짓이면 {@code done} 을 부르지 않는다
     */
    boolean giveBack(Runnable done);

    /**
     * {@link #look} 이 바뀌면 부를 것을 단다.
     *
     * @param r 메인 스레드에서 불린다
     */
    void addObserver(Runnable r);

    /**
     * {@link #addObserver} 로 단 것을 뗀다.
     *
     * @param r 단 것
     */
    void removeObserver(Runnable r);

    /** 꽂힌 것을 쥐는 자리 */
    final class Plugged {
        private static volatile CpuChoice it;

        private Plugged() { }
    }

    /**
     * 꽂는다. 앱이 뜰 때 조립이 부른다.
     *
     * @param c 이 폰의 것. 이 폰에서 안 되면 null
     */
    static void use(CpuChoice c) { Plugged.it = c; }

    /** @return 꽂힌 것. 이 폰이나 이 판에서 안 되면 null */
    static CpuChoice get() { return Plugged.it; }
}
