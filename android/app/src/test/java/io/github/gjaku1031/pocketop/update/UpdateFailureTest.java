package io.github.gjaku1031.pocketop.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.content.pm.PackageInstaller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.stream.Stream;

/** 업데이트가 멈춘 이유를 타일에 보여 줄 말로 나눈다 (#6 완료 조건: 토큰·네트워크·릴리스·서명) */
class UpdateFailureTest {

    @ParameterizedTest(name = "HTTP {0} (남은 요청 {1}) → {2}")
    @CsvSource(nullValues = "-", value = {
            "401, 4999, TOKEN_REJECTED",   // 만료됐거나 틀린 토큰
            "403, 4999, TOKEN_FORBIDDEN",  // 토큰은 맞지만 이 저장소 Contents 읽기 권한이 없음
            "403, 0,    RATE_LIMITED",     // 시간당 요청 한도를 다 씀: 토큰 문제가 아니다
            "429, -,    RATE_LIMITED",
            "500, -,    SERVER",
            "502, -,    SERVER",
    })
    void GitHub_API_응답_코드로_이유를_나눈다(int http, String rateLimitRemaining, UpdateFailure.Reason expected) {
        assertEquals(expected, UpdateFailure.fromHttp(http, rateLimitRemaining).reason);
    }

    @Test
    void 릴리스가_404_인데_저장소는_보이면_릴리스_없음() {
        assertEquals(UpdateFailure.Reason.NO_RELEASE, UpdateFailure.notFound(true, true).reason);
    }

    @Test
    void 저장소도_404_면_토큰이_이_저장소를_못_보는_것() {
        // 비공개 저장소는 권한 없는 토큰에 403 이 아니라 404 를 준다
        assertEquals(UpdateFailure.Reason.TOKEN_NO_ACCESS, UpdateFailure.notFound(false, true).reason);
    }

    @Test
    void 토큰_없이_저장소가_404_면_비공개_저장소라_토큰이_필요한_것() {
        // 공개 저장소는 토큰 없이 보인다 (#231). 아직 비공개면 토큰을 붙여 넣게 한다
        UpdateFailure f = UpdateFailure.notFound(false, false);
        assertEquals(UpdateFailure.Reason.NO_TOKEN, f.reason);
        assertTrue(f.reason.tokenProblem);
    }

    @ParameterizedTest(name = "저장소 주소 HTTP {0}")
    @CsvSource({"403", "404", "500"})
    void 리다이렉트된_저장소_주소의_오류는_토큰_문제가_아니다(int http) {
        // 자산 API 가 넘겨준 서명된 주소에는 토큰을 보내지 않는다 → 403 은 주소 만료 등
        UpdateFailure.Reason r = UpdateFailure.fromStorage(http).reason;

        assertEquals(UpdateFailure.Reason.DOWNLOAD_FAILED, r);
        assertFalse(r.tokenProblem);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"NO_TOKEN", "TOKEN_REJECTED", "TOKEN_FORBIDDEN", "TOKEN_NO_ACCESS"})
    void 토큰_문제면_타일을_눌렀을_때_토큰_창을_띄운다(UpdateFailure.Reason r) {
        assertTrue(r.tokenProblem);
    }

    static Stream<Arguments> 끊긴_네트워크() {
        return Stream.of(
                Arguments.of(new UnknownHostException("api.github.com")),  // 비행기 모드·DNS 없음
                Arguments.of(new ConnectException("Network is unreachable")),
                Arguments.of(new SocketTimeoutException("timeout")),
                Arguments.of(new IOException("unexpected end of stream")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("끊긴_네트워크")
    void 입출력_오류는_네트워크로(IOException e) {
        assertEquals(UpdateFailure.Reason.NETWORK, UpdateFailure.fromIo(e).reason);
    }

    @ParameterizedTest(name = "PackageInstaller 상태 {0} → {1}")
    @CsvSource({
            // 서명이 다른 APK 를 덮어 깔면 INSTALL_FAILED_UPDATE_INCOMPATIBLE → 공개 상태로는 CONFLICT
            PackageInstaller.STATUS_FAILURE_CONFLICT + ", SIGNATURE_MISMATCH",
            PackageInstaller.STATUS_FAILURE_ABORTED + ", CANCELLED",   // 시스템 설치 창에서 취소
            PackageInstaller.STATUS_FAILURE_STORAGE + ", STORAGE",
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE + ", INSTALL_FAILED",
            PackageInstaller.STATUS_FAILURE_INVALID + ", INSTALL_FAILED",
            PackageInstaller.STATUS_FAILURE + ", INSTALL_FAILED",
    })
    void 설치_결과_상태로_이유를_나눈다(int status, UpdateFailure.Reason expected) {
        assertEquals(expected, UpdateFailure.fromInstallStatus(status, "msg").reason);
    }
}
