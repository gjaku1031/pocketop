package io.github.gjaku1031.pocketop.screen.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.screen.phone.MonitorSummary;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Group;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Row;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Values;
import io.github.gjaku1031.pocketop.pacesetter.Known;
import io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter.Pairing;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.phonefiles.PhoneFilesSwitch;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.TermTheme;
import io.github.gjaku1031.pocketop.text.TestTexts;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/** 설정 화면의 항목과 누름 (#15) */
class SettingsPageTest {
    private static Values values(Map<String, ?> stored, boolean dev, boolean skip) { return values(stored, dev, skip, SettingsPage.Connection.NONE); }

    private static Values values(Map<String, ?> stored, boolean dev, boolean skip, SettingsPage.Connection c) { return values(stored, dev, skip, c, SettingsUbuntu.Ubuntu.NONE); }

    private static Values values(Map<String, ?> stored, boolean dev, boolean skip, SettingsPage.Connection c, SettingsUbuntu.Ubuntu u) {
        return new Values(stored, TermTheme.BUILT_IN, dev, skip, "0.1", "", c, u);
    }

    /** 데스크톱이 깔렸고 영상 하드웨어 해독을 확인한 폰 */
    private static final SettingsUbuntu.Ubuntu VIDEO = video(true, null);

    private static SettingsUbuntu.Ubuntu video(boolean can, String note) {
        return new SettingsUbuntu.Ubuntu(true, "26.04.1", 1, false, true, true, true, null, false, null, null, "", null, can, note == null ? null : new io.github.gjaku1031.pocketop.guest.UbuntuSetup.Note(note, note.equals("확인")), false);
    }

    @Test void 영상_해독은_확인한_폰에서만_스위치이고_못_쓰는_동안_그렇다고_보인다() {
        SettingsPage.Connection c = SettingsPage.Connection.NONE;
        Row off = row("videoDecode", values(Map.of(), false, false, c, VIDEO));
        assertFalse(off.on(), "기본은 끔");
        assertEquals(SettingsPage.set("videoDecode", "on"), SettingsPage.press(off).args());
        Row on = row("videoDecode", values(Map.of("videoDecode", "on"), false, false, c, video(true, "받는 중")));
        assertEquals("지금은 영상을 CPU로 해독", on.sub());
        assertTrue(on.info().startsWith("받는 중\n\n"), on.info());
        Row checking = row("videoDecode", values(Map.of("videoDecode", "on"), false, false, c, video(true, "확인")));
        assertEquals("확인 중…", checking.sub(), "아직 모르는데 된다고도 안 된다고도 하지 않는다");
        Values other = values(Map.of("videoDecode", "on"), false, false, c, video(false, null));
        assertEquals(null, row("videoDecode", other));
        assertEquals(SettingsPage.Kind.INFO, row("video_decode_unable", other).kind());
        assertEquals(null, row("video_decode_unable", values(Map.of(), false, false)), "데스크톱이 없으면 줄이 없다");
    }

    @Test void 가상_머신_판의_영상_해독도_같은_스위치이고_이_판의_설명을_보인다() {
        SettingsPage.Connection c = SettingsPage.Connection.NONE;
        Row off = row("videoDecode", values(Map.of(), false, false, c, inVm(true)));
        assertFalse(off.on(), "기본은 끔");
        assertFalse(off.info().contains("4MB"), off.info());
        assertEquals("이 폰에 하드웨어 해독기 없음", row("video_decode_unable", values(Map.of(), false, false, c, inVm(false))).value());
    }

    private static SettingsUbuntu.Ubuntu inVm(boolean chip) {
        return new SettingsUbuntu.Ubuntu(true, "26.04.1", 1, false, true, true, true, null, false, null, null, "", null, chip, null, true);
    }

    private static Row row(String id, Values v) {
        for (Group g : Group.values()) for (Row r : SettingsPage.rows(g, v)) if (r.id().equals(id)) return r;
        return null;
    }

    @Test void 줄이_있는_묶음만_보인다() {
        assertEquals(List.of(Group.LOOK, Group.TERMINAL, Group.INPUT, Group.MONITOR, Group.UBUNTU, Group.CONNECTION, Group.ABOUT), SettingsPage.groups(values(Map.of(), false, false)));
    }

    private static List<String> ids(Group g, Values v) { return SettingsPage.rows(g, v).stream().map(Row::id).toList(); }

    @Test void 예전_모양의_줄은_셋으로_나뉘어_빠짐없이_있다() {
        Values v = values(Map.of(), false, false);
        assertEquals(List.of("phoneColor", "sideColumn", "language"), ids(Group.LOOK, v), "배경 사진은 0.6.0 에서 없앰");
        assertEquals(List.of("phoneTextSize", "termTheme", "termFont"), ids(Group.TERMINAL, v), "결정 114: 글자 크기·색 테마·글꼴만");
        assertEquals(List.of("hangulToggle", "mouseSpeed", "cursorScale", "shellInput"), ids(Group.INPUT, v));
    }

    /** 묶음 이름이 '터미널' 이라 줄 이름에 되풀이하지 않는다. 어느 터미널인지 덧붙이던 글 줄은 12-21 사용자가 뺐다 (군말) */
    @Test void 폰_터미널의_줄은_이름에_터미널을_되풀이하지_않는다() {
        for (String lang : List.of("ko", "en")) {
            TestTexts.use(lang);
            List<Row> rows = SettingsPage.rows(Group.TERMINAL, values(Map.of(), false, false));
            for (Row r : rows) assertFalse(r.label().matches("(?i).*(터미널|terminal).*"), r.label());
        }
    }

