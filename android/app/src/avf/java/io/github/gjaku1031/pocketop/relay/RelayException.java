package io.github.gjaku1031.pocketop.relay;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;

/** 게스트가 "안 됨" 이라고 답했다. 연결이 끊긴 것({@link IOException})과 가른다. {@link #getMessage} 는 로그용이고 화면에는 {@link #code} 로 고른 글이 보인다. */
public final class RelayException extends ShownFailure {
    private static final long serialVersionUID = 1L;

    /** 까닭의 이름: {@code not-found}, {@code denied} 등. 목록은 {@code docs/avf/PROTOCOL.md} "실패". 모르는 이름은 {@code failed} 로 여긴다 */
    public final String code;
    private final String raw;

    RelayException(String code, String message) {
        super(() -> shown(code));
        this.code = code;
        raw = code + ": " + message;
    }

    @Override public String getMessage() { return raw; }

    private static String shown(String code) {
        return switch (code) {
            case "not-found" -> Texts.get(R.string.relay_not_found);
            case "denied" -> Texts.get(R.string.relay_denied);
            case "no-user" -> Texts.get(R.string.relay_no_user);
            case "no-space" -> Texts.get(R.string.relay_no_space);
            default -> Texts.get(R.string.relay_failed, code);
        };
    }
}
