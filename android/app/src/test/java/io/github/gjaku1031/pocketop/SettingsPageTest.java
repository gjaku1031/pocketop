package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.SettingsPage.Group;
import io.github.gjaku1031.pocketop.SettingsPage.Row;
import io.github.gjaku1031.pocketop.SettingsPage.Values;
import io.github.gjaku1031.pocketop.input.KeyboardLayout;
import io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter.Pairing;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.terminal.TermTheme;
import io.github.gjaku1031.pocketop.text.TestTexts;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/** 설정 화면의 항목과 누름 (#15) */
class SettingsPageTest {
    private static Values values(Map<String, ?> stored, boolean dev, boolean skip) { return values(stored, dev, skip, SettingsPage.Connection.NONE); }

    private static Values values(Map<String, ?> stored, boolean dev, boolean skip, SettingsPage.Connection c) { return new Values(stored, TermTheme.BUILT_IN, dev, skip, "0.1", "", c, SettingsUbuntu.Ubuntu.NONE, SettingsPage.Keyboard.NONE, SettingsPage.Token.NONE, "Mac light"); }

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
        assertEquals(List.of("theme", "phoneColor", "widgets", "language"), ids(Group.LOOK, v));
        assertEquals(List.of("terminal_note", "phoneTextSize", "termTheme", "theme_import", "termFont", "hangulFont", "font_import", "lineHeight", "cellWidth", "cursorShape", "cursorBlink"),
                ids(Group.TERMINAL, v));
        assertEquals(List.of("keyboardLayout", "hangulToggle", "mouseSpeed", "cursorScale", "shellInput"), ids(Group.INPUT, v));
    }

    @Test void 폰_터미널의_줄은_이름에_터미널을_되풀이하지_않고_첫머리가_어느_터미널인지_말한다() {
        for (String lang : List.of("ko", "en")) {
            TestTexts.use(lang);
            List<Row> rows = SettingsPage.rows(Group.TERMINAL, values(Map.of(), false, false));
            assertEquals(SettingsPage.Kind.NOTE, rows.get(0).kind());
            assertEquals(SettingsPage.Press.What.NONE, SettingsPage.press(rows.get(0)).what());
            for (Row r : rows.subList(1, rows.size())) assertFalse(r.label().matches("(?i).*(터미널|terminal).*"), r.label());
        }
    }

    /** 저장 열쇠와 값은 글 그대로 적는다: 상수를 쓰면 열쇠가 바뀌어도 이 시험이 모른다 */
    @Test void 묶음을_나누기_앞에_고른_값이_그대로_보인다() {
        TermTheme theme = TermTheme.BUILT_IN.get(1);
        Values v = values(Map.of("phoneTextSize", 28, "termTheme", theme.name, "termFont", "d2coding", "hangulFont", "system", "mouseSpeed", 2.5f,
                "cursorScale", 1.5f, "cursorShape", "bar", "keyboardLayout", "de", "phoneColor", "plum", "language", "en"), false, false);
        assertEquals("28px", row("phoneTextSize", v).value());
        assertEquals(theme.label(), row("termTheme", v).value());
        assertEquals("D2Coding", row("termFont", v).value());
        assertEquals("폰 시스템", row("hangulFont", v).value());
        assertEquals("2.5×", row("mouseSpeed", v).value());
        assertEquals("1.5×", row("cursorScale", v).value());
        assertEquals("막대", row("cursorShape", v).value());
        assertEquals("독일어", row("keyboardLayout", v).value());
        assertEquals("짙은 자주", row("phoneColor", v).value());
        assertEquals("English", row("language", v).value());
    }

    @Test void 저장된_값을_보이고_없으면_기본값() {
        Values v = values(Map.of(), false, false);
        assertEquals("남색", row(PocketopSettings.PHONE_COLOR, v).value());
        assertEquals("기기 따라", row(PocketopSettings.LANGUAGE, v).value());
        assertEquals(TermTheme.BUILT_IN.get(0).label(), row(PocketopSettings.TERM_THEME, v).value());
        v = values(Map.of(PocketopSettings.PHONE_COLOR, "plum", PocketopSettings.LANGUAGE, "en", PocketopSettings.PHONE_TEXT_SIZE, 28, PocketopSettings.TERM_THEME, "지운 테마"), false, false);
        assertEquals("짙은 자주", row(PocketopSettings.PHONE_COLOR, v).value());
        assertEquals("English", row(PocketopSettings.LANGUAGE, v).value());
        assertEquals("28px", row(PocketopSettings.PHONE_TEXT_SIZE, v).value());
        assertEquals(TermTheme.BUILT_IN.get(0).label(), row(PocketopSettings.TERM_THEME, v).value(), "없는 테마면 실제로 쓰는 것");
        assertEquals(List.of("plum"), SettingsPage.options(PocketopSettings.PHONE_COLOR, v).stream().filter(SettingsPage.Option::on).map(SettingsPage.Option::value).toList());
    }

    @Test void 테마_줄은_지금_테마를_보이고_테마의_배경색은_고른_것과_가린다() {
        Values v = values(Map.of(PocketopSettings.PHONE_COLOR, "#ececec"), false, false);
        assertEquals("Mac light", row(PocketopSettings.THEME, v).value());
        assertEquals(SettingsPage.Press.What.THEMES, SettingsPage.press(row(PocketopSettings.THEME, v)).what());
        assertEquals("테마의 색 #ececec", row(PocketopSettings.PHONE_COLOR, v).value());
        assertEquals(List.of(), SettingsPage.options(PocketopSettings.PHONE_COLOR, v).stream().filter(SettingsPage.Option::on).toList());
    }

    @Test void 글자_크기는_범위_끝에서_멈춘다() {
        PocketopSettings.Slider s = (PocketopSettings.Slider) PocketopSettings.item(PocketopSettings.PHONE_TEXT_SIZE);
        Values top = values(Map.of(PocketopSettings.PHONE_TEXT_SIZE, (int) s.max), false, false);
        assertEquals(String.valueOf((int) s.max), SettingsPage.step(PocketopSettings.PHONE_TEXT_SIZE, 1, top).get("value"));
        assertEquals(String.valueOf((int) (s.max - s.step)), SettingsPage.step(PocketopSettings.PHONE_TEXT_SIZE, -1, top).get("value"));
    }

    @Test void 소수_설정은_한_칸씩_가고_끝에서_멈춘다() {
        float at = 1.0f;
        for (int i = 0; i < 4; i++) at = Float.parseFloat(SettingsPage.step(PocketopSettings.LINE_HEIGHT, 1, values(Map.of(PocketopSettings.LINE_HEIGHT, at), false, false)).get("value"));
        assertEquals("1.20", SettingsPage.step(PocketopSettings.LINE_HEIGHT, 1, values(Map.of(PocketopSettings.LINE_HEIGHT, 1.15f), false, false)).get("value"));
        assertEquals(1.2f, at);
        assertEquals("1.20×", row(PocketopSettings.LINE_HEIGHT, values(Map.of(PocketopSettings.LINE_HEIGHT, at), false, false)).value());
        assertEquals("4.00", SettingsPage.step(PocketopSettings.MOUSE_SPEED, 1, values(Map.of(PocketopSettings.MOUSE_SPEED, 4.0f), false, false)).get("value"));
    }

    /** 설정 항목마다 사람이 바꿀 화면이 있어야 한다 (#31). 여기 적은 것은 다른 화면에 있다 */
    @Test void 설정_화면에_없는_항목은_까닭이_있다() {
        java.util.Set<String> elsewhere = java.util.Set.of(PocketopSettings.CAMERA_FACING, PocketopSettings.CAMERA_ORIENTATION, PocketopSettings.MIC_DEVICE);   // 데스크탑 페이지의 타일
        Values v = values(Map.of(), false, false, new SettingsPage.Connection(true, Pairing.PAIRED, List.of(), PacesetterStatus.APPLIED)).monitor(dell(120, 120));
        for (PocketopSettings.Item i : PocketopSettings.ITEMS) assertEquals(!elsewhere.contains(i.key), row(i.key, v) != null, i.key);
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
        assertTrue(waiting.sub().contains("무선 디버깅"), "다시 꽂아도 안 걸리는 까닭까지");
    }

    @Test void 고를_수_없는_폰의_주사율_줄은_목록_보기다() {
        Row r = row(PocketopSettings.MONITOR_HZ, values(Map.of(), false, false).monitor(dell(60, 0)));
        assertEquals(SettingsPage.Kind.VIEW, r.kind());
        assertEquals(SettingsPage.Press.What.RATES, SettingsPage.press(r).what());
    }

    private static final SettingsPage.Connection PAIRED = new SettingsPage.Connection(true, Pairing.PAIRED, List.of(), PacesetterStatus.APPLIED);

    private static List<String> monitorRows(Values v) { return SettingsPage.rows(Group.MONITOR, v).stream().map(Row::id).toList(); }

    @Test void 모니터_묶음은_정보와_주사율과_기준_화면과_알림이다() {
        Values v = values(Map.of(), false, false, PAIRED).monitor(dell(119.998, 120));
        assertEquals(List.of("monitor_name", "monitor_resolution", PocketopSettings.MONITOR_HZ, PocketopSettings.PACESETTER, "pacesetter_again", PocketopSettings.MONITOR_NOTICES), monitorRows(v));
        assertEquals("DELL S2725DC", row("monitor_name", v).value());
        assertEquals("2560×1440", row("monitor_resolution", v).value());
        Values waking = v.monitor(new MonitorSummary("DELL", 2560, 1440, 0, List.of(60), 60, "모니터 깨어나는 중"));
        Row state = SettingsPage.rows(Group.MONITOR, waking).get(0);
        assertEquals("모니터 깨어나는 중", state.value());
        assertEquals(SettingsPage.Kind.PROBLEM, state.kind());
    }

    @Test void 모니터가_없어도_모니터_묶음은_멀쩡하다() {
        Values v = values(Map.of(), false, false, PAIRED);
        assertEquals(List.of("cable_help", "monitor_name", PocketopSettings.PACESETTER, "pacesetter_again", PocketopSettings.MONITOR_NOTICES), monitorRows(v));
        assertEquals("연결된 모니터 없음", row("monitor_name", v).value());
    }

    @Test void 모니터가_없을_때만_케이블_안내_줄이_있다() {
        Values v = values(Map.of(), false, false, PAIRED);
        Row r = row("cable_help", v);
        assertEquals("모니터가 안 보여요?", r.label());
        assertEquals(null, r.sub());
        assertEquals(SettingsPage.Press.What.CABLE_HELP, SettingsPage.press(r).what());
        Row plugged = row("cable_help", v.monitor(new MonitorSummary(null, 0, 0, 0, List.of(), 120, null, true)));
        assertEquals("꽂은 것은 보이는데 모니터가 안 보여요", plugged.sub());
        assertEquals(null, row("cable_help", v.monitor(dell(120, 120))));
    }

    @Test void 기준_화면의_지금은_켜고_끄는_줄이_없거나_다시_걸_수_없어도_보인다() {
        Values notUsed = values(Map.of(PocketopSettings.WIRELESS_USE, "off"), false, false, new SettingsPage.Connection(false, Pairing.PAIRED, List.of(), PacesetterStatus.NOT_USED));
        assertEquals(List.of("cable_help", "monitor_name", "pacesetter_state", PocketopSettings.MONITOR_NOTICES), monitorRows(notUsed));
        assertTrue(row("pacesetter_state", notUsed).sub().contains("무선 디버깅 쓰기"), "무엇을 하면 되는지");
        Values notPaired = values(Map.of(), false, false, new SettingsPage.Connection(true, Pairing.NONE, List.of(), PacesetterStatus.NOT_PAIRED));
        assertEquals(List.of("cable_help", "monitor_name", PocketopSettings.PACESETTER, "pacesetter_state", PocketopSettings.MONITOR_NOTICES), monitorRows(notPaired));
        Values off = values(Map.of(PocketopSettings.PACESETTER, "off"), false, false, PAIRED);
        assertEquals(List.of("cable_help", "monitor_name", PocketopSettings.PACESETTER, PocketopSettings.MONITOR_NOTICES), monitorRows(off), "끈 것은 스위치가 말한다");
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
        // 확장을 저장소 주소로 더하는 것은 정식판에도 있지만 개발자 옵션 안에만 (결정 92)
        assertEquals(null, row("extension_add", values(Map.of(), true, false)));
        assertEquals(SettingsPage.Press.What.EXTENSION_ADD, SettingsPage.press(row("extension_add", values(Map.of(PocketopSettings.DEVELOPER, true), false, false))).what());
        assertTrue(r.on());
        assertEquals(SettingsPage.Press.What.SKIP, SettingsPage.press(r).what());
    }

    @Test void 서버의_에이전트_스위치는_개발자_옵션_안에만_있고_명령으로_켠다() {
        assertEquals(null, row(PocketopSettings.SERVER_AGENTS, values(Map.of(PocketopSettings.SERVER_AGENTS, true), false, false)), "개발자 옵션이 꺼져 있다");
        Row off = row(PocketopSettings.SERVER_AGENTS, values(Map.of(PocketopSettings.DEVELOPER, true), false, false));
        assertFalse(off.on());
        assertEquals("server_agents_on", SettingsPage.press(off).command());
        Row on = row(PocketopSettings.SERVER_AGENTS, values(Map.of(PocketopSettings.DEVELOPER, true, PocketopSettings.SERVER_AGENTS, true), false, false));
        assertTrue(on.on());
        assertEquals("server_agents_off", SettingsPage.press(on).command());
    }

    @Test void 개발자_옵션은_켜고_끄는_명령을_부른다() {
        assertEquals("developer_on", SettingsPage.press(row(PocketopSettings.DEVELOPER, values(Map.of(), false, false))).command());
        assertEquals("developer_off", SettingsPage.press(row(PocketopSettings.DEVELOPER, values(Map.of(PocketopSettings.DEVELOPER, true), false, false))).command());
        assertEquals("log_export", SettingsPage.press(row("export", values(Map.of(), false, false))).command());
        assertEquals(SettingsPage.Press.What.WIDGETS, SettingsPage.press(row("widgets", values(Map.of(), false, false))).what());
        assertEquals(SettingsPage.Press.What.REPORT, SettingsPage.press(row("report", values(Map.of(), false, false))).what());
    }

    @Test void 무선_디버깅_쓰기와_자동_시작은_같은_명령으로_뒤집는다() {
        Row use = row(PocketopSettings.WIRELESS_USE, values(Map.of(), false, false));
        assertTrue(use.on(), "기본은 켬");
        assertEquals(new SettingsPage.Press(SettingsPage.Press.What.COMMAND, SettingsPage.SET, SettingsPage.set(PocketopSettings.WIRELESS_USE, "off")), SettingsPage.press(use));
        Row auto = row(PocketopSettings.AUTO_START, values(Map.of(PocketopSettings.AUTO_START, "off"), false, false));
        assertFalse(auto.on());
        assertEquals(SettingsPage.set(PocketopSettings.AUTO_START, "on"), SettingsPage.press(auto).args());
    }

    @Test void 모니터에서도_알림_받기는_기본이_켬이고_같은_명령으로_끈다() {
        Row on = row(PocketopSettings.MONITOR_NOTICES, values(Map.of(), false, false));
        assertTrue(on.on(), "기본은 켬");
        assertEquals(new SettingsPage.Press(SettingsPage.Press.What.COMMAND, SettingsPage.SET, SettingsPage.set(PocketopSettings.MONITOR_NOTICES, "off")), SettingsPage.press(on));
        Row off = row(PocketopSettings.MONITOR_NOTICES, values(Map.of(PocketopSettings.MONITOR_NOTICES, "off"), false, false));
        assertFalse(off.on());
        assertEquals(SettingsPage.set(PocketopSettings.MONITOR_NOTICES, "on"), SettingsPage.press(off).args());
    }

    @Test void 키보드_배열_줄은_따름이면_알아낸_배열을_보이고_고르면_그_값을_보인다() {
        // 읽을 수 있는 폰, 바깥 키보드에서 독일어를 알아냄
        Values read = keyboard(Map.of(), new SettingsPage.Keyboard(true, KeyboardLayout.DE));
        Row r = row(PocketopSettings.KEYBOARD_LAYOUT, read);
        assertEquals("안드로이드 설정 따름 · 독일어", r.value());
        assertEquals(SettingsPage.Press.What.OPTIONS, SettingsPage.press(r).what());
        // 알아내지 못했으면 미국 배열로 간다는 것까지 보인다
        assertEquals("안드로이드 설정 따름 · 영어 (미국) · 한국어", row(PocketopSettings.KEYBOARD_LAYOUT, keyboard(Map.of(), new SettingsPage.Keyboard(true, null))).value());
        // 고른 값이 먼저다: 알아낸 것은 보이지 않는다
        Values picked = keyboard(Map.of(PocketopSettings.KEYBOARD_LAYOUT, "fr"), new SettingsPage.Keyboard(true, KeyboardLayout.DE));
        assertEquals("프랑스어", row(PocketopSettings.KEYBOARD_LAYOUT, picked).value());
        // 읽지 못하는 폰(안드로이드 12 이하): 따른다고 하지 않고, 골라 달라고 한다
        Row manual = row(PocketopSettings.KEYBOARD_LAYOUT, keyboard(Map.of(), SettingsPage.Keyboard.NONE));
        assertEquals("영어 (미국) · 한국어", manual.value());
        assertTrue(manual.sub().contains("골라"), manual.sub());
        assertFalse(r.sub().contains("골라 주세요"), r.sub());
    }

    @Test void 키보드_배열은_따름과_배열_표의_차례대로_고른다() {
        List<SettingsPage.Option> o = SettingsPage.options(PocketopSettings.KEYBOARD_LAYOUT, keyboard(Map.of(PocketopSettings.KEYBOARD_LAYOUT, "de"), SettingsPage.Keyboard.NONE));
        assertEquals(KeyboardLayout.values().length + 1, o.size());
        assertEquals(KeyboardLayout.AUTO, o.get(0).value());
        assertEquals("us", o.get(1).value());
        assertEquals(List.of("de"), o.stream().filter(SettingsPage.Option::on).map(SettingsPage.Option::value).toList());
    }

    private static Values keyboard(Map<String, ?> stored, SettingsPage.Keyboard k) {
        return new Values(stored, TermTheme.BUILT_IN, false, false, "0.1", "", SettingsPage.Connection.NONE, SettingsUbuntu.Ubuntu.NONE, k, SettingsPage.Token.NONE, "Mac light");
    }

    private static final SettingsUbuntu.Ubuntu UBUNTU = new SettingsUbuntu.Ubuntu(true, "26.04.1", 1, false, true, true, true, null, false, null, null, "", null);

    private static Row shellInput(Map<String, ?> stored, SettingsUbuntu.Ubuntu u, boolean wireless, Pairing p, String failure) {
        return row("shellInput", new Values(stored, TermTheme.BUILT_IN, false, false, "0.1", "",
                new SettingsPage.Connection(wireless, p, List.of(), PacesetterStatus.APPLIED, failure), u, SettingsPage.Keyboard.NONE, SettingsPage.Token.NONE, "Mac light"));
    }

    @Test void 다른_앱을_열어도_모니터로는_처음에_꺼져_있고_누르면_뒤집는다() {
        Row off = shellInput(Map.of(), UBUNTU, true, Pairing.PAIRED, null);
        assertEquals(SettingsPage.Kind.SWITCH, off.kind());
        assertEquals("다른 앱을 열어도 모니터로", off.label());
        assertFalse(off.on());
        assertFalse(off.sub().contains("지금은 쓸 수 없어요"), off.sub());
        assertEquals("settings_set", SettingsPage.press(off).command());
        assertEquals(Map.of("key", "shellInput", "value", "on"), SettingsPage.press(off).args());
        Row on = shellInput(Map.of("shellInput", "on"), UBUNTU, true, Pairing.PAIRED, null);
        assertTrue(on.on());
        assertEquals(off.sub(), on.sub());
        assertEquals(Map.of("key", "shellInput", "value", "off"), SettingsPage.press(on).args());
    }

    @Test void 다른_앱을_열어도_모니터로를_쓸_수_없으면_까닭을_보이고_그래도_켜고_끈다() {
        String head = "지금은 쓸 수 없어요: ";
        for (String now : List.of("on", "off")) {
            Map<String, ?> stored = Map.of("shellInput", now);
            assertEquals(head + "설정에서 '무선 디버깅 쓰기' 를 껐어요",
                    shellInput(Map.of("shellInput", now, "wirelessDebugging", "off"), UBUNTU, true, Pairing.PAIRED, null).sub());
            assertEquals(head + "우분투가 있어야 해요", shellInput(stored, SettingsUbuntu.Ubuntu.NONE, false, Pairing.NONE, null).sub());
            for (Pairing p : List.of(Pairing.NONE, Pairing.LOST))
                assertEquals(head + "설정 > 연결과 권한에서 페어링", shellInput(stored, UBUNTU, false, p, null).sub());
            Row off = shellInput(stored, UBUNTU, false, Pairing.PAIRED, null);
            assertEquals(head + "무선 디버깅을 켜 주세요", off.sub());
            assertEquals(now.equals("on"), off.on(), "쓸 수 없어도 고른 값을 보인다");
            assertEquals(SettingsPage.Press.What.COMMAND, SettingsPage.press(off).what());
        }
    }

    @Test void 켰는데_상주가_뜨지_않으면_그_까닭을_보인다() {
        assertEquals("지금은 쓸 수 없어요: 뜨지 않음", shellInput(Map.of("shellInput", "on"), UBUNTU, true, Pairing.PAIRED, "뜨지 않음").sub());
        assertFalse(shellInput(Map.of(), UBUNTU, true, Pairing.PAIRED, "뜨지 않음").sub().contains("뜨지 않음"), "꺼 두었으면 띄우지 않는다");
    }

    @Test void 쓰지_않으면_페어링_줄이_없고_빠른_타일은_남는다() {
        // 타일은 폰의 무선 디버깅이다: Pocketop 이 쓰지 않아도 폰에서는 켜져 있을 수 있다
        Values off = values(Map.of(PocketopSettings.WIRELESS_USE, "off"), false, false, new SettingsPage.Connection(true, Pairing.PAIRED, List.of(), PacesetterStatus.APPLIED));
        assertEquals(null, row("pair", off));
        assertTrue(row("wireless", off).on());
        assertEquals(SettingsPage.Press.What.WIRELESS, SettingsPage.press(row("wireless", off)).what());
    }

    @Test void 페어링과_권한은_지금_상태를_보인다() {
        Values v = values(Map.of(), false, false, new SettingsPage.Connection(false, Pairing.LOST, List.of("알림", "앱 설치"), PacesetterStatus.NOT_PAIRED));
        assertEquals("풀렸어요 — 다시 페어링해 주세요", row("pair", v).value());
        assertEquals("pacesetter_pair", SettingsPage.press(row("pair", v)).command());
        assertEquals("허용하지 않은 것: 알림, 앱 설치", row("permissions", v).value());
        assertEquals("모두 허용했어요", row("permissions", values(Map.of(), false, false)).value());
    }

    private static Values token(SettingsPage.Token t) {
        return new Values(Map.of(), TermTheme.BUILT_IN, false, false, "0.1", "", SettingsPage.Connection.NONE, SettingsUbuntu.Ubuntu.NONE, SettingsPage.Keyboard.NONE, t, "Mac light");
    }

    @Test void 토큰이_없으면_바로_넣고_있으면_다시_넣기와_지우기를_고른다() {
        Row none = row("token", token(SettingsPage.Token.NONE));
        assertEquals("넣지 않음", none.value());
        assertEquals(SettingsPage.Press.command("update_token_set", Map.of()), SettingsPage.press(none));
        Values v = token(new SettingsPage.Token(true, false, 12L, null));
        assertEquals("넣었어요 · 12일 남음", row("token", v).value());
        assertEquals(SettingsPage.Press.What.OPTIONS, SettingsPage.press(row("token", v)).what());
        assertTrue(SettingsPage.actions("token"));
        assertEquals(List.of("update_token_set", "update_token_clear"),
                SettingsPage.options("token", v).stream().map(o -> SettingsPage.choose("token", o.value()).command()).toList());
        assertTrue(SettingsPage.quiet("update_token_set"));
    }

    @Test void 토큰_때문에_확인이_안_되면_그_까닭이_먼저_보인다() {
        assertEquals("토큰 권한 없음", row("token", token(new SettingsPage.Token(true, false, 12L, "토큰 권한 없음"))).value());
        assertEquals("토큰 만료", row("token", token(new SettingsPage.Token(true, false, -1L, null))).value());
        assertEquals("넣었어요", row("token", token(new SettingsPage.Token(true, false, null, null))).value());
    }

    @Test void 저장소가_공개되면_토큰을_지워도_된다고_보인다() {
        Values v = token(new SettingsPage.Token(true, true, null, null));
        assertEquals("이제 필요 없어요. 지워도 돼요", row("token", v).value());
        assertEquals(SettingsPage.Press.What.OPTIONS, SettingsPage.press(row("token", v)).what());
    }

    @Test void 글꼴과_테마는_고르거나_파일로_가져온다() {
        Values v = values(Map.of(PocketopSettings.TERM_FONT, "d2coding"), false, false);
        assertEquals("D2Coding", row(PocketopSettings.TERM_FONT, v).value());
        assertEquals(SettingsPage.Press.What.OPTIONS, SettingsPage.press(row(PocketopSettings.HANGUL_FONT, v)).what());
        for (String command : SettingsPage.FILE_COMMANDS)
            assertEquals(new SettingsPage.Press(SettingsPage.Press.What.FILE, command, Map.of()), SettingsPage.press(row(command, v)));
    }

    @Test void 기준_화면은_페어링했고_켜_두었을_때만_다시_걸_수_있다() {
        SettingsPage.Connection paired = new SettingsPage.Connection(true, Pairing.PAIRED, List.of(), PacesetterStatus.FAILED);
        Values v = values(Map.of(), false, false, paired);
        assertEquals(SettingsPage.set(PocketopSettings.PACESETTER, "off"), SettingsPage.press(row(PocketopSettings.PACESETTER, v)).args());
        assertEquals("실패", row("pacesetter_again", v).value());
        assertEquals("pacesetter_apply", SettingsPage.press(row("pacesetter_again", v)).command());
        assertEquals(null, row("pacesetter_again", values(Map.of(PocketopSettings.PACESETTER, "off"), false, false, paired)));
        assertEquals(null, row("pacesetter_again", values(Map.of(), false, false)), "페어링 전");
        assertEquals(null, row(PocketopSettings.PACESETTER, values(Map.of(PocketopSettings.WIRELESS_USE, "off"), false, false, paired)));
    }

    @Test void 크래시_보고는_꺼진_채_시작하고_명령이_아니라_화면이_켠다() {
        Row off = row(PocketopSettings.CRASH_REPORTS, values(Map.of(), false, false));
        assertFalse(off.on());
        assertTrue(row(PocketopSettings.CRASH_REPORTS, values(Map.of(PocketopSettings.CRASH_REPORTS, true), false, false)).on());
        assertEquals(SettingsPage.Press.of(SettingsPage.Press.What.CRASH_REPORTS), SettingsPage.press(off));
        assertFalse(io.github.gjaku1031.pocketop.mcp.SettingsCommands.keys().contains(PocketopSettings.CRASH_REPORTS), "에이전트가 사람 대신 동의하지 못한다");
        assertEquals(SettingsPage.Press.What.CRASHES, SettingsPage.press(row("crashes", values(Map.of(), false, false))).what());
    }

    @Test void 크래시_보고를_켜는_자리_바로_위에_무엇을_보내는지_보인다() {
        List<String> ids = SettingsPage.rows(SettingsPage.Group.ABOUT, values(Map.of(), false, false)).stream().map(Row::id).toList();
        int note = ids.indexOf(SettingsPage.CRASH_NOTE);
        assertTrue(note >= 0, ids.toString());
        assertEquals(PocketopSettings.CRASH_REPORTS, ids.get(note + 1));
        assertTrue(row(SettingsPage.CRASH_NOTE, values(Map.of(), false, false)).label().startsWith("보내는 것: "));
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
                for (String s : new String[]{r.label(), r.sub(), r.value()})
                    assertFalse(s != null && s.matches("(?s).*[가-힣].*"), s);
        }
    }

    @Test void 라이선스_목록은_우리_것이_먼저_이름이_같은_것은_폴더로() {
        List<Legal.Doc> d = Legal.parse("LICENSE\nNOTICE\nandroid/x/enet/LICENSE\nandroid/x/opus/COPYING\nlicenses/wayland.txt\n");
        assertEquals(List.of("LICENSE", "NOTICE", "enet", "opus", "wayland"), d.stream().map(Legal.Doc::name).toList());
        assertEquals("android/x/enet/LICENSE", d.get(2).path());
    }

    @Test void 요청을_막거나_알림을_끈_확장은_있을_때만_보이고_누르면_푼다() {
        for (String key : List.of(PocketopSettings.EXTENSIONS_BLOCKED, PocketopSettings.EXTENSIONS_MUTED)) {
            assertTrue(SettingsPage.rows(SettingsPage.Group.CONNECTION, values(Map.of(), false, false)).stream().noneMatch(r -> r.id().equals(key)));
            Row r = row(key, values(Map.of(key, "example.b example.a"), false, false));
            assertEquals("example.a, example.b", r.value());
            assertEquals(SettingsPage.Press.What.UNBLOCK, SettingsPage.press(r).what());
        }
        assertEquals(SettingsPage.set(PocketopSettings.EXTENSION_ASKS, "off"), SettingsPage.press(row(PocketopSettings.EXTENSION_ASKS, values(Map.of(), false, false))).args());
    }

    @Test void 알림을_끈_대상은_하나씩_켠다() {
        Map<String, Object> stored = Map.of(PocketopSettings.EXTENSION_TARGETS_MUTED, "ssh dev worker\nexample.a build");
        List<Row> rows = SettingsPage.rows(SettingsPage.Group.CONNECTION, values(stored, false, false)).stream().filter(r -> r.id().startsWith(PocketopSettings.EXTENSION_TARGETS_MUTED)).toList();
        assertEquals(List.of("example.a: \u2068build\u2069", "ssh: \u2068dev worker\u2069"), rows.stream().map(Row::value).toList());
        assertEquals(SettingsPage.Press.What.UNMUTE, SettingsPage.press(rows.get(1)).what());
        assertEquals(new io.github.gjaku1031.pocketop.extension.MutedTargets.Target("ssh", "dev worker"), SettingsPage.mutedTarget(rows.get(1)));
        assertTrue(SettingsPage.rows(SettingsPage.Group.CONNECTION, values(Map.of(), false, false)).stream().noneMatch(r -> r.id().startsWith(PocketopSettings.EXTENSION_TARGETS_MUTED)));
    }
}
