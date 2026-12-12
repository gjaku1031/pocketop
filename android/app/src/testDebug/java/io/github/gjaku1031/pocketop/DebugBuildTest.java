package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.notice.UnlockSkip;
import io.github.gjaku1031.pocketop.settings.DeckSettings;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/** 개발판: 개발자 옵션을 켜면 건너뛰기가 보이고 켜진다 (#15) */
class DebugBuildTest {
    @Test void 개발판에서는_건너뛰기가_보인다() {
        UnlockSkip skip = UnlockSkip.ofThisBuild();
        assertTrue(skip.set(true));
        SettingsPage.Values v = new SettingsPage.Values(Map.of(DeckSettings.DEVELOPER, true), List.of(), skip.devBuild(), skip.on(), "", SettingsPage.Connection.NONE, SettingsUbuntu.Ubuntu.NONE, SettingsPage.Keyboard.NONE, SettingsPage.Token.NONE);
        assertTrue(SettingsPage.rows(SettingsPage.Group.ABOUT, v).stream().anyMatch(r -> r.id().equals("skip")));
    }
}
