package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** dumpsys SurfaceFlinger 의 화면 목록·Scheduler 읽기 (#242). 줄 모양은 11-29·11-30 이 폰(S24U)의 덤프에서 옮겼다 */
class SfDumpTest {
    static final String PHONE = "4630946315032985731", MONITOR = "4616378849748030981";

    /** dumpsys SurfaceFlinger --displays (전체 덤프의 "Displays" 칸과 같은 모양) */
    static final String DISPLAYS = String.join("\n",
            "Displays (2 entries)",
            "mBuiltInDisplayCount: 1",
            "Display " + PHONE,
            "    port=131",
            "    connectionType=Internal",
            "    colorModes=",
            "        ColorMode::NATIVE",
            "    deviceProductInfo={name=\"\", manufacturerPnpId=QCM, productId=1, manufactureWeek=27, manufactureYear=2006, relativeAddress=[]}",
            "    name=\"\"",
            "    powerMode=ON",
            "",
            "Display " + MONITOR,
            "    port=5",
            "    connectionType=External",
            "    colorModes=",
            "        ColorMode::NATIVE",
            "    deviceProductInfo={name=\"DELL S2725DC\", manufacturerPnpId=DEL, productId=61815, manufactureWeek=43, manufactureYear=2025, relativeAddress=[]}",
            "    name=\"DELL S2725DC\"",
            "    powerMode=ON",
            "    renderRate=60.00 Hz",
            "    activeMode={id=0, hwcId=0, resolution=2560x1440, vsyncRate=60.00 Hz, dpi=108.92x108.86, group=2560, vrrConfig=N/A, hdrOutputType=INVALID}",
            "    displayModes=",
            "        {id=0, hwcId=0, resolution=2560x1440, vsyncRate=60.00 Hz, dpi=108.92x108.86, group=2560, vrrConfig=N/A, hdrOutputType=INVALID}",
            "        {id=2, hwcId=2, resolution=2560x1440, vsyncRate=120.00 Hz, dpi=108.92x108.86, group=2560, vrrConfig=N/A, hdrOutputType=INVALID}",
            "");

    @Test
    void 외부_화면의_지금_모드() {
        // #271: 연결 순간 경주의 판정 — SF 가 모니터를 어느 HWC 모드로 읽었나 (줄 모양은 11-30 덤프)
        SfDump.ActiveMode m = SfDump.externalActiveMode(DISPLAYS);
        assertEquals(0, m.hwcId());
        assertEquals("2560x1440", m.resolution());
        assertEquals(60.0, m.hz(), 0.001);
        String won = DISPLAYS.replace("activeMode={id=0, hwcId=0, resolution=2560x1440, vsyncRate=60.00 Hz",
                "activeMode={id=2, hwcId=2, resolution=2560x1440, vsyncRate=120.00 Hz");
        assertEquals(2, SfDump.externalActiveMode(won).hwcId());
        assertEquals(120.0, SfDump.externalActiveMode(won).hz(), 0.001);
    }

    @Test
    void 외부_화면이_없거나_activeMode_줄이_없으면_지금_모드는_null() {
        // 폰 화면의 activeMode 를 모니터 것으로 읽지 않는다
        String phoneOnly = DISPLAYS.substring(0, DISPLAYS.indexOf("Display " + MONITOR))
                + "    activeMode={id=9, hwcId=9, resolution=1080x2340, vsyncRate=60.00 Hz, dpi=381.00x378.57, group=1080, vrrConfig=N/A, hdrOutputType=INVALID}\n";
        assertNull(SfDump.externalActiveMode(phoneOnly));
        assertNull(SfDump.externalActiveMode(DISPLAYS.replace("    activeMode=", "    otherMode=")));
        assertNull(SfDump.externalActiveMode(""));
    }

    @Test
    void 모드_표는_겹치는_것도_소수점도_그대로이고_모니터의_이름은_없다() {
        String two = "        {id=2, hwcId=2, resolution=2560x1440, vsyncRate=120.00 Hz, dpi=108.92x108.86, group=2560, vrrConfig=N/A, hdrOutputType=INVALID}";
        String dump = DISPLAYS.replace(two, two + "\n" + two.replace("id=2, hwcId=2", "id=3, hwcId=3") + "\n" + two.replace("id=2, hwcId=2", "id=4, hwcId=4").replace("120.00", "119.88").replace(", group=2560", ""));
        assertEquals(java.util.List.of("지금 id=0 hwcId=0 2560x1440 60.00Hz group=2560", "id=0 hwcId=0 2560x1440 60.00Hz group=2560", "id=2 hwcId=2 2560x1440 120.00Hz group=2560",
                "id=3 hwcId=3 2560x1440 120.00Hz group=2560", "id=4 hwcId=4 2560x1440 119.88Hz"), SfDump.externalModes(dump));
        assertNull(SfDump.externalModes(DISPLAYS.substring(0, DISPLAYS.indexOf("Display " + MONITOR))), "모니터가 없다");
        assertEquals(java.util.List.of(), SfDump.externalModes(DISPLAYS_13), "이 꼴에는 모드 줄이 없다");
    }

    @Test
    void 화면마다의_전원_상태() {
        assertEquals(java.util.List.of("화면 " + PHONE + " Internal powerMode=ON", "화면 " + MONITOR + " External powerMode=ON"), SfDump.powers(DISPLAYS));
        assertEquals(java.util.List.of("화면 " + PHONE + " internal powerMode=ON", "화면 " + MONITOR + " external powerMode=ON"), SfDump.powers(DISPLAYS_13));
    }

    @Test
    void 외부_화면의_물리_id() {
        SfDump.Display d = SfDump.externalDisplay(DISPLAYS);
        assertEquals(Long.parseUnsignedLong(MONITOR), d.id());
        assertEquals(MONITOR, d.idText());
        assertEquals("DELL S2725DC", d.name());
    }

    /** 안드로이드 13 의 --displays: 머리 줄에 종류와 이름이 같이 있다 (AOSP android13-release 의 DisplayDevice::dump) */
    static final String DISPLAYS_13 = String.join("\n",
            "Display " + PHONE + " (internal, primary, \"Built-in Screen\")",
            "   deviceProductInfo={}",
            "   powerMode=ON",
            "   activeModeId=0",
            "",
            "Display " + MONITOR + " (external, \"DELL S2725DC\")",
            "   deviceProductInfo={name=\"DELL S2725DC\", manufacturerPnpId=DEL, productId=61815, manufactureWeek=43, manufactureYear=2025, relativeAddress=[]}",
            "   powerMode=ON",
            "   activeModeId=0",
            "",
            "Display 11529215046312967684 (virtual, \"record\")",
            "   powerMode=ON",
            "");

    @Test
    void 안드로이드_13_의_외부_화면() {
        SfDump.Display d = SfDump.externalDisplay(DISPLAYS_13);
        assertEquals(MONITOR, d.idText());
        assertEquals("DELL S2725DC", d.name());
        assertNull(SfDump.externalDisplay(DISPLAYS_13.substring(0, DISPLAYS_13.indexOf("Display " + MONITOR))), "폰 화면만");
        assertNull(SfDump.externalDisplay(DISPLAYS_13.replace("(external", "(virtual")), "가상 화면은 모니터가 아니다");
    }

    @Test
    void 외부_화면이_없으면_null() {
        String phoneOnly = DISPLAYS.substring(0, DISPLAYS.indexOf("Display " + MONITOR));
        assertNull(SfDump.externalDisplay(phoneOnly));
        assertNull(SfDump.externalDisplay(""));
    }

    @Test
    void 전체_덤프에서도_화면_칸만_본다() {
        // --displays 를 모르는 SF 는 전체를 내놓는다. 다른 칸의 "Display <id> …" 줄은 머리 줄이 아니다
        String full = String.join("\n",
                "Display identification data:",
                "Display " + PHONE + " (HWC display 0): port=131 pnpId=QCM screenPartStatus=UNSUPPORTED displayName=\"\"",
                "Display " + MONITOR + " (HWC display 1): port=5 pnpId=DEL screenPartStatus=UNSUPPORTED displayName=\"DELL S2725DC\"",
                "",
                DISPLAYS,
                "Display " + PHONE + " HWC layers (top to bottom):",
                "Display " + MONITOR + " (physical, \"DELL S2725DC\")",
                "    connectionType=Internal");
        assertEquals(MONITOR, SfDump.externalDisplay(full).idText());
    }

    /** dumpsys SurfaceFlinger --scheduler 의 Policy 칸 */
    static String scheduler(String pacesetter, String forced) {
        return String.join("\n",
                "Features",
                "    PresentFences=true",
                "",
                "Policy",
                "    pacesetterDisplayId=" + pacesetter,
                "    forcedPacesetterDisplayId=" + forced,
                "    layerHistory={size=165, active=6}",
                "\tdisplayArea=2527200",
                "",
                "Pacesetter Display " + pacesetter,
                "    PassiveMode=1",
                "");
    }

    @Test
    void 기준_화면이_폰이고_강제_없음() {
        SfDump.Scheduler s = SfDump.scheduler(scheduler(PHONE, "nullopt"));
        assertEquals(Long.parseUnsignedLong(PHONE), s.pacesetter());
        assertNull(s.forced());
        assertEquals("기준 " + PHONE + ", 강제 없음", s.describe().get());
    }

    @Test
    void 강제로_모니터() {
        // 11-30 실측: sfdo force-pacesetter 뒤의 덤프
        SfDump.Scheduler s = SfDump.scheduler(scheduler(MONITOR, MONITOR));
        assertEquals(Long.parseUnsignedLong(MONITOR), s.pacesetter());
        assertEquals(Long.parseUnsignedLong(MONITOR), s.forced());
        assertEquals("기준 " + MONITOR + ", 강제 " + MONITOR, s.describe().get());
    }

    @Test
    void 칸이_없으면_모름() {
        SfDump.Scheduler s = SfDump.scheduler("Can't find command --scheduler");
        assertNull(s.pacesetter());
        assertNull(s.forced());
        assertEquals("기준 모름, 강제 없음", s.describe().get());
    }
}