    /** 저장 열쇠와 값은 글 그대로 적는다: 상수를 쓰면 열쇠가 바뀌어도 이 시험이 모른다 */
    @Test void 묶음을_나누기_앞에_고른_값이_그대로_보인다() {
        TermTheme theme = TermTheme.BUILT_IN.get(1);
        Values v = values(Map.of("phoneTextSize", 28, "termTheme", theme.name, "termFont", "d2coding", "mouseSpeed", 2.5f,
                "cursorScale", 1.5f, "phoneColor", "black", "language", "en"), false, false);
        assertEquals("28px", row("phoneTextSize", v).value());
        assertEquals(theme.label(), row("termTheme", v).value());
        assertEquals("D2Coding", row("termFont", v).value());
        assertEquals("2.5×", row("mouseSpeed", v).value());
        assertEquals("1.5×", row("cursorScale", v).value());
        assertEquals("검정", row("phoneColor", v).value());
        assertEquals("English", row("language", v).value());
    }

    @Test void 저장된_값을_보이고_없으면_기본값() {
        Values v = values(Map.of(), false, false);
        assertEquals("남색", row(PocketopSettings.PHONE_COLOR, v).value());
        assertEquals("기기 따라", row(PocketopSettings.LANGUAGE, v).value());
        assertEquals(TermTheme.BUILT_IN.get(0).label(), row(PocketopSettings.TERM_THEME, v).value());
        v = values(Map.of(PocketopSettings.PHONE_COLOR, "black", PocketopSettings.LANGUAGE, "en", PocketopSettings.PHONE_TEXT_SIZE, 28, PocketopSettings.TERM_THEME, "지운 테마"), false, false);
        assertEquals("검정", row(PocketopSettings.PHONE_COLOR, v).value());
        assertEquals("English", row(PocketopSettings.LANGUAGE, v).value());
        assertEquals("28px", row(PocketopSettings.PHONE_TEXT_SIZE, v).value());
        assertEquals(TermTheme.BUILT_IN.get(0).label(), row(PocketopSettings.TERM_THEME, v).value(), "없는 테마면 실제로 쓰는 것");
        assertEquals(List.of("black"), SettingsPage.options(PocketopSettings.PHONE_COLOR, v).stream().filter(SettingsPage.Option::on).map(SettingsPage.Option::value).toList());
    }

    @Test void 배경색은_검정_남색과_직접_고르기다() {
        Values none = values(Map.of(), false, false);
        List<SettingsPage.Option> o = SettingsPage.options(PocketopSettings.PHONE_COLOR, none);
        assertEquals(List.of("black", "navy", SettingsPage.CUSTOM_COLOR), o.stream().map(SettingsPage.Option::value).toList());
        assertEquals("직접 고르기", o.get(2).label());
        assertEquals(List.of("navy"), o.stream().filter(SettingsPage.Option::on).map(SettingsPage.Option::value).toList());
    }

    @Test void 직접_고른_색은_색_코드로_보이고_직접_고르기에_표가_있다() {
        Values v = values(Map.of(PocketopSettings.PHONE_COLOR, "#203040"), false, false);
        assertEquals("색 코드 #203040", row(PocketopSettings.PHONE_COLOR, v).value());
        List<SettingsPage.Option> on = SettingsPage.options(PocketopSettings.PHONE_COLOR, v).stream().filter(SettingsPage.Option::on).toList();
        assertEquals(List.of(SettingsPage.CUSTOM_COLOR), on.stream().map(SettingsPage.Option::value).toList());
        assertEquals("직접 고르기 #203040", on.get(0).label());
    }

    @Test void 글자_크기는_범위_끝에서_멈춘다() {
        PocketopSettings.Slider s = (PocketopSettings.Slider) PocketopSettings.item(PocketopSettings.PHONE_TEXT_SIZE);
        Values top = values(Map.of(PocketopSettings.PHONE_TEXT_SIZE, (int) s.max), false, false);
        assertEquals(String.valueOf((int) s.max), SettingsPage.step(PocketopSettings.PHONE_TEXT_SIZE, 1, top).get("value"));
        assertEquals(String.valueOf((int) (s.max - s.step)), SettingsPage.step(PocketopSettings.PHONE_TEXT_SIZE, -1, top).get("value"));
    }

    @Test void 소수_설정은_한_칸씩_가고_끝에서_멈춘다() {
        float at = 1.0f;
        for (int i = 0; i < 4; i++) at = Float.parseFloat(SettingsPage.step(PocketopSettings.CURSOR_SCALE, 1, values(Map.of(PocketopSettings.CURSOR_SCALE, at), false, false)).get("value"));
        assertEquals("1.25", SettingsPage.step(PocketopSettings.CURSOR_SCALE, 1, values(Map.of(PocketopSettings.CURSOR_SCALE, 1.15f), false, false)).get("value"));
        assertEquals(1.4f, at);
        assertEquals("1.4×", row(PocketopSettings.CURSOR_SCALE, values(Map.of(PocketopSettings.CURSOR_SCALE, at), false, false)).value());
        assertEquals("4.00", SettingsPage.step(PocketopSettings.MOUSE_SPEED, 1, values(Map.of(PocketopSettings.MOUSE_SPEED, 4.0f), false, false)).get("value"));
    }

    /** 설정 항목마다 사람이 바꿀 화면이 있어야 한다 (#31). 여기 적은 것은 다른 화면에 있다 */
    @Test void 설정_화면에_없는_항목은_까닭이_있다() {
        java.util.Set<String> elsewhere = java.util.Set.of(PocketopSettings.CAMERA_FACING, PocketopSettings.CAMERA_ORIENTATION, PocketopSettings.MIC_DEVICE);   // 데스크탑 페이지의 타일
        Values v = values(Map.of(), false, false, new SettingsPage.Connection(Known.ON, Pairing.PAIRED, PacesetterStatus.APPLIED), VIDEO).monitor(dell(120, 120));
        for (PocketopSettings.Item i : PocketopSettings.ITEMS) {
            if (i.key.equals(PocketopSettings.WIRELESS_AUTO_OFF)) continue;   // 늘 하는 동작이라 화면이 없다, 명령으로만 (아래 시험)
            if (i.key.equals(PocketopSettings.VIDEO_ENCODE)) continue;        // 견주는 중이라 명령으로만 (ADR-0087 결정 8)
            assertEquals(!elsewhere.contains(i.key), row(i.key, v) != null, i.key);
        }
    }

