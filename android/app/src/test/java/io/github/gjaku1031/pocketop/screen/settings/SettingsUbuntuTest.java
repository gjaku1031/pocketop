package io.github.gjaku1031.pocketop.screen.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Kind;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Press;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Row;
import io.github.gjaku1031.pocketop.screen.settings.SettingsUbuntu.Ubuntu;
import io.github.gjaku1031.pocketop.guest.GuestSize;
import io.github.gjaku1031.pocketop.text.TestTexts;
import io.github.gjaku1031.pocketop.text.Texts;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/** 설정의 우분투 묶음 (#17) */
class SettingsUbuntuTest {
    private static final GuestSize SIZE = new GuestSize(9L << 30, 2L << 30, 40L << 30);

    private static Ubuntu full(boolean desktop, String doing, String failed, String later) {
        return new Ubuntu(true, "26.04.1", 12, true, desktop, desktop, desktop, doing, false, failed, SIZE, "3일 전", later);
    }

    private static Row row(String id, Ubuntu u) {
        for (Row r : SettingsUbuntu.rows(u)) if (r.id().equals(id)) return r;
        return null;
    }

    @Test void 우분투가_없으면_설치와_복원만_할_수_있다() {
        assertEquals(new Press(Press.What.COMMAND, "ubuntu_replace", Map.of("keep_home", "true")), SettingsPage.press(row("ubuntu_install", Ubuntu.NONE)));
        assertEquals("없음", row("ubuntu_state", Ubuntu.NONE).value());
        for (String id : List.of("ubuntu_refresh", "ubuntu_replace", "ubuntu_desktop_install")) assertNull(row(id, Ubuntu.NONE), id);
        assertEquals(Press.What.RESTORE, SettingsPage.press(row("backup_import", Ubuntu.NONE)).what());
    }

    @Test void 상태와_마지막_백업을_보인다() {
        Ubuntu u = full(true, null, null, null);
        assertEquals("Ubuntu 26.04.1", row("ubuntu_state", u).value());
        assertEquals("갱신 필요", row("ubuntu_refresh", u).value());
        assertEquals("마지막 백업: 3일 전", row("backup_export", u).value());
        assertEquals("우분투 9.0GB (홈 2.0GB) · 폰에 남은 공간 40.0GB", row("ubuntu_size", u).value());
    }

    @Test void 한국어일_때_잰_용량도_언어를_바꾸면_그_언어로_보인다() {
        Ubuntu u = full(true, null, null, null);
        row("ubuntu_size", u);
        TestTexts.use("en");
        assertEquals("Ubuntu 9.0GB (home 2.0GB) · 40.0GB free on the phone", row("ubuntu_size", u).value());
    }

    /** Chrome 은 쓰고 싶은 사람이 우분투에서 깐다 (#135). 명령은 남는다 (GuestCommandsTest) */
    @Test void Chrome_줄은_데스크탑이_있든_없든_없다() {
        for (Ubuntu u : List.of(Ubuntu.NONE, full(false, null, null, null), full(true, null, null, null)))
            for (Row r : SettingsUbuntu.rows(u)) assertFalse((r.id() + r.label()).toLowerCase(java.util.Locale.ROOT).contains("chrome"), r.id());
    }

    /** Wine 은 데스크탑의 일부다 (메인 결정 12-20): 켜고 끄는 스위치가 없다 */
    @Test void Wine_스위치는_없다() {
        assertNull(row("ubuntu_wine", full(true, null, null, null)));
    }

    @Test void 데스크탑을_까는_중에는_끊겼다고_하지_않는다() {
        for (String doing : new String[]{null, "데스크탑 설치 · 푸는 중"}) {
            Ubuntu u = new Ubuntu(true, "26.04", 1, false, true, false, true, doing, false, null, SIZE, "오늘", null);
            assertEquals(doing == null ? "끊김 — 누르면 이어서" : null, row("ubuntu_desktop_install", u).value());
        }
    }

    @Test void 도는_일이_있으면_맨_위에_진행을_없으면_마지막_실패를() {
        Row first = SettingsUbuntu.rows(full(true, "우분투 갱신 · 받는 중 30%", "지난 실패", null)).get(0);
        assertEquals("우분투 갱신 · 받는 중 30%", first.value());
        assertEquals("지난 실패", SettingsUbuntu.rows(full(true, null, "지난 실패", null)).get(0).value());
        assertEquals("ubuntu_state", SettingsUbuntu.rows(full(true, null, null, null)).get(0).id());
    }

    @Test void 다시_설치는_멈출_수_있는_동안만_멈추기를_보인다() {
        Row stop = row("ubuntu_replace_stop", new Ubuntu(true, "26.04", 1, false, true, true, true, "우분투 설치 · 받는 중", true, null, SIZE, "오늘", null));
        assertEquals(Press.command("ubuntu_replace_stop", Map.of()), SettingsPage.press(stop));
        assertEquals(Texts.get(R.string.settings_ubuntu_stop_sub), stop.sub());
        assertNull(row("ubuntu_replace_stop", full(true, "우분투 설치 · 제자리에 넣는 중", null, null)));
        assertNull(row("ubuntu_replace_stop", full(true, null, null, null)));
    }

