package io.github.gjaku1031.pocketop.command;

/**
 * 폰에서 사람에게 묻는 길: 위험한 명령의 '허용/거절' 과 비밀값 입력.
 * 운영은 {@link NoticePhone}(Pocketop 알림의 폰 모달), 시험은 가짜. 묻는 동안은 {@link CommandStatus#waiting} 에 보인다.
 */
public interface Phone {
    /** 답을 기다리는 상한 (분). 넘으면 거절로 본다 */
    int WAIT_MINUTES = 5;

    /**
     * 묻고 답을 기다린다 (최대 {@link #WAIT_MINUTES} 분). 화면 잠금이 없어 허용할 수 없으면 ShownFailure.
     *
     * @param title   창 제목 (앱의 언어)
     * @param message 창 본문 (앱의 언어)
     * @return 허용했을 때만 true (거절·시간 넘김은 false)
     * @throws InterruptedException 기다리는 동안 스레드가 끊겼다
     * @throws java.io.IOException  묻지 못했다
     */
    boolean approve(String title, String message) throws InterruptedException, java.io.IOException;

    /**
     * 폰 모달로 비밀값을 받는다.
     *
     * @param title 창 제목 (앱의 언어)
     * @param hint  입력 칸 안내 (앱의 언어)
     * @return 받은 값 (받은 쪽이 다 쓰고 지운다), 받지 못하면 null
     * @throws InterruptedException 기다리는 동안 스레드가 끊겼다
     * @throws java.io.IOException  묻지 못했다
     */
    char[] secret(String title, String hint) throws InterruptedException, java.io.IOException;
}