    @Test void 무선_디버깅_스스로_끄기는_개발자_옵션을_켜도_줄이_없다() {
        // 결정 131: 보안을 위한 늘 하는 동작. 끄는 것은 settings set wirelessAutoOff off 뿐
        assertEquals(null, row(PocketopSettings.WIRELESS_AUTO_OFF, values(Map.of(), false, false)));
        assertEquals(null, row(PocketopSettings.WIRELESS_AUTO_OFF, values(Map.of(PocketopSettings.DEVELOPER, true), true, false)));
    }

    private static MonitorSummary dell(double hz, int picked) {
        return new MonitorSummary("DELL S2725DC", 2560, 1440, hz, List.of(60, 120, 144), picked, null);
    }

    @Test void 주사율_줄은_바꿀_수_있다는_것과_할_일을_보인다() {
        Row r = row(PocketopSettings.MONITOR_HZ, values(Map.of(), false, false).monitor(dell(119.998, 120)));
        assertEquals(SettingsPage.Kind.CHANGE, r.kind());
        assertEquals("120Hz", r.value());
        assertEquals(null, r.sub());
        assertEquals(SettingsPage.Press.What.RATES, SettingsPage.press(r).what());
        Row waiting = row(PocketopSettings.MONITOR_HZ, values(Map.of(), false, false).monitor(dell(119.998, 144)));
        assertEquals("120Hz · 케이블을 다시 꽂으면 144Hz", waiting.value());
        assertEquals("다음 연결부터 적용", waiting.sub());
        assertTrue(waiting.info().contains("무선 디버깅"), "다시 꽂아도 안 걸리는 까닭까지 (ⓘ)");
    }

    @Test void 물러난_모니터는_줄에_상태가_보이고_다시_시도할_수_있다() {
        Values v = values(Map.of(), false, false).monitor(dell(60, 120).held(120));
        Row r = row(PocketopSettings.MONITOR_HZ, v);
        assertEquals("60Hz · 120Hz 유지 안 됨", r.value());
        assertEquals(null, r.sub(), "다시 꽂아도 120 이 되지 않으니 그렇게 말하지 않는다");
        Row retry = row("monitor_rate_retry", v);
        assertEquals("다음 연결부터 120Hz", retry.sub());
        assertEquals("monitor_retry", SettingsPage.press(retry).command());
        // 켜졌다 꺼졌다 해서 뽑아 둔 채로도
        assertEquals("monitor_retry", SettingsPage.press(row("monitor_rate_retry", v.monitor(new MonitorSummary(null, 0, 0, 0, List.of(), 120, null, 120, false)))).command());
        assertEquals(null, row("monitor_rate_retry", v.monitor(dell(60, 120))), "물러난 적 없으면 줄이 없다");
        assertEquals("60Hz · 케이블을 다시 꽂으면 120Hz", row(PocketopSettings.MONITOR_HZ, v.monitor(dell(60, 120))).value());
    }

    @Test void 고를_수_없는_폰의_주사율_줄은_목록_보기다() {
        Row r = row(PocketopSettings.MONITOR_HZ, values(Map.of(), false, false).monitor(dell(60, 0)));
        assertEquals(SettingsPage.Kind.VIEW, r.kind());
        assertEquals(SettingsPage.Press.What.RATES, SettingsPage.press(r).what());
    }

    private static final SettingsPage.Connection PAIRED = new SettingsPage.Connection(Known.ON, Pairing.PAIRED, PacesetterStatus.APPLIED);

    private static List<String> monitorRows(Values v) { return SettingsPage.rows(Group.MONITOR, v).stream().map(Row::id).toList(); }

    @Test void 모니터_묶음은_정보와_주사율과_기준_화면과_알림이다() {
        Values v = values(Map.of(), false, false, PAIRED).monitor(dell(119.998, 120));
        assertEquals(List.of("monitor_name", "monitor_resolution", PocketopSettings.MONITOR_HZ, PocketopSettings.PHONE_SCREEN_OFF, PocketopSettings.PACESETTER, "pacesetter_again"), monitorRows(v));
        assertEquals("DELL S2725DC", row("monitor_name", v).value());
        assertEquals("2560×1440", row("monitor_resolution", v).value());
        Values waking = v.monitor(new MonitorSummary("DELL", 2560, 1440, 0, List.of(60), 60, "모니터 깨어나는 중"));
        Row state = SettingsPage.rows(Group.MONITOR, waking).get(0);
        assertEquals("모니터 깨어나는 중", state.value());
        assertEquals(SettingsPage.Kind.PROBLEM, state.kind());
    }

    @Test void 모니터가_없어도_모니터_묶음은_멀쩡하다() {
        Values v = values(Map.of(), false, false, PAIRED);
        assertEquals(List.of("cable_help", "monitor_name", PocketopSettings.PHONE_SCREEN_OFF, PocketopSettings.PACESETTER, "pacesetter_again"), monitorRows(v));
        assertEquals("연결된 모니터 없음", row("monitor_name", v).value());
    }

    @Test void 모니터가_없을_때만_케이블_안내_줄이_있다() {
        Values v = values(Map.of(), false, false, PAIRED);
        Row r = row("cable_help", v);
        assertEquals("모니터가 보이지 않음", r.label());
        assertEquals(null, r.sub());
        assertEquals(SettingsPage.Press.What.CABLE_HELP, SettingsPage.press(r).what());
        Row plugged = row("cable_help", v.monitor(new MonitorSummary(null, 0, 0, 0, List.of(), 120, null, 0, true)));
        assertEquals("연결은 보이지만 모니터가 보이지 않음", plugged.sub());
        assertEquals(null, row("cable_help", v.monitor(dell(120, 120))));
    }