    @Test void 가상_머신에서_도는_판은_통째로_깔고_마저_깐다() {
        for (boolean cut : new boolean[]{false, true}) {
            Ubuntu u = new Ubuntu(true, "", 0, cut, !cut, !cut, false, null, false, null, SIZE, "오늘", null, false, null, true);
            assertNull(row("ubuntu_refresh", u));
            assertNull(row("ubuntu_desktop_remove", u));
            assertEquals(cut ? "끊김" : "Ubuntu", row("ubuntu_state", u).value());
            assertNull(row("ubuntu_state", u).sub());
            assertEquals(cut, row("ubuntu_desktop_install", u) != null);
            assertEquals(Press.What.OPTIONS, SettingsPage.press(row("ubuntu_replace", u)).what());
        }
    }

    @Test void 멈춘_설치는_어디까지_왜인지_상태_줄에_보인다() {
        Ubuntu u = new Ubuntu(true, "", 0, true, false, false, false, null, false, null, SIZE, "오늘", null, false, null, true, null,
                io.github.gjaku1031.pocketop.headline.PhoneHeadline.State.fake("cut").cut);
        assertEquals("끊김", row("ubuntu_state", u).value());
        assertEquals("6/7(우분투 설치) · 저장 공간 부족", row("ubuntu_state", u).sub());
    }

    @Test void 데스크톱_전용_모드는_켤_때_앱을_보이고_끌_때는_바로_끈다() {
        for (boolean on : new boolean[]{false, true}) {
            Row r = row("desktop_only", new Ubuntu(true, "", 0, false, true, true, false, null, false, null, SIZE, "오늘", null, false, null, true, new io.github.gjaku1031.pocketop.appstop.DesktopOnly.Look(on, null)));
            assertEquals(on, r.on());
            assertEquals(Press.What.ONLY, SettingsPage.press(r).what(), "줄을 누르면 늘 창이다");
            assertEquals(on ? Press.What.COMMAND : Press.What.ONLY, SettingsPage.press(r.flip()).what());
        }
        assertEquals("only_off", SettingsPage.press(row("desktop_only", new Ubuntu(true, "", 0, false, true, true, false, null, false, null, SIZE, "오늘", null, false, null, true,
                new io.github.gjaku1031.pocketop.appstop.DesktopOnly.Look(true, null))).flip()).command());
        assertNull(row("desktop_only", full(true, null, null, null)), "지금 판에는 없다");
    }

    @Test void CPU_성능은_둘_가운데_고르고_절전_모드라고_말한다() {
        for (boolean cool : new boolean[]{false, true}) {
            Ubuntu u = new Ubuntu(true, "", 0, false, true, true, false, null, false, null, SIZE, "오늘", null, false, null, true, null, null, new io.github.gjaku1031.pocketop.cpulimit.CpuChoice.Look(cool, null));
            Row r = row("cpu_set", u);
            assertEquals(cool ? "발열 줄이기" : "보통", r.value());
            assertTrue(r.info().contains("절전 모드"));
            assertEquals(Press.What.OPTIONS, SettingsPage.press(r).what());
            assertEquals(List.of(new SettingsPage.Option("normal", "보통", !cool), new SettingsPage.Option("cool", "발열 줄이기 (절전 모드)", cool)), SettingsUbuntu.options("cpu_set", u));
        }
        Press p = SettingsPage.choose("cpu_set", "cool");
        assertEquals("cpu_set", p.command());
        assertEquals(Map.of("mode", "cool"), p.args());
        assertNull(row("cpu_set", full(true, null, null, null)), "삼성이 아닌 폰과 지금 판에는 없다");
    }

    @Test void 다시_설치는_홈만_남기기와_전부_지우기를_고른다() {
        assertEquals(Press.What.OPTIONS, SettingsPage.press(row("ubuntu_replace", full(true, null, null, null))).what());
        assertEquals(List.of("홈만 남기기", "전부 지우기"), SettingsUbuntu.options("ubuntu_replace", Ubuntu.NONE).stream().map(SettingsPage.Option::label).toList());
        assertEquals(Map.of("keep_home", "false"), SettingsPage.choose("ubuntu_replace", "false").args());
    }

    @Test void 종료할_때_하기로_한_것이_줄에_보인다() {
        assertEquals("종료할 때", row("ubuntu_refresh", full(true, null, null, "ubuntu_refresh")).value());
        assertEquals("종료할 때", row("backup_import", full(true, null, null, "backup_import")).value());
    }

    @Test void 영어면_한글이_없다() {
        TestTexts.use("en");
        for (Ubuntu u : List.of(Ubuntu.NONE, new Ubuntu(true, "26.04", 1, false, true, false, true, null, false, null, null, "none yet", null),
                new Ubuntu(true, "26.04", 1, true, true, true, true, "x", true, null, SIZE, "today", "ubuntu_refresh")))
            for (Row r : SettingsUbuntu.rows(u))
                for (String s : new String[]{r.label(), r.sub(), r.value()}) assertFalse(s != null && s.matches("(?s).*[가-힣].*"), s);
        for (SettingsPage.Option o : SettingsUbuntu.options("ubuntu_replace", Ubuntu.NONE)) assertFalse(o.label().matches(".*[가-힣].*"), o.label());
    }
}
