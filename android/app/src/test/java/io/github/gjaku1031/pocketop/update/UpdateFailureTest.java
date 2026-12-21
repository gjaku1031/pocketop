package io.github.gjaku1031.pocketop.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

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

/** 업데이트가 멈춘 이유를 타일에 보여 줄 말로 나눈다 (#6 완료 조건: 한도·네트워크·릴리스·서명) */
class UpdateFailureTest {

    @ParameterizedTest(name = "HTTP {0} (남은 요청 {1}) → {2}")
    @CsvSource(nullValues = "-", value = {
            "403, 0,    RATE_LIMITED",     // 인증 없는 시간당 한도(60번)를 다 씀
            "403, 42,   RATE_LIMITED",     // 인증 없이 묻으니 403 은 권한 문제가 아니다: GitHub 의 2차 한도
            "429, -,    RATE_LIMITED",
            "401, -,    SERVER",           // 인증 머리를 싣지 않으니 올 일이 없다
            "404, -,    NO_RELEASE",
            "500, -,    SERVER",
            "502, -,    SERVER",
    })
    void GitHub_API_응답_코드로_이유를_나눈다(int http, String rateLimitRemaining, UpdateFailure.Reason expected) {
        assertEquals(expected, UpdateFailure.fromHttp(http, rateLimitRemaining).reason);
    }

    @Test
    void 안정판_채널의_릴리스_없음은_나온_안정판이_없는_것() {
        assertEquals(UpdateFailure.Reason.NO_STABLE, new UpdateFailure(UpdateFailure.Reason.NO_RELEASE, "404").on(Channel.STABLE).reason);
        assertEquals(UpdateFailure.Reason.NO_RELEASE, new UpdateFailure(UpdateFailure.Reason.NO_RELEASE, "404").on(Channel.DEV).reason);
    }

    @ParameterizedTest(name = "저장소 주소 HTTP {0}")
    @CsvSource({"403", "404", "500"})
    void 자산_주소의_오류는_받기_실패(int http) {
        assertEquals(UpdateFailure.Reason.DOWNLOAD_FAILED, UpdateFailure.fromStorage(http).reason);
    }

    @ParameterizedTest(name = "{0}")
    @org.junit.jupiter.params.provider.EnumSource(UpdateFailure.Reason.class)
    void 어떤_까닭의_글도_토큰을_말하지_않는다(UpdateFailure.Reason r) {
        // 저장소가 공개돼 토큰을 없앴다 (결정 132): 한도·오프라인 때도 토큰을 넣으라고 하지 않는다
        for (String lang : new String[]{"ko", "en"}) {
            io.github.gjaku1031.pocketop.text.TestTexts.use(lang);
            String t = r.tile().toLowerCase(java.util.Locale.ROOT);
            assertFalse(t.contains("토큰") || t.contains("token"), lang + " " + r + ": " + t);
        }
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
