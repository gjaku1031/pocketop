package io.github.gjaku1031.pocketop.connect;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** ssh 한 번의 끝을 연결 상태로 (#349) */
class SshCheckTest {
    @Test void 끝_코드_0_이면_됨과_걸린_시간() {
        SshCheck r = SshCheck.of(0, "", false, 42);
        assertEquals(SshCheck.State.OK, r.state);
        assertEquals("됨 · 42ms", r.text());
    }

    @Test void 머신의_명령이_실패해도_255_가_아니면_로그인은_됐다() {
        assertEquals(SshCheck.State.OK, SshCheck.of(1, "", false, 10).state);
    }

    @Test void 인증_실패() {
        assertEquals(SshCheck.State.AUTH, SshCheck.of(255, "ubuntu@192.0.2.4: Permission denied (publickey).\n", false, 300).state);
        assertEquals(SshCheck.State.AUTH, SshCheck.of(255, "Received disconnect: Too many authentication failures", false, 300).state);
    }

    @Test void 호스트_키_문제() {
        assertEquals(SshCheck.State.HOST_KEY, SshCheck.of(255,
                "No ED25519 host key is known for dev and you have requested strict checking.\nHost key verification failed.\n", false, 50).state);
        assertEquals(SshCheck.State.HOST_KEY, SshCheck.of(255,
                "@    WARNING: REMOTE HOST IDENTIFICATION HAS CHANGED!     @\n", false, 50).state);
    }

    @Test void 시간_초과_거부_이름_못_찾음은_닿지_않음() {
        assertEquals(SshCheck.State.UNREACHABLE, SshCheck.of(255, "ssh: connect to host 192.0.2.9 port 22: Connection timed out", false, 5000).state);
        assertEquals(SshCheck.State.UNREACHABLE, SshCheck.of(255, "ssh: connect to host x port 22: Connection refused", false, 20).state);
        assertEquals(SshCheck.State.UNREACHABLE, SshCheck.of(255, "ssh: Could not resolve hostname nope: Name or service not known", false, 20).state);
        assertEquals(SshCheck.State.UNREACHABLE, SshCheck.of(255, null, false, 20).state);
    }

    @Test void Pocketop_의_상한을_넘겨_죽였으면_닿지_않음() {
        SshCheck r = SshCheck.of(-1, "Permission denied", true, 9000);
        assertEquals(SshCheck.State.UNREACHABLE, r.state);
        assertEquals("닿지 않음", r.text());
    }
}