    @Test void 기준_화면의_지금은_켜고_끄는_줄이_없거나_다시_걸_수_없어도_보인다() {
        Values notUsed = values(Map.of(PocketopSettings.WIRELESS_USE, "off"), false, false, new SettingsPage.Connection(Known.OFF, Pairing.PAIRED, PacesetterStatus.NOT_USED));
        assertEquals(List.of("cable_help", "monitor_name", PocketopSettings.PHONE_SCREEN_OFF, "pacesetter_state"), monitorRows(notUsed));
        assertTrue(row("pacesetter_state", notUsed).info().contains("‘무선 디버깅’"), "무엇을 하면 되는지");
        Values notPaired = values(Map.of(), false, false, new SettingsPage.Connection(Known.ON, Pairing.NONE, PacesetterStatus.NOT_PAIRED));
        assertEquals(List.of("cable_help", "monitor_name", PocketopSettings.PHONE_SCREEN_OFF, PocketopSettings.PACESETTER, "pacesetter_state"), monitorRows(notPaired));
        Values off = values(Map.of(PocketopSettings.PACESETTER, "off"), false, false, PAIRED);
        assertEquals(List.of("cable_help", "monitor_name", PocketopSettings.PHONE_SCREEN_OFF, PocketopSettings.PACESETTER), monitorRows(off), "끈 것은 스위치가 말한다");
    }

    @Test void USB_디버깅이_확실하지_않으면_폰_화면_줄이_어둡게만이라고_말한다() {
        java.util.function.Function<Known, String> sub = usb -> row(PocketopSettings.PHONE_SCREEN_OFF, values(Map.of(), false, false,
                new SettingsPage.Connection(Known.ON, Pairing.PAIRED, PacesetterStatus.APPLIED, null, null, false, Known.ON, usb))).sub();
        assertEquals(null, sub.apply(Known.ON));
        assertEquals("USB 디버깅 꺼짐 — 어둡게만", sub.apply(Known.OFF));
        assertEquals("USB 디버깅 확인 안 됨 — 어둡게만", sub.apply(Known.UNKNOWN));
    }

    @Test void 한_줄은_한_묶음에만_있다() {
        Values v = values(Map.of(PocketopSettings.DEVELOPER, true), true, true, PAIRED).monitor(dell(120, 144));
        List<String> ids = new java.util.ArrayList<>();
        for (Group g : Group.values()) for (Row r : SettingsPage.rows(g, v)) ids.add(r.id());
        assertEquals(new java.util.HashSet<>(ids).size(), ids.size(), ids.toString());
    }

    @Test void 건너뛰기는_개발판에서_개발자_옵션을_켰을_때만() {
        assertEquals(null, row("skip", values(Map.of(), true, false)));
        assertEquals(null, row("skip", values(Map.of(PocketopSettings.DEVELOPER, true), false, false)));
        Row r = row("skip", values(Map.of(PocketopSettings.DEVELOPER, true), true, true));
        assertTrue(r.on());
        assertEquals(SettingsPage.Press.What.SKIP, SettingsPage.press(r).what());
    }

    @Test void 개발자_옵션은_켜고_끄는_명령을_부른다() {
        assertEquals("developer_on", SettingsPage.press(row(PocketopSettings.DEVELOPER, values(Map.of(), false, false))).command());
        assertEquals("developer_off", SettingsPage.press(row(PocketopSettings.DEVELOPER, values(Map.of(PocketopSettings.DEVELOPER, true), false, false))).command());
        assertEquals(SettingsPage.Press.What.REPORT, SettingsPage.press(row("report", values(Map.of(), false, false))).what());
    }

    @Test void 무선_디버깅_쓰기와_자동_시작은_같은_명령으로_뒤집는다() {
        Row use = row(PocketopSettings.WIRELESS_USE, values(Map.of(), false, false));
        assertTrue(use.on(), "기본은 켬");
        assertEquals(new SettingsPage.Press(SettingsPage.Press.What.COMMAND, SettingsPage.SET, SettingsPage.set(PocketopSettings.WIRELESS_USE, "off")), SettingsPage.press(use.flip()),
                "켜진 무선 디버깅 줄은 오른쪽 켬·끔이 끈다 (줄의 누름은 다음 할 일)");
        Row auto = row(PocketopSettings.AUTO_START, values(Map.of(PocketopSettings.AUTO_START, "off"), false, false));
        assertFalse(auto.on());
        assertEquals(SettingsPage.set(PocketopSettings.AUTO_START, "on"), SettingsPage.press(auto).args());
    }


    private static final SettingsUbuntu.Ubuntu UBUNTU = new SettingsUbuntu.Ubuntu(true, "26.04.1", 1, false, true, true, true, null, false, null, null, "", null);

    private static Row shellInput(Map<String, ?> stored, SettingsUbuntu.Ubuntu u, boolean wireless, Pairing p, String failure) {
        return row("shellInput", new Values(stored, TermTheme.BUILT_IN, false, false, "0.1", "",
                new SettingsPage.Connection(Known.of(wireless), p, PacesetterStatus.APPLIED, failure, null, false, Known.ON, Known.ON), u));
    }

    @Test void 다른_앱에서_복사한_글을_못_받으면_그_까닭이_줄에_보인다() {
        String why = "도우미 프로그램이 꺼져 있음";
        java.util.function.BiFunction<Map<String, ?>, String, Row> of = (stored, input) -> row("shellInput", new Values(stored, TermTheme.BUILT_IN, false, false, "0.1", "",
                new SettingsPage.Connection(Known.ON, Pairing.PAIRED, PacesetterStatus.APPLIED, input, why, false, Known.ON, Known.ON), UBUNTU));
        assertTrue(of.apply(Map.of("shellInput", "on"), null).sub().endsWith(why));
        assertEquals(null, of.apply(Map.of(), null).sub(), "꺼 두었으면 말할 것이 없다");
        assertFalse(of.apply(Map.of("shellInput", "on"), "입력이 안 되는 까닭").sub().contains(why), "입력부터 안 되면 그 까닭이 먼저다");
    }

