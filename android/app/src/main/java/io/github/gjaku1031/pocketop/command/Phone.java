package io.github.gjaku1031.pocketop.command;

/**
 * 폰에서 사람에게 묻는 길 (#301): 위험한 명령의 '허용/거절' 과 비밀값 입력.
 * 운영은 {@code notice.NoticePhone}(Pocketop 알림의 폰 모달), 시험은 가짜. 묻는 동안은 {@link CommandStatus#waiting} 에 보인다.
 */
public interface Phone {
    /** 답을 기다리는 상한 (분). 넘으면 거절로 본다 */
    int WAIT_MINUTES = 5;

    /** 묻고 답을 기다린다. 허용했을 때만 true (거절·시간 넘김은 false). 화면 잠금이 없어 허용할 수 없으면 ShownFailure */
    boolean approve(String title, String message) throws InterruptedException, java.io.IOException;

    /** 폰 모달로 비밀값을 받는다. 받지 못하면 null. 받은 쪽이 다 쓰고 지운다 */
    char[] secret(String title, String hint) throws InterruptedException, java.io.IOException;
}
