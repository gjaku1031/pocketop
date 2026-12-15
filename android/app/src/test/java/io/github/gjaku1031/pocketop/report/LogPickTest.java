package io.github.gjaku1031.pocketop.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 보고에 어느 줄이 들어가는지 (#29): 적힌 것만 */
class LogPickTest {
    @Test void 십초마다_적는_줄을_안다() {
        assertTrue(LogPick.periodic("12-13 08:40:37.775 26501 26565 I DroidDeckWayland: [pace] 최근 10초: 폰 박자 8.3212 ms"));
        assertTrue(LogPick.periodic("12-13 08:40:59.204 32064 32119 I DroidDeckWayland: [stats] last 10 s: 37 frames on screen"));
        assertFalse(LogPick.periodic("12-13 08:40:59.204 32064 32119 I DroidDeckWayland: [layer] display buffers: pid 7 renders"));
        assertFalse(LogPick.periodic("12-13 08:40:59.204 32064 32119 I PocketopGui : 최근 10초: 다른 태그"));
    }

    private static String line(String tag, String text) { return "12-13 10:20:30.123  1234  1250 I " + tag + ": " + text; }

    @Test
    void 앱_로그는_적힌_태그만() {
        assertTrue(LogPick.app(line("PocketopPacesetter", "상태 APPLIED")));
        assertTrue(LogPick.app(line("PocketopGui     ", "컴포지터 시작")));
        // 친 키, 터미널 글, 알림 제목, 명령의 답
        for (String tag : new String[]{"Pocketop", "PocketopKeys", "PocketopPhoneTerm", "PocketopGhostty", "PocketopHerdr", "PocketopSession", "PocketopNotice", "PocketopMcp", "PocketopClip", "PocketopWeb", "chromium"})
            assertFalse(LogPick.app(line(tag, "지어낸 글")), tag);
        assertFalse(LogPick.app("--------- beginning of main"));
        // 글에 태그를 흉내 낸 줄
        assertFalse(LogPick.app(line("PocketopKeys", "x I PocketopGui: 지어낸 글")));
    }

    @Test
    void 시스템_로그에서_다른_앱의_글은_버린다() {
        assertNull(LogPick.system(line("ActivityManager", "Start proc 4321:com.example.bank/u0a99")));
        assertNull(LogPick.system(line("NotificationService", "지어낸 알림")));
        assertNull(LogPick.system(line("WindowManager", "io.github.gjaku1031.pocketop title=지어낸 제목")));
        assertTrue(LogPick.system(line("ActivityManager", "Killing 1:io.github.gjaku1031.pocketop/u0a1 (adj 900)")).contains("Killing"));
        assertEquals(line("SurfaceFlinger", "layer <app>#12 119.88 fps"), LogPick.system(line("SurfaceFlinger", "layer com.example.bank/com.example.bank.Main#12 119.88 fps")));
    }

    @Test
    void logcat_은_적힌_태그만_청한다() {
        assertTrue(LogPick.filter().endsWith("'*:S'"));
        assertTrue(LogPick.filter().contains("SurfaceFlinger:V "));
    }

    @Test
    void SurfaceFlinger_의_이름과_EDID_는_버린다() {
        assertNull(LogPick.surfaceFlinger("Display 4630 serial=0000FAKE refresh"));
        assertNull(LogPick.surfaceFlinger("com.example.bank visible region"));
        assertEquals("layerName = <app>", LogPick.surfaceFlinger("layerName = com.example.bank/Main#3"));
        assertEquals("0ms=1 8ms=240", LogPick.surfaceFlinger("0ms=1 8ms=240"));
        assertEquals("displayName=<name> refresh-rate 119.88", LogPick.surfaceFlinger("displayName=\"지어낸 TV\" refresh-rate 119.88"));
    }

    /** 줄은 StreamLog 가 쓰는 꼴이다 (StreamLogTest). 가려도 까닭은 남아야 한다 */
    @Test
    void 스트리밍은_나빠진_때와_연결의_길만_담고_까닭은_가려지지_않는다() {
        String bad = "12-12 18:30:12.123 W 나빠짐: 망 (손실 2번 6장, 늦게 온 것 17, 몰려 온 것 41, 0.15초 넘게 빈 자리 0) · PC (PC 가 건너뛴 것 28, 늦게 보낸 것 3, 한 장에 많게는 35ms)"
                + " | 와이파이 -52dBm, 보냄 866·받음 780Mbps, 5745MHz(채널 149) | VPN 을 지남 | 열 상태 0 | 프레임 기록 bad/20261212-183012-net.csv";
        String way = "12-12 18:20:00.001 I 스트림 길: 와이파이에 묶음 | VPN 꺼짐 | 와이파이 -52dBm, 보냄 866·받음 780Mbps, 5745MHz(채널 149)";
        for (String l : new String[]{bad, way}) {
            assertTrue(LogPick.stream(l), l);
            assertEquals(l, new Redactor(java.util.List.of()).clean(l));
        }
        for (String text : new String[]{"stats 2560x1440 119.9fps", "연결 시작: 지어낸 PC", "상류 알림: 나빠짐: 지어낸 글", "나빠짐 지어낸 글"})
            assertFalse(LogPick.stream("12-12 18:30:12.123 I " + text), text);
        assertFalse(LogPick.stream("나빠짐: 시각 없는 줄"));
    }

    @Test
    void 데스크탑_로그는_데스크탑을_이루는_프로그램만() {
        assertTrue(LogPick.desktop("kwin_core: Failed to initialize compositing"));
        assertTrue(LogPick.desktop("pocketop-kwin: KWin 이 죽음"));
        assertFalse(LogPick.desktop("지어낸 채팅 글"));
        assertFalse(LogPick.desktop("kwin_core: window caption 지어낸 문서"));
    }

    /** 줄의 꼴은 tools/hook-build/test/crash-test.sh 가 지킨다 (#150) */
    @Test
    void 터미널이_죽은_자리는_데스크탑과_확장의_로그에서_그대로_담는다() {
        String[] lines = {"pocketop-crash: ghostty 신호 11 (코드 1) 주소 0x7ba8443980, 스레드 renderer, 뜬 지 122초, UTC 09:07:52",
                "pocketop-crash: #0 libgallium-26.2.4-1ubuntu1~26.04.1.so+0x12ab34", "pocketop-crash: #1 libstdc++.so.6+0x10", "pocketop-crash: #2 ?+0x7ba8443980", "pocketop-crash: 되짚은 스택"};
        for (String l : lines) {
            assertTrue(LogPick.desktop(l), l);
            assertTrue(LogPick.guestCrash(l), l);
            assertEquals(l, new Redactor(java.util.List.of()).clean(l));
        }
        // 확장의 프로그램이 적은 다른 글과 흉내 낸 줄
        for (String l : new String[]{"지어낸 글", "pocketop-crash: 지어낸 글", "pocketop-crash: #0 지어낸 글+0x10", "x " + lines[0], lines[0] + " 지어낸 글"})
            assertFalse(LogPick.guestCrash(l), l);
    }
}
