package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import io.github.gjaku1031.pocketop.camera.CameraList;
import io.github.gjaku1031.pocketop.connect.MachineLines;
import io.github.gjaku1031.pocketop.connect.MachineStats;
import io.github.gjaku1031.pocketop.connect.SshCheck;
import io.github.gjaku1031.pocketop.media.BlockReasons;
import io.github.gjaku1031.pocketop.media.MediaInUse;
import io.github.gjaku1031.pocketop.media.MicChoice;
import io.github.gjaku1031.pocketop.moonlight.StreamUsage;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.text.TestTexts;
import io.github.gjaku1031.pocketop.ui.TileGrid;
import io.github.gjaku1031.pocketop.usage.ClaudeUsage;
import io.github.gjaku1031.pocketop.usage.UsageRows;
import io.github.gjaku1031.pocketop.usage.UsageSnapshot;
import io.github.gjaku1031.pocketop.widget.WidgetValue;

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
        for (TileGrid.Tile t : PhoneDeckTiles.tiles(b.build()).home()) if (!t.isBlank()) { out.add(t.label); out.add(t.sub); }
        return out;
    }

    @Test void 홈_타일() {
        List<String> on = home(new PhoneDeckState.Builder().app(MonitorApp.DESKTOP, "PC"));
        assertEquals(List.of("Phone terminal", "Ubuntu desktop", "KDE Plasma", "Monitor", "None", "Notifications", "Nothing new", "Market", "Settings", "Quit", "Game streaming", "PC"),
                on.stream().filter(java.util.Objects::nonNull).toList());
        for (PhoneHeadline.Guest g : PhoneHeadline.Guest.values()) {
            noHangul(home(new PhoneDeckState.Builder().app(MonitorApp.DESKTOP, "PC").wireless(false).desktopInstalled(false)
                    .headline(new PhoneHeadline.State(false, g, PacesetterStatus.APPLIED, false))));
        }
    }

    @Test void 머리줄의_알릴_것() {
        PhoneHeadline head = new PhoneHeadline(() -> 0, (ms, r) -> { });
        for (PhoneHeadline.Guest g : PhoneHeadline.Guest.values()) for (PacesetterStatus p : PacesetterStatus.values()) for (boolean lost : new boolean[]{false, true})
            noHangul(List.of(head.text(new PhoneHeadline.State(true, g, p, true).keyboardOff(true).wifiNap(true, lost).vpnLoss(true).pairingLost(lost))));
        assertEquals("The monitor isn’t the reference display — switching now",
                head.text(new PhoneHeadline.State(false, PhoneHeadline.Guest.OK, PacesetterStatus.WORKING, true)));
        PhoneHeadline.State quiet = new PhoneHeadline.State(false, PhoneHeadline.Guest.OK, PacesetterStatus.APPLIED, false);
        assertEquals("Wi-Fi keeps pausing — try turning off mobile data", head.text(quiet.wifiNap(true, true)));
        assertEquals("Wi-Fi keeps pausing — try changing the router’s 5 GHz channel", head.text(quiet.wifiNap(true, false)));
    }

    @Test void 마이크와_카메라_이름() {
        List<String> out = new ArrayList<>();
        List<MicChoice.Dev> mics = new ArrayList<>();
        for (int type = 1; type <= 26; type++) mics.add(new MicChoice.Dev(type, type, type % 2 == 0 ? "Buds" : ""));
        for (MicChoice.Entry e : MicChoice.list(mics)) out.add(e.label);
        for (String key : new String[]{"builtin", "mute", "7:Buds", "99:1"}) out.add(MicChoice.label(key));
        List<CameraList.Cam> cams = List.of(new CameraList.Cam("0", 1, 24), new CameraList.Cam("1", 0, 24), new CameraList.Cam("2", 1, 13), new CameraList.Cam("3", 0, 13),
                new CameraList.Cam("4", 1, 72), new CameraList.Cam("5", 0, 72), new CameraList.Cam("6", 1, 25), new CameraList.Cam("7", 2, 0), new CameraList.Cam("8", 2, 0));
        for (CameraList.Entry e : CameraList.list(cams)) out.add(e.label);
        for (String key : new String[]{"front", "back", "usb", "off", "back:ultrawide", "back:tele3"}) out.add(CameraList.label(key, List.of()));
        for (MediaInUse.Kind k : MediaInUse.Kind.values()) out.add(BlockReasons.permission(k).get());
        noHangul(out);
        assertEquals(List.of("Front", "Front ultra-wide", "Front telephoto 3×", "Back", "Back ultra-wide", "Back telephoto 3×", "Back 2", "USB camera", "USB camera 2", "Off"),
                CameraList.list(cams).stream().map(e -> e.label).toList());
    }

    @Test void 머신과_동기화() {
        List<String> out = new ArrayList<>();
        for (SshCheck.State s : SshCheck.State.values()) out.add(MachineLines.right(s, -1));
        for (MachineStats.Path p : MachineStats.Path.values()) out.add(p.text());
        for (long sec : new long[]{-1, 5, 300, 7_300, 200_000}) out.add(ClaudeUsage.synced(sec, "ok"));
        noHangul(out);
        assertEquals("5m ago · 429", ClaudeUsage.synced(300, "429"));
    }

    @Test void 사용량과_시계() {
        UsageSnapshot s = new UsageSnapshot();
        s.memTotalKb = 8_000_000;
        s.memUsedKb = 4_000_000;
        s.shellNote = "wireless debugging is off";
        List<String> out = new ArrayList<>();
        for (int thermal = 0; thermal <= 6; thermal++) {
            s.thermalStatus = thermal;
            for (WidgetValue.Bar m : UsageRows.meters(s)) { out.add(m.label()); out.add(m.text()); }
            for (WidgetValue.Line r : UsageRows.of(s, new StreamUsage(60, 1, 4, 3, 18))) { out.add(r.label()); out.add(r.value()); out.add(r.note()); }
        }
        noHangul(out);
        assertEquals("11.28 05:49 (Sat)", SideClock.format(1795812540000L));
        assertEquals(java.util.List.of("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"), io.github.gjaku1031.pocketop.ui.TopBarLine.days(), "데스크탑 시계의 요일");
    }
}
