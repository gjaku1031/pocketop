package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.notice.UnlockSkip;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage;
import io.github.gjaku1031.pocketop.screen.settings.SettingsUbuntu;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/** 폰에서 시험하는 종류: 개발자 옵션을 켜면 건너뛰기가 보이고 켜진다 (#15) */
class DebugBuildTest {
    @Test void 시험용_종류에서는_건너뛰기가_보인다() {
        UnlockSkip skip = UnlockSkip.ofThisBuild();
        assertTrue(skip.set(true));
        SettingsPage.Values v = new SettingsPage.Values(Map.of(PocketopSettings.DEVELOPER, true), List.of(), skip.devBuild(), skip.on(), "", "", SettingsPage.Connection.NONE, SettingsUbuntu.Ubuntu.NONE, SettingsPage.Token.NONE);
        assertTrue(SettingsPage.rows(SettingsPage.Group.ABOUT, v).stream().anyMatch(r -> r.id().equals("skip")));
    }
}
