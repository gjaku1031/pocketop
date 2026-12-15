package io.github.gjaku1031.pocketop.herdr;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

/** 게스트 pocketop-herdr-pty 가 @pocketop-alert 로 보내는 알림 한 줄 "머신\t제목\t본문" 읽기 (#412) */
class GuestAlertsTest {
    @Test void OSC_9_는_제목_없이_본문만() {
        assertArrayEquals(new String[]{"dev", "", "claude finished: Pocketop · 1"}, GuestAlerts.parse("dev\t\tclaude finished: Pocketop · 1"));
    }

    @Test void OSC_99_는_제목과_본문() {
        assertArrayEquals(new String[]{"my-host.lan", "pi", "끝남: 1"}, GuestAlerts.parse("my-host.lan\tpi\t끝남: 1\r"));
        assertArrayEquals(new String[]{"dev", "pi", "a b"}, GuestAlerts.parse("dev\tpi\ta\tb"), "본문의 탭은 빈칸으로");
    }

    @Test void 로컬_세션은_머신이_빈칸() {
        assertArrayEquals(new String[]{"", "", "끝남"}, GuestAlerts.parse("\t\t끝남"));
    }

    @Test void 칸이_모자라거나_머신_꼴이_틀리면_버린다() {
        assertNull(GuestAlerts.parse("한 줄"), "머신·제목 칸이 없는 줄");
        assertNull(GuestAlerts.parse("pi\t끝남"), "칸 둘 (머신 없는 옛 꼴)");
        assertNull(GuestAlerts.parse("$(rm -rf)\tpi\t끝남"), "셸에 넘기면 안 되는 머신 이름");
    }

    @Test void 빈_줄은_버린다() {
        assertNull(GuestAlerts.parse(null));
        assertNull(GuestAlerts.parse(""));
        assertNull(GuestAlerts.parse("dev\t \t "));
    }

    @Test void 상한을_넘는_줄은_읽지_않는다() throws IOException {
        String ok = "dev\t\t" + "가".repeat(100) + "\n뒤";
        assertEquals("dev\t\t" + "가".repeat(100), GuestAlerts.readLine(in(ok)), "줄 끝까지");
        assertNull(GuestAlerts.readLine(in("x".repeat(GuestAlerts.MAX + 1) + "\n")), "MAX 바이트를 넘으면 null (거르개가 MAX 에서 자른다)");
        assertEquals("x".repeat(GuestAlerts.MAX), GuestAlerts.readLine(in("x".repeat(GuestAlerts.MAX))), "딱 MAX 는 받는다, 줄 끝 없이 연결이 끝나도");
    }

    @Test void 열기나_받기가_실패하면_1초에서_두_배씩_1분까지_쉬고_다시_연다() {
        assertEquals(1_000, GuestAlerts.retryAfter(1));
        assertEquals(2_000, GuestAlerts.retryAfter(2));
        assertEquals(32_000, GuestAlerts.retryAfter(6));
        assertEquals(60_000, GuestAlerts.retryAfter(7), "다른 앱이 이름을 쥐고 있어도 1분마다");
        assertEquals(60_000, GuestAlerts.retryAfter(1_000), "오래 이어져도 넘치지 않는다");
    }

    private static ByteArrayInputStream in(String s) { return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8)); }
}
