package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.limelight.nvstream.http.HostHttpResponseException;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.security.cert.CertificateException;

import javax.net.ssl.SSLHandshakeException;

/** 페어링·연결 실패를 사용자 말로 (#282): 예외 클래스 이름·상류의 영어 글이 화면에 나가지 않는다 */
class StreamFailureTest {
    @Test
    void 상류가_감싼_틀린_주소() {
        // NvHTTP 는 okhttp 의 IllegalArgumentException 을 IOException 으로 감싼다 (12-01 화면에 그대로 나간 글)
        Exception e = new IOException(new IllegalArgumentException("unexpected host: zㅋ? ?"));
        assertEquals(StreamFailure.Reason.ADDRESS, StreamFailure.reason(e));
        assertClean(StreamFailure.text(e));
    }

    @Test
    void 꺼진_PC_는_응답_없음() {
        assertEquals(StreamFailure.Reason.NO_RESPONSE, StreamFailure.reason(new ConnectException("Failed to connect to /127.0.0.1:47989")));
        assertEquals(StreamFailure.Reason.NO_RESPONSE, StreamFailure.reason(new NoRouteToHostException("No route to host")));
        assertEquals(StreamFailure.Reason.NOT_FOUND, StreamFailure.reason(new UnknownHostException("Unable to resolve host \"pc.local\"")));
    }

    @Test
    void 시간_초과() {
        assertEquals(StreamFailure.Reason.TIMEOUT, StreamFailure.reason(new SocketTimeoutException("timeout")));
        assertEquals(StreamFailure.Reason.TIMEOUT, StreamFailure.reason(new InterruptedIOException("timeout")));
    }

    @Test
    void 인증서가_다르면_다시_페어링() {
        assertEquals(StreamFailure.Reason.CERTIFICATE, StreamFailure.reason(new SSLHandshakeException("Certificate mismatch")));
        assertEquals(StreamFailure.Reason.CERTIFICATE, StreamFailure.reason(new IOException(new CertificateException("Certificate mismatch"))));
        // 상류 NvHTTP 가 저장한 인증서와 다를 때 만드는 401
        assertEquals(StreamFailure.Reason.CERTIFICATE, StreamFailure.reason(new HostHttpResponseException(401, "Server certificate mismatch")));
    }

    @Test
    void PC_가_거절한_코드() {
        assertEquals(StreamFailure.Reason.UNPAIRED, StreamFailure.reason(new HostHttpResponseException(401, "The client is not authorized")));
        assertTrue(StreamFailure.text(new HostHttpResponseException(403, "Permission denied")).contains("Clients"));
        String s = StreamFailure.text(new HostHttpResponseException(503, "Service Unavailable"));
        assertEquals("PC 가 요청을 거절했어요 (코드 503)", s);
        assertClean(s);
    }

    @Test
    void 모르는_예외도_클래스_이름을_보이지_않는다() {
        Exception e = new IllegalStateException("No X509 trust manager found");
        assertEquals(StreamFailure.Reason.OTHER, StreamFailure.reason(e));
        assertClean(StreamFailure.text(e));
        assertClean(StreamFailure.text(new RuntimeException(new NullPointerException())));
    }

    private static void assertClean(String s) {
        assertFalse(s.contains("Exception"), s);
        assertFalse(s.contains("java."), s);
        assertFalse(s.matches(".*[A-Za-z]{3,} [a-z]{3,}.*"), "영어 문장이 섞임: " + s);
    }
}
