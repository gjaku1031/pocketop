package io.github.gjaku1031.pocketop.relay;

import java.io.IOException;

/** 게스트가 "안 됨" 이라고 답했다. 연결이 끊긴 것({@link IOException})과 가른다. 글은 로그용이고 화면에는 {@link #code} 로 고른 글을 쓴다. */
public final class RelayException extends IOException {
    private static final long serialVersionUID = 1L;

    /** 까닭의 이름: {@code not-found}, {@code denied} 등. 목록은 {@code docs/avf/PROTOCOL.md} "실패". 모르는 이름은 {@code failed} 로 여긴다 */
    public final String code;

    RelayException(String code, String message) {
        super(code + ": " + message);
        this.code = code;
    }
}