    @Test void 다른_앱을_열어도_모니터로는_처음에_꺼져_있고_누르면_뒤집는다() {
        Row off = shellInput(Map.of(), UBUNTU, true, Pairing.PAIRED, null);
        assertEquals(SettingsPage.Kind.SWITCH, off.kind());
        assertEquals("다른 앱을 열어도 모니터로", off.label());
        assertFalse(off.on());
        assertEquals(null, off.sub(), "쓸 수 있으면 줄에는 제목만, 설명은 ⓘ");
        assertTrue(off.info().contains("Ctrl+Alt+Shift+K"), off.info());
        assertEquals("settings_set", SettingsPage.press(off).command());
        assertEquals(Map.of("key", "shellInput", "value", "on"), SettingsPage.press(off).args());
        Row on = shellInput(Map.of("shellInput", "on"), UBUNTU, true, Pairing.PAIRED, null);
        assertTrue(on.on());
        assertEquals(off.sub(), on.sub());
        assertEquals(Map.of("key", "shellInput", "value", "off"), SettingsPage.press(on).args());
    }

    @Test void 다른_앱을_열어도_모니터로를_쓸_수_없으면_까닭을_보이고_그래도_켜고_끈다() {
        String head = "지금 사용 불가: ";
        for (String now : List.of("on", "off")) {
            Map<String, ?> stored = Map.of("shellInput", now);
            assertEquals(head + "설정에서 ‘무선 디버깅’ 꺼짐",
                    shellInput(Map.of("shellInput", now, "wirelessDebugging", "off"), UBUNTU, true, Pairing.PAIRED, null).sub());
            assertEquals(head + "우분투 필요", shellInput(stored, SettingsUbuntu.Ubuntu.NONE, false, Pairing.NONE, null).sub());
            for (Pairing p : List.of(Pairing.NONE, Pairing.LOST))
                assertEquals(head + "설정 > 연결과 권한에서 페어링", shellInput(stored, UBUNTU, false, p, null).sub());
            Row off = shellInput(stored, UBUNTU, false, Pairing.PAIRED, null);
            assertEquals(head + "무선 디버깅 켜기 필요", off.sub());
            assertEquals(now.equals("on"), off.on(), "쓸 수 없어도 고른 값을 보인다");
            assertEquals(SettingsPage.Press.What.COMMAND, SettingsPage.press(off).what());
        }
    }

    @Test void 스스로_끄기가_무선_디버깅을_꺼_두었으면_다른_앱을_열어도_모니터로는_켜기를_조르지_않는다() {
        Values kept = new Values(Map.of("shellInput", "on"), TermTheme.BUILT_IN, false, false, "0.1", "",
                new SettingsPage.Connection(Known.OFF, Pairing.PAIRED, PacesetterStatus.APPLIED, null, null, true, Known.ON, Known.ON), UBUNTU);
        assertEquals(null, row("shellInput", kept).sub(), "상주가 대신하니 무선 디버깅이 꺼져 있어도 쓸 수 있다");
        assertEquals("지금 사용 불가: 무선 디버깅 켜기 필요", shellInput(Map.of("shellInput", "on"), UBUNTU, false, Pairing.PAIRED, null).sub(),
                "스스로 끄기가 맡지 않았으면 그대로 조른다");
    }

    @Test void 켰는데_상주가_뜨지_않으면_그_까닭을_보인다() {
        assertEquals("지금 사용 불가: 뜨지 않음", shellInput(Map.of("shellInput", "on"), UBUNTU, true, Pairing.PAIRED, "뜨지 않음").sub());
        assertEquals(null, shellInput(Map.of(), UBUNTU, true, Pairing.PAIRED, "뜨지 않음").sub(), "꺼 두었으면 띄우지 않는다");
    }

    @Test void 무선_디버깅을_끄면_페어링_줄이_없고_따로_된_타일도_없다() {
        Values off = values(Map.of(PocketopSettings.WIRELESS_USE, "off"), false, false, new SettingsPage.Connection(Known.ON, Pairing.PAIRED, PacesetterStatus.APPLIED));
        assertEquals(null, row("pair", off));
        assertEquals(null, row("wireless", off), "스위치 하나가 폰의 무선 디버깅도 켜고 끈다 (0.5.5)");
        assertFalse(row(PocketopSettings.WIRELESS_USE, off).on());
    }

    /** 무선 디버깅 줄 하나의 여섯 상태: 줄의 작은 글, 줄의 누름, 오른쪽 켬·끔의 누름, '다시 페어링' 단추 */
    private static Row wireless(String use, boolean wireless, Pairing p, PacesetterStatus s) {
        return row(PocketopSettings.WIRELESS_USE, values(Map.of(PocketopSettings.WIRELESS_USE, use), false, false, new SettingsPage.Connection(Known.of(wireless), p, s)));
    }

    private static final SettingsPage.Press PAIR = SettingsPage.Press.command("pacesetter_pair", Map.of()),
            OPEN = SettingsPage.Press.of(SettingsPage.Press.What.WIRELESS_SETTINGS), NOTHING = SettingsPage.Press.of(SettingsPage.Press.What.NONE),
            ON_PAIR = new SettingsPage.Press(SettingsPage.Press.What.COMMAND, SettingsPage.SET, SettingsPage.set(PocketopSettings.WIRELESS_USE, "on"), "pacesetter_pair"),
            ON = SettingsPage.Press.command(SettingsPage.SET, SettingsPage.set(PocketopSettings.WIRELESS_USE, "on")),
            OFF = SettingsPage.Press.command(SettingsPage.SET, SettingsPage.set(PocketopSettings.WIRELESS_USE, "off"));

