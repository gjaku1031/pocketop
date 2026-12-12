package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertFalse;

import io.github.gjaku1031.pocketop.notice.UnlockSkip;
import io.github.gjaku1031.pocketop.settings.DeckSettings;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/** 밖에 내는 종류(안정판·개발판): 개발자 옵션을 켜도 건너뛰기가 없고 켜지지도 않는다. 이 시험은 release 로 빌드한 코드에서 돈다 (#15) */
class ReleaseBuildTest {
    @Test void 밖에_내는_종류에는_건너뛰기가_없다() {
        UnlockSkip skip = UnlockSkip.ofThisBuild();
        assertFalse(skip.set(true));
        SettingsPage.Values v = new SettingsPage.Values(Map.of(DeckSettings.DEVELOPER, true), List.of(), skip.devBuild(), skip.on(), "", "", SettingsPage.Connection.NONE, SettingsUbuntu.Ubuntu.NONE, SettingsPage.Keyboard.NONE, SettingsPage.Token.NONE);
        assertFalse(SettingsPage.rows(SettingsPage.Group.ABOUT, v).stream().anyMatch(r -> r.id().equals("skip")));
    }
}
