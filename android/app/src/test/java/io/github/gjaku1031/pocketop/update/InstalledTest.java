package io.github.gjaku1031.pocketop.update;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** 깔린 Deck 을 누가 깔았는지로 개발 빌드인지 가른다 (#109) */
class InstalledTest {

    private static final String SELF = "io.github.gjaku1031.pocketop";

    @Test
    void Deck_이_스스로_깐_빌드는_개발_빌드가_아니다() {
        assertEquals(false, Installed.of(185, SELF, SELF).devBuild);
    }

    @Test
    void adb_로_깐_빌드는_설치_주체가_없어_개발_빌드() {
        assertEquals(true, Installed.of(180, null, SELF).devBuild);
    }

    @Test
    void 셸이나_다른_앱이_깐_빌드도_개발_빌드() {
        assertEquals(true, Installed.of(180, "com.android.shell", SELF).devBuild);
        assertEquals(true, Installed.of(180, "com.google.android.packageinstaller", SELF).devBuild);
    }

    @Test
    void 번호는_그대로() {
        assertEquals(180, Installed.of(180, null, SELF).versionCode);
    }
}