    private static void wirelessRow(Row r, String sub, SettingsPage.Press tap, SettingsPage.Press flip, boolean again) {
        assertEquals("무선 디버깅", r.label());
        assertEquals(SettingsPage.Kind.SWITCH, r.kind());
        assertEquals(sub, r.sub());
        assertEquals(tap, SettingsPage.press(r), sub + ": 줄의 누름");
        assertEquals(flip, SettingsPage.press(r.flip()), sub + ": 켬·끔의 누름");
        assertEquals(again, r.button() != null, sub + ": '다시 페어링' 단추");
        if (again) {
            assertEquals("다시 페어링", r.button().label());
            assertEquals(PAIR, SettingsPage.press(r.button()));
        }
        assertTrue(r.info().contains("6자리 코드"), "페어링하는 법은 ⓘ 뒤에");
    }

    @Test void 무선_디버깅_줄은_상태마다_글과_누름이_정해져_있다() {
        wirelessRow(wireless("off", false, Pairing.NONE, PacesetterStatus.NOT_USED), "쓰지 않음", ON_PAIR, ON_PAIR, false);
        wirelessRow(wireless("on", true, Pairing.NONE, PacesetterStatus.NOT_PAIRED), "페어링 필요", PAIR, OFF, false);
        wirelessRow(wireless("on", true, Pairing.NONE, PacesetterStatus.PAIRING), "알림에 6자리 코드 입력", OPEN, OFF, false);
        wirelessRow(wireless("on", false, Pairing.PAIRED, PacesetterStatus.WIRELESS_OFF), "무선 디버깅 켜기 필요", OPEN, OFF, false);
        wirelessRow(wireless("on", true, Pairing.LOST, PacesetterStatus.NOT_PAIRED), "페어링 해제됨", PAIR, OFF, false);
        wirelessRow(wireless("on", true, Pairing.PAIRED, PacesetterStatus.APPLIED), "준비됨", NOTHING, OFF, true);
    }

    @Test void USB_디버깅이_꺼져_스스로_끄기가_쉬면_줄은_준비됨이고_설명에만_이유가_있다() {
        Row ready = row(PocketopSettings.WIRELESS_USE, values(Map.of(PocketopSettings.WIRELESS_USE, "on"), false, false,
                new SettingsPage.Connection(Known.ON, Pairing.PAIRED, PacesetterStatus.APPLIED, null, null, false, Known.OFF, Known.ON)));
        wirelessRow(ready, "준비됨", NOTHING, OFF, true);
        assertTrue(ready.info().contains("USB 디버깅이 꺼진 폰에서는"), "USB 디버깅을 권하지 않는다: 이유는 ⓘ 에만");
        Row off = row(PocketopSettings.WIRELESS_USE, values(Map.of(PocketopSettings.WIRELESS_USE, "on"), false, false,
                new SettingsPage.Connection(Known.OFF, Pairing.PAIRED, PacesetterStatus.WIRELESS_OFF, null, null, false, Known.OFF, Known.ON)));
        wirelessRow(off, "무선 디버깅 켜기 필요", OPEN, OFF, false);
        assertTrue(off.info().contains("USB 디버깅이 꺼진 폰에서는"), "사람이 꺼 상주가 죽었으면 켜기 필요, 까닭은 ⓘ");
        Row usb = row(PocketopSettings.WIRELESS_USE, values(Map.of(PocketopSettings.WIRELESS_USE, "on"), false, false,
                new SettingsPage.Connection(Known.ON, Pairing.PAIRED, PacesetterStatus.APPLIED)));
        assertFalse(usb.info().contains("USB 디버깅이 꺼진 폰에서는"), "USB 디버깅이 켜져 있으면 말하지 않는다");
        assertFalse(ready.info().contains("잠깐 켬"), "USB 디버깅이 꺼져 있으면 스스로 끄지 않으니 '끄고 잠깐 켬' 을 말하지 않는다");
        assertFalse(off.info().contains("잠깐 켬"), "사람이 끈 뒤에도 같다");
        assertTrue(usb.info().contains("잠깐 켬"), "USB 디버깅이 켜져 있으면 스스로 끄기를 말한다");
        TestTexts.use("en");
        try {
            assertEquals("Ready", row(PocketopSettings.WIRELESS_USE, values(Map.of(PocketopSettings.WIRELESS_USE, "on"), false, false,
                    new SettingsPage.Connection(Known.ON, Pairing.PAIRED, PacesetterStatus.APPLIED, null, null, false, Known.OFF, Known.ON))).sub());
        } finally {
            TestTexts.use("ko");
        }
    }

    @Test void 스스로_끄기가_꺼_둔_무선_디버깅은_켜기_필요가_아니라_준비됨이라_말한다() {
        Row kept = row(PocketopSettings.WIRELESS_USE, values(Map.of(PocketopSettings.WIRELESS_USE, "on"), false, false,
                new SettingsPage.Connection(Known.OFF, Pairing.PAIRED, PacesetterStatus.APPLIED, null, null, true, Known.ON, Known.ON)));
        wirelessRow(kept, "준비됨 · 무선 디버깅은 꺼 둠", NOTHING, OFF, true);
        assertTrue(kept.on(), "스위치는 '쓰기' 라 켜진 채로");
        Row on = row(PocketopSettings.WIRELESS_USE, values(Map.of(PocketopSettings.WIRELESS_USE, "on"), false, false,
                new SettingsPage.Connection(Known.ON, Pairing.PAIRED, PacesetterStatus.APPLIED, null, null, true, Known.ON, Known.ON)));
        assertEquals("준비됨", on.sub(), "폰의 무선 디버깅이 켜져 있으면 실제 상태대로 (아직 끄지 않았거나 사람이 켰다)");
        TestTexts.use("en");
        try {
            assertEquals("Ready · wireless debugging kept off", row(PocketopSettings.WIRELESS_USE, values(Map.of(PocketopSettings.WIRELESS_USE, "on"), false, false,
                    new SettingsPage.Connection(Known.OFF, Pairing.PAIRED, PacesetterStatus.APPLIED, null, null, true, Known.ON, Known.ON))).sub());
        } finally { TestTexts.use("ko"); }
    }

