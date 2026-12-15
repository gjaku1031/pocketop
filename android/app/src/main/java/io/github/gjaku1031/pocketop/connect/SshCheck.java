package io.github.gjaku1031.pocketop.connect;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.Locale;

/**
 * ssh 한 번({@code ssh -o BatchMode=yes -o ConnectTimeout=5 <머신> true})의 끝을 상태 하나로 (#349).
 * 안드로이드 API 를 쓰지 않는다 (SshCheckTest). 화면에 ssh 의 stderr 원문은 보이지 않는다 (CODING_STANDARDS "실패 글"): 까닭별 한 단어만.
 */
public final class SshCheck {
    /** 머신 하나의 상태 */
    public enum State {
        CHECKING(R.string.ssh_checking),
        OK(R.string.ssh_ok),
        AUTH(R.string.ssh_auth),
        UNREACHABLE(R.string.ssh_unreachable),
        HOST_KEY(R.string.ssh_host_key);

        private final int text;
        State(int text) { this.text = text; }
        public String text() { return Texts.get(text); }
    }

    public final State state;
    /** 됨이면 로그인까지 걸린 시간 (ms), 아니면 -1 */
    public final long ms;

    private SshCheck(State state, long ms) { this.state = state; this.ms = ms; }

    public static final SshCheck CHECKING = new SshCheck(State.CHECKING, -1);

    /** 화면 오른쪽 글: "됨 · 42ms" / "인증 실패" … */
    public String text() { return state == State.OK ? String.format(Locale.US, "%s · %dms", state.text(), ms) : state.text(); }

    /**
     * ssh 의 끝을 상태로. 끝 코드 255 가 ssh 자신의 실패이고, 그 밖은 머신에서 {@code true} 가 돌았다는 뜻이라 됨이다
     * (머신 쪽 강제 명령 등으로 0 이 아니어도 로그인은 된 것).
     * @param timedOut Pocketop 이 정한 상한 안에 끝나지 않아 죽였다
     */
    public static SshCheck of(int exitCode, String stderr, boolean timedOut, long ms) {
        if (timedOut) return new SshCheck(State.UNREACHABLE, -1);
        if (exitCode != 255) return new SshCheck(State.OK, ms);
        String e = stderr == null ? "" : stderr;
        if (e.contains("Host key verification failed") || e.contains("REMOTE HOST IDENTIFICATION HAS CHANGED")
                || e.contains("host key is known") || e.contains("Host key for"))
            return new SshCheck(State.HOST_KEY, -1);
        if (e.contains("Permission denied") || e.contains("Too many authentication failures")
                || e.contains("No supported authentication methods"))
            return new SshCheck(State.AUTH, -1);
        // 시간 초과·거부·이름 못 찾음·망 없음·끊김: 모두 머신에 닿지 못했다
        return new SshCheck(State.UNREACHABLE, -1);
    }
}
