package io.github.gjaku1031.pocketop.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 보고에 어느 줄이 들어가는지 (#29): 적힌 것만 */
class LogPickTest {
    private static String line(String tag, String text) { return "12-13 10:20:30.123  1234  1250 I " + tag + ": " + text; }

    @Test
    void 앱_로그는_적힌_태그만() {
        assertTrue(LogPick.app(line("DeckPacesetter", "상태 APPLIED")));
        assertTrue(LogPick.app(line("DeckGui     ", "컴포지터 시작")));
        // 친 키, 터미널 글, 알림 제목, 명령의 답
        for (String tag : new String[]{"Deck", "DeckKeys", "DeckPhoneTerm", "DeckGhostty", "DeckHerdr", "DeckSession", "DeckNotice", "DeckMcp", "DeckClip", "DeckWeb", "chromium"})
            assertFalse(LogPick.app(line(tag, "지어낸 글")), tag);
        assertFalse(LogPick.app("--------- beginning of main"));
        // 글에 태그를 흉내 낸 줄
        assertFalse(LogPick.app(line("DeckKeys", "x I DeckGui: 지어낸 글")));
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

    @Test
    void 데스크탑_로그는_데스크탑을_이루는_프로그램만() {
        assertTrue(LogPick.desktop("kwin_core: Failed to initialize compositing"));
        assertTrue(LogPick.desktop("deck-kwin: KWin 이 죽음"));
        assertFalse(LogPick.desktop("지어낸 채팅 글"));
        assertFalse(LogPick.desktop("kwin_core: window caption 지어낸 문서"));
    }
}