    @Test void 켜졌는지_모르면_꺼졌다고_하지_않고_확인하라고_한다() {
        SettingsPage.Connection hidden = new SettingsPage.Connection(Known.UNKNOWN, Pairing.PAIRED, PacesetterStatus.WIRELESS_UNKNOWN, null, null, false, Known.UNKNOWN, Known.ON);
        Row r = row(PocketopSettings.WIRELESS_USE, values(Map.of(PocketopSettings.WIRELESS_USE, "on"), false, false, hidden));
        wirelessRow(r, "무선 디버깅이 켜져 있는지 확인", OPEN, OFF, false);
        assertTrue(r.info().contains("확인되지 않으면") && !r.info().contains("꺼진 폰에서는"), r.info());
        assertEquals(null, row("shellInput", new Values(Map.of("shellInput", "on"), TermTheme.BUILT_IN, false, false, "0.1", "", hidden, UBUNTU)).sub(),
                "모르는 것은 못 쓰는 까닭이 아니다: 붙어 보고 안 되면 그 까닭을 말한다");
        SettingsPage.Connection alive = new SettingsPage.Connection(Known.UNKNOWN, Pairing.PAIRED, PacesetterStatus.APPLIED, null, null, true, Known.ON, Known.ON);
        assertEquals("준비됨", row(PocketopSettings.WIRELESS_USE, values(Map.of(), false, false, alive)).sub(), "상주가 살아 있으면 할 일이 없다");
    }

    @Test void 페어링된_폰은_무선_디버깅을_다시_켜도_페어링하지_않는다() {
        wirelessRow(wireless("off", true, Pairing.PAIRED, PacesetterStatus.NOT_USED), "쓰지 않음", ON, ON, false);
        wirelessRow(wireless("off", true, Pairing.LOST, PacesetterStatus.NOT_USED), "쓰지 않음", ON_PAIR, ON_PAIR, false);
    }

    @Test void 무선_디버깅_줄은_영어로도_상태를_말한다() {
        TestTexts.use("en");
        try {
            assertEquals("Not used", wireless("off", true, Pairing.PAIRED, PacesetterStatus.NOT_USED).sub());
            assertEquals("Enter the 6-digit code in the notification", wireless("on", true, Pairing.NONE, PacesetterStatus.PAIRING).sub());
            assertEquals("Ready", wireless("on", true, Pairing.PAIRED, PacesetterStatus.APPLIED).sub());
            assertEquals("Pairing needed", wireless("on", true, Pairing.NONE, PacesetterStatus.NOT_PAIRED).sub(), "머리줄의 소문자 글도 줄에서는 첫 글자가 대문자");
            assertEquals("Pair again", wireless("on", true, Pairing.PAIRED, PacesetterStatus.APPLIED).button().label());
        } finally {
            TestTexts.use("ko");
        }
    }

    @Test void 폰_파일_쓰기는_권한이_남아_있으면_꺼짐으로만_보이지_않는다() {
        for (PhoneFilesSwitch.State s : PhoneFilesSwitch.State.values()) {
            Row r = row(PocketopSettings.PHONE_FILES, values(Map.of(PocketopSettings.PHONE_FILES, "on"), false, false, files(s)));
            assertEquals(s == PhoneFilesSwitch.State.ON, r.on(), "저장한 값이 아니라 지금 상태: " + s);
            assertEquals(s == PhoneFilesSwitch.State.ENDING || s == PhoneFilesSwitch.State.ALLOWED, r.sub() != null, "" + s);
        }
    }

    private static SettingsPage.Connection files(PhoneFilesSwitch.State s) {
        return new SettingsPage.Connection(Known.ON, Pairing.PAIRED, PacesetterStatus.APPLIED, null, null, false, Known.ON, Known.ON, s);
    }

    /** docs/WRITING.md 7절: 줄에는 제목과 짧은 상태만. 긴 설명은 ⓘ (값은 그때그때 달라 보지 않는다) */
    private static final int LABEL_KO = 20, LABEL_EN = 44, SUB_KO = 30, SUB_EN = 66;

    @Test void 설정_줄의_제목과_작은_글은_한도_안이고_긴_설명은_설명_단추_뒤에_있다() {
        SettingsUbuntu.Ubuntu busy = new SettingsUbuntu.Ubuntu(true, "26.04.1", 1, true, true, false, true, "설치 중 3/7", true, null, null, "3일 전", null);
        for (String lang : List.of("ko", "en")) {
            TestTexts.use(lang);
            boolean ko = lang.equals("ko");
            for (SettingsPage.Connection c : List.of(PAIRED, SettingsPage.Connection.NONE, files(PhoneFilesSwitch.State.ENDING), files(PhoneFilesSwitch.State.ALLOWED), new SettingsPage.Connection(Known.ON, Pairing.NONE, PacesetterStatus.PAIRING),
                    new SettingsPage.Connection(Known.UNKNOWN, Pairing.PAIRED, PacesetterStatus.WIRELESS_UNKNOWN)))
                for (SettingsUbuntu.Ubuntu u : List.of(UBUNTU, SettingsUbuntu.Ubuntu.NONE, busy, VIDEO)) {
                    Values v = new Values(Map.of(PocketopSettings.DEVELOPER, true), TermTheme.BUILT_IN, true, true, "0.1", "", c, u).monitor(dell(120, 144));
                    for (Group g : Group.values()) for (Row r : SettingsPage.rows(g, v)) {
                        int label = ko ? LABEL_KO : LABEL_EN;
                        assertTrue(r.label().length() <= label, lang + " 제목: " + r.label());
                        assertTrue(r.sub() == null || r.sub().length() <= (ko ? SUB_KO : SUB_EN), lang + " 작은 글: " + r.label() + " — " + r.sub());
                        assertTrue(r.info() == null || !r.info().isBlank(), "빈 ⓘ: " + r.label());
                    }
                }
        }
    }

