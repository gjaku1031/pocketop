package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import io.github.gjaku1031.pocketop.moonlight.StreamUsage;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.text.TestTexts;
import io.github.gjaku1031.pocketop.ui.TileGrid;
import io.github.gjaku1031.pocketop.usage.UsageRows;
import io.github.gjaku1031.pocketop.usage.UsageSnapshot;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 기기 언어가 영어면 폰 덱 첫 페이지(홈 타일·머리줄·사용량·시계)에 한글이 없다 (#10). 한국어 글은 저마다의 시험이 본다 */
class HomeEnglishTest {
    @BeforeEach void english() { TestTexts.use("en"); }

    private static void noHangul(List<String> texts) {
        for (String t : texts) assertFalse(t != null && t.matches("(?s).*[ㄱ-ㅎㅏ-ㅣ가-힣].*"), t);
    }

    private static List<String> home(PhoneDeckState.Builder b) {
        List<String> out = new ArrayList<>();
        for (TileGrid.Tile t : PhoneDeckTiles.tiles(b.build()).home()) { out.add(t.label); out.add(t.sub); }
        return out;
    }

    @Test void 홈_타일() {
        List<String> on = home(new PhoneDeckState.Builder().app(MonitorApp.DESKTOP, "PC"));
        assertEquals(List.of("Phone terminal", "Ubuntu desktop", "KDE Plasma", "Moonlight", "PC", "Monitor", "None", "Wireless debugging", "On", "Quit", "Notifications", "Nothing new"),
                on.stream().filter(java.util.Objects::nonNull).toList());
        for (PhoneHeadline.Guest g : PhoneHeadline.Guest.values()) {
            noHangul(home(new PhoneDeckState.Builder().app(MonitorApp.DESKTOP, "PC").wireless(false).desktopInstalled(false)
                    .headline(new PhoneHeadline.State(false, g, PacesetterStatus.APPLIED, false))));
        }
    }

    @Test void 머리줄의_알릴_것() {
        PhoneHeadline head = new PhoneHeadline(() -> 0, (ms, r) -> { });
        for (PhoneHeadline.Guest g : PhoneHeadline.Guest.values()) for (PacesetterStatus p : PacesetterStatus.values()) for (boolean lost : new boolean[]{false, true})
            noHangul(List.of(head.text(new PhoneHeadline.State(true, g, p, true).keyboardOff(true).wifiNap(true).pairingLost(lost))));
        assertEquals("The monitor isn’t the reference display — switching now",
                head.text(new PhoneHeadline.State(false, PhoneHeadline.Guest.OK, PacesetterStatus.WORKING, true)));
    }

    @Test void 사용량과_시계() {
        UsageSnapshot s = new UsageSnapshot();
        s.memTotalKb = 8_000_000;
        s.memUsedKb = 4_000_000;
        s.shellNote = "wireless debugging is off";
        List<String> out = new ArrayList<>();
        for (int thermal = 0; thermal <= 6; thermal++) {
            s.thermalStatus = thermal;
            for (UsageRows.Meter m : UsageRows.meters(s)) { out.add(m.label()); out.add(m.text()); }
            for (UsageRows.Row r : UsageRows.of(s, new StreamUsage(60, 1, 4, 3, 18))) { out.add(r.label()); out.add(r.value()); out.add(r.note()); }
        }
        noHangul(out);
        assertEquals("11.28 05:49 (Sat)", SideClock.format(1795812540000L));
    }
}
