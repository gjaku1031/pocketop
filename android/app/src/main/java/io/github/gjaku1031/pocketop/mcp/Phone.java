package io.github.gjaku1031.pocketop.mcp;

/**
 * 폰 알림으로 사람에게 묻는 길 (#301): 위험한 명령의 '허용/거절' 과 비밀값의 답장 칸.
 * 운영은 {@link PhonePrompts}(시스템 알림), 시험은 가짜. 묻는 동안은 {@link McpStatus#waiting} 에 보인다.
 */
public interface Phone {
    /** 답을 기다리는 상한 (분). 넘으면 거절로 본다 */
    int WAIT_MINUTES = 5;

    /** '허용/거절' 알림을 띄우고 답을 기다린다. 허용했을 때만 true (거절·알림 지움·시간 넘김은 false). 알림을 띄울 수 없으면 ShownFailure */
    boolean approve(String title, String message) throws InterruptedException, java.io.IOException;

    /** 답장 칸이 있는 알림으로 비밀값을 받는다. 받지 못하면 null. 받은 쪽이 다 쓰고 지운다 */
    char[] secret(String title, String hint) throws InterruptedException, java.io.IOException;
}
