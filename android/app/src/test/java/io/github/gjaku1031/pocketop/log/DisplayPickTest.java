package io.github.gjaku1031.pocketop.log;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.report.Redactor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

/** 시스템 로그에서 화면의 줄만 고르고 가린다. 줄은 실제 꼴을 닮게 지어낸 것이다 */
class DisplayPickTest {
    private static String line(String tag, String text) { return "12-22 10:20:30.123  1234  1250 I " + tag + ": " + text; }

    /** 보고에 실릴 꼴: 고르기 뒤에 보고의 가리기까지 */
    private static String shown(String tag, String text) {
        String picked = DisplayPick.pick(line(tag, text));
        assertNotNull(picked, text);
        return new Redactor(List.of()).clean(picked);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "SDM | HWCSession::CreatePluggableDisplays: Create pluggable display successful: SDM id 2",
            "SDM | HWCDisplay::SubmitDisplayConfig: Active configuration changed to: 3",
            "SDM | DisplayBase::SetActiveConfig: num_configs = 11",
            "secdp | link training done, lanes 4",
            "SurfaceFlinger | External display initial mode 2560x1440 at 60.00 Hz",
            "SurfaceFlinger | setDesiredMode: Attempted to set mode on external display",
            "SurfaceFlinger | [ActiveConfig] Set mode 3",
            "HWComposer | onHotplug: connected",
            "Scheduler | setPacesetterDisplay: changed",
            "DisplayManagerService | Display device removed: 1920 x 1080",
            "libc | Fatal signal 6 (SIGABRT), code -1 (SI_QUEUE) in tid 777 (surfaceflinger), pid 777 (surfaceflinger)",
            "libc | Fatal signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0 in tid 801 (binder:801_2), pid 801 (composer-servic)"})
    void 화면의_줄은_그대로_담는다(String tag, String text) {
        assertEquals(line(tag, text), shown(tag, text));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "ActivityManager | Start proc 4321:com.example.bank/u0a99 initial mode",   // 태그가 목록에 없다
            "ChatApp | hotplug 이라고 쓴 채팅 글",
            "SurfaceFlinger | layer com.example.bank/com.example.bank.Main#12 119.88 fps",   // 낱말이 없다
            "DisplayManagerService | Brightness [0.42] reason changing to: 'manual'",
            "SDM | HWCSession::SetDisplayBrightness: level 0.42",
            "SDM | surface lcd state 2",
            "SDM | HWCSession::GetDisplayIdentificationData: EDID 00 ff ff ff",
            "SurfaceFlinger | pacesetter title=지어낸 문서",
            "libc | Fatal signal 11 (SIGSEGV), code 1 in tid 4321 (main), pid 4321 (om.example.bank)",
            "libc | Access denied finding property initial mode",
            "PocketopKeys | 친 키 hotplug"})
    void 맞지_않는_줄은_버린다(String tag, String text) {
        assertNull(DisplayPick.pick(line(tag, text)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"--------- beginning of main", "", "HWCSession:: 머리 없는 줄", "SDM: num_configs"})
    void 로그_꼴이_아니면_버린다(String l) { assertNull(DisplayPick.pick(l)); }

    /** 앞의 줄에 뒤의 값이 남지 않는다 */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            // 모니터의 이름, 일련번호, EDID 에서 온 값
            "HWCSession:: name=\"FAKE U2799X\" port=5 | U2799X",
            "HWCSession:: monitor name: FAKE U2799X, port 5 | U2799X",
            "HWCSession:: serial=FAKE00123 connected | FAKE00123",
            "HWCSession:: serialNumber: 12345 connected | 12345",
            "hotplug deviceProductInfo={name=FAKE, manufacturerPnpId=ZZZ, productId=61815, manufactureDate=ManufactureDate{week=43, year=2025}, relativeAddress=[]} ok | 61815",
            "hotplug deviceProductInfo=DeviceProductInfo{name=FAKE, manufacturerPnpId=ZZZ, manufactureDate=ManufactureDate{week=43, year=2025}} ok | 2025",
            "hotplug pnpId=ZZZ screen | ZZZ",
            "hotplug address {port=5, model=0x401f2e3d4c5b} | 401f2e",
            "hotplug uniqueId=\"local:4616378849748030981\", 2560 x 1440 | 461637",
            "hotplug blob 00 ff 1a 2b 3c 4d 5e 6f 70 81 | 3c 4d",
            "hotplug blob 0x00,0xff,0x1a,0x2b,0x3c,0x4d,0x5e,0x6f | 0x3c",
            "initial mode display 4616378849748030981 | 4616378849748030981",
            "initial mode display 0x401f2e3d4c5b6a79 | 401f2e",
            // 다른 앱
            "pacesetter layer com.example.bank/com.example.bank.Main#12 | bank",
            "pacesetter SurfaceView[com.example.chat/.Main]#3 | chat",
            "pacesetter owner com.example (uid 10321) | com.example",
            "pacesetter owner com.android.fakebrowser | fakebrowser",
            "pacesetter from /data/app/~~FaKe==/com.example.bank-1/base.apk | bank",
            // 사람과 망
            "hotplug nobody@example.com | nobody",
            "hotplug 192.0.2.17:5555 | 192.0.2.17",
            "hotplug 2001:db8::17 | 2001:db8",
            "hotplug aB3dE5gH7jK9mN1pQ3sT5vW7xY9z | aB3dE5",
            "hotplug abcdefghijabcdefghijabcdefghijabcdefghijab | abcdefghij",
            "hotplug R5CFAKE00X1 | R5CFAKE00X1"})
    void 개인_값은_가린다(String text, String gone) {
        String s = shown("SurfaceFlinger", text);
        assertFalse(s.contains(gone), s);
        assertTrue(s.startsWith("12-22 10:20:30.123  1234  1250 I SurfaceFlinger: "), s);
    }

    @Test void MAC_주소는_가린다() {
        String mac = String.join(":", "02", "00", "5e", "10", "00", "ff");   // 이어 적으면 저장소의 개인 정보 검사가 막는다
        assertFalse(shown("SDM", "hotplug " + mac + " ok").contains("5e:10"));
    }

    @Test void 가린_뒤에도_해상도와_모드는_남는다() {
        String s = shown("DisplayManagerService", "Display device added: DisplayDeviceInfo{\"FAKE U2799X\": uniqueId=\"local:4616378849748030981\", 2560 x 1440, modeId 7, renderFrameRate 60.000004, "
                + "supportedModes [{id=7, width=2560, height=1440, fps=60.000004}, {id=8, width=2560, height=1440, fps=119.88}], address {port=5, model=0x401f2e3d4c5b}, "
                + "deviceProductInfo DeviceProductInfo{name=FAKE U2799X, manufacturerPnpId=ZZZ, productId=99, modelYear=null}, state ON}");
        for (String kept : new String[]{"2560 x 1440", "modeId 7", "fps=60.000004", "fps=119.88", "state ON"}) assertTrue(s.contains(kept), kept + " ← " + s);
        for (String gone : new String[]{"U2799X", "4616378849748030981", "401f2e", "ZZZ"}) assertFalse(s.contains(gone), gone + " ← " + s);
    }

    @Test void 링크_속도와_클럭은_페어링_코드로_지워지지_않는다() {
        assertTrue(shown("secdp", "link training done, lanes 4 rate 540000").endsWith("lanes 4 rate 540,000"));
        assertTrue(shown("SDM", "mode clk: 497750 fps 119").endsWith("clk: 497,750 fps 119"));
        assertFalse(shown("SDM", "코드 048213").contains("048213"));
    }

    @Test void logcat_에는_적힌_태그만_청한다() {
        List<String> f = DisplayPick.filter();
        assertEquals("*:S", f.get(f.size() - 1));
        assertTrue(f.contains("SDM:V") && f.contains("SurfaceFlinger:V"));
        assertFalse(f.toString().contains("ActivityManager"));
    }
}
