package io.github.gjaku1031.pocketop.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import java.io.EOFException;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

import javax.net.ssl.SSLHandshakeException;

class FailureTextTest {
    @Test void 사용자_말로_쓴_실패는_그_글() {
        assertEquals("우분투가 아직 설치되지 않았어요", FailureText.text(new ShownFailure("우분투가 아직 설치되지 않았어요")));
        // 감싼 것 안쪽에 있어도
        assertEquals("비밀번호가 틀렸어요", FailureText.text(new RuntimeException(new ShownFailure("비밀번호가 틀렸어요"))));
    }

    @Test void 시스템_예외는_원문_대신_원인별_한국어() {
        // 12-01 사용자가 본 꼴: 상류 okhttp 의 IllegalArgumentException (모르는 예외 → 앱 로그 안내)
        String s = FailureText.of("t", "PC 와 페어링하지 못했어요", new IllegalArgumentException("unexpected host: zㅋ? ?"));
        assertEquals("PC 와 페어링하지 못했어요: " + FailureText.Reason.OTHER.text(), s);
        assertFalse(s.contains("Exception") || s.contains("unexpected"), s);
    }

    @Test void errno_이름으로_고른다() {
        assertEquals(FailureText.Reason.SPACE.text(), FailureText.text(new IOException("write failed: ENOSPC (No space left on device)")));
        assertEquals(FailureText.Reason.PERMISSION.text(), FailureText.text(new FileNotFoundException("/x: open failed: EACCES (Permission denied)")));
        assertEquals(FailureText.Reason.NOT_FOUND.text(), FailureText.text(new FileNotFoundException("/x: open failed: ENOENT (No such file or directory)")));
        assertEquals(FailureText.Reason.PERMISSION.text(), FailureText.text(new SecurityException("Permission Denial: opening provider")));
    }

    @Test void 망_예외() {
        assertEquals(FailureText.Reason.NO_HOST.text(), FailureText.text(new UnknownHostException("github.com")));
        assertEquals(FailureText.Reason.NO_RESPONSE.text(), FailureText.text(new ConnectException("Connection refused")));
        assertEquals(FailureText.Reason.TIMEOUT.text(), FailureText.text(new SocketTimeoutException("Read timed out")));
        assertEquals(FailureText.Reason.TIMEOUT.text(), FailureText.text(new InterruptedIOException("timeout")));
        assertEquals(FailureText.Reason.SECURE.text(), FailureText.text(new SSLHandshakeException("Chain validation failed")));
        assertEquals(FailureText.Reason.DROPPED.text(), FailureText.text(new SocketException("Connection reset")));
        assertEquals(FailureText.Reason.TRUNCATED.text(), FailureText.text(new EOFException()));
        assertEquals(FailureText.Reason.STOPPED.text(), FailureText.text(new InterruptedException()));
    }

    @Test void 감싼_예외는_안쪽까지_내려간다() {
        // new IOException(e) 처럼 겉은 모르는 예외여도 안쪽의 원인을 쓴다
        assertEquals(FailureText.Reason.NO_HOST.text(), FailureText.text(new IllegalStateException("wrap", new UnknownHostException("x"))));
        assertEquals(FailureText.Reason.OTHER.text(), FailureText.text(new IllegalStateException("x")));
        assertEquals(FailureText.Reason.OTHER.text(), FailureText.text(null));
        assertEquals(FailureText.Reason.NO_HOST, FailureText.reason(new java.io.IOException(new UnknownHostException("x"))));
        assertEquals(FailureText.Reason.OTHER, FailureText.reason(new ShownFailure("사용자 글")));
    }

    @Test void 영역의_판단을_먼저_묻고_일반_까닭은_영역_말로() {
        // 문라이트 StreamFailure 처럼: own(영역만 아는 것) → general(일반 까닭을 영역 말로), general 이 null 이면 더 안쪽을 본다
        Throwable e = new IOException("겉", new FileNotFoundException("ENOENT"));
        String none = FailureText.<String>walk(e, t -> null, g -> g == FailureText.Reason.NOT_FOUND ? null : "그 밖");
        assertNull(none);
        String own = FailureText.<String>walk(new IOException("겉", new UnknownHostException("pc")),
                t -> t instanceof UnknownHostException ? "영역" : null, g -> "일반");
        assertEquals("영역", own);
        String general = FailureText.<String>walk(new IOException(new UnknownHostException("pc")), t -> null,
                g -> g == FailureText.Reason.NO_HOST ? "PC 를 못 찾음" : null);
        assertEquals("PC 를 못 찾음", general);
    }

    @Test void 빈_사용자_글은_건너뛴다() {
        assertEquals(FailureText.Reason.NO_HOST.text(), FailureText.text(new ShownFailure("", new UnknownHostException("x"))));
    }
}