    @Test void 데스크탑이_열려_있을_때만_무선_디버깅을_끄기_전에_묻는다() {
        Row on = wireless("on", true, Pairing.PAIRED, PacesetterStatus.APPLIED);
        SettingsPage.Press off = SettingsPage.press(on.flip());
        assertEquals(OFF, off);
        assertTrue(SettingsPage.asksFirst(off, true), "데스크탑이 열려 있으면 확인 창");
        assertFalse(SettingsPage.asksFirst(off, false), "닫혀 있으면 묻지 않는다");
        assertFalse(SettingsPage.asksFirst(ON, true), "켜기는 묻지 않는다");
        assertFalse(SettingsPage.asksFirst(ON_PAIR, true));
        assertFalse(SettingsPage.asksFirst(SettingsPage.press(on), true), "준비됨 줄의 누름은 할 일이 없다");
        assertFalse(SettingsPage.asksFirst(SettingsPage.Press.command(SettingsPage.SET, SettingsPage.set(PocketopSettings.AUTO_START, "off")), true), "다른 스위치는 묻지 않는다");
    }

    @Test void 연결과_권한에는_페어링_줄이_따로_없다() {
        assertFalse(ids(Group.CONNECTION, values(Map.of(), false, false)).contains("pair"));
    }

    @Test void 업데이트와_정보에_토큰_줄이_없다() {
        // 저장소가 공개돼 업데이트 토큰을 없앴다 (결정 132)
        assertFalse(ids(Group.ABOUT, values(Map.of(PocketopSettings.DEVELOPER, true), true, false)).contains("token"));
    }

    @Test void 글꼴과_테마는_들어_있는_것_가운데_고른다() {
        Values v = values(Map.of(PocketopSettings.TERM_FONT, "d2coding"), false, false);
        assertEquals("D2Coding", row(PocketopSettings.TERM_FONT, v).value());
        assertEquals(List.of("openmono", "d2coding", "mono"), SettingsPage.options(PocketopSettings.TERM_FONT, v).stream().map(SettingsPage.Option::value).toList());
        assertEquals(TermTheme.BUILT_IN.size(), SettingsPage.options(PocketopSettings.TERM_THEME, v).size());
        assertEquals(SettingsPage.Press.What.OPTIONS, SettingsPage.press(row(PocketopSettings.TERM_THEME, v)).what());
    }

    @Test void 기준_화면은_페어링했고_켜_두었을_때만_다시_걸_수_있다() {
        SettingsPage.Connection paired = new SettingsPage.Connection(Known.ON, Pairing.PAIRED, PacesetterStatus.FAILED);
        Values v = values(Map.of(), false, false, paired);
        assertEquals(SettingsPage.set(PocketopSettings.PACESETTER, "off"), SettingsPage.press(row(PocketopSettings.PACESETTER, v)).args());
        assertEquals("실패", row("pacesetter_again", v).value());
        assertEquals("pacesetter_apply", SettingsPage.press(row("pacesetter_again", v)).command());
        assertEquals(null, row("pacesetter_again", values(Map.of(PocketopSettings.PACESETTER, "off"), false, false, paired)));
        assertEquals(null, row("pacesetter_again", values(Map.of(), false, false)), "페어링 전");
        assertEquals(null, row(PocketopSettings.PACESETTER, values(Map.of(PocketopSettings.WIRELESS_USE, "off"), false, false, paired)));
    }

    @Test void 문제_보고는_한_줄이다() {
        List<String> ids = SettingsPage.rows(SettingsPage.Group.ABOUT, values(Map.of(), false, false)).stream().map(Row::id).toList();
        assertTrue(ids.contains("report"), ids.toString());
        assertEquals(SettingsPage.Press.What.REPORT, SettingsPage.press(row("report", values(Map.of(), false, false))).what());
    }

    @Test void 설치_가이드를_다시_볼_수_있다() {
        assertEquals(SettingsPage.Press.What.GUIDE, SettingsPage.press(row("guide", values(Map.of(), false, false))).what());
    }

    @Test void 영어면_한글이_없다() {
        TestTexts.use("en");
        Values v = values(Map.of(PocketopSettings.DEVELOPER, true), true, false).monitor(dell(120, 144));
        for (Group g : Group.values()) {
            assertFalse(g.title().matches(".*[가-힣].*"), g.title());
            for (Row r : SettingsPage.rows(g, v))
                for (String s : new String[]{r.label(), r.sub(), r.value(), r.info(), r.button() == null ? null : r.button().label()})
                    assertFalse(s != null && s.matches("(?s).*[가-힣].*"), s);
        }
    }

    @Test void 라이선스_목록은_우리_것이_먼저_이름이_같은_것은_폴더로() {
        List<Legal.Doc> d = Legal.parse("LICENSE\nNOTICE\nandroid/x/enet/LICENSE\nandroid/x/opus/COPYING\nlicenses/wayland.txt\n");
        assertEquals(List.of("LICENSE", "NOTICE", "enet", "opus", "wayland"), d.stream().map(Legal.Doc::name).toList());
        assertEquals("android/x/enet/LICENSE", d.get(2).path());
    }

    @Test void 오른쪽_칸은_스위치_하나로_열고_닫는다() {
        Row on = row(PocketopSettings.SIDE_COLUMN, values(Map.of(), false, false));
        assertEquals(SettingsPage.Kind.SWITCH, on.kind());
        assertTrue(on.on(), "기본은 열림");
        assertEquals(SettingsPage.Press.What.SIDE, SettingsPage.press(on).what());
        assertFalse(row(PocketopSettings.SIDE_COLUMN, values(Map.of(PocketopSettings.SIDE_COLUMN, "off"), false, false)).on());
    }
}
