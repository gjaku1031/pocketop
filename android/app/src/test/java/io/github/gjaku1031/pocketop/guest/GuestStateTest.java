package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.text.TestTexts;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** rootfs 의 표시 파일로 설치 단계를 읽는다 (#230): 앱이 죽었다 켜져도 어디서 이어 갈지 */
class GuestStateTest {
    @TempDir Path root;

    private void put(String rel, String content) throws IOException {
        Files.createDirectories(root.resolve(rel).getParent());
        Files.write(root.resolve(rel), content.getBytes(StandardCharsets.UTF_8));
    }

    private GuestState state(boolean installed) { return GuestState.read(root.toFile(), installed); }

    @Test void 아무것도_없으면_설치_안_됨() {
        GuestState g = state(false);
        assertFalse(g.stage1Done());
        assertFalse(g.stage1Interrupted());
        assertFalse(g.desktopUsable());
    }

    @Test void base_만_풀리고_설치_스크립트가_안_끝났으면_끊긴_것() throws IOException {
        put("var/lib/pocketop/base", "ubuntu-base-26.04.1\n");
        put("usr/local/share/pocketop/guest-rev", "1\n");
        GuestState g = state(true);
        assertTrue(g.stage1Interrupted());
        assertFalse(g.stage1Done());
        assertFalse(g.refreshNeeded(), "갱신이 아니라 이어서 설치");
    }

    @Test void 설치_스크립트가_끝나면_1단계_끝이고_APK_의_판이_오르면_갱신() throws IOException {
        put("var/lib/pocketop/base", "ubuntu-base-26.04.1\n");
        put("var/lib/pocketop/guest-rev", "1\n");
        put("usr/local/share/pocketop/guest-rev", "1\n");
        assertTrue(state(true).stage1Done());
        assertFalse(state(true).refreshNeeded());
        put("usr/local/share/pocketop/guest-rev", "2\n");
        assertTrue(state(true).refreshNeeded());
        assertEquals("ubuntu-base-26.04.1", state(true).base);
    }

    @Test void 예전에_손으로_넣은_rootfs_는_표시가_없어도_쓰던_대로_쓴다() throws IOException {
        put("usr/local/share/pocketop/guest-rev", "1\n");
        put("usr/bin/startplasma-wayland", "");
        GuestState g = state(true);
        assertTrue(g.stage1Done());
        assertTrue(g.refreshNeeded(), "한 번도 맞춘 적 없으니 갱신을 권한다");
        assertTrue(g.desktopUsable(), "데스크탑 타일을 막지 않는다");
        assertFalse(g.desktopDone());
    }

    @Test void 앱이_만든_rootfs_의_데스크탑은_마무리까지_끝나야_쓴다() throws IOException {
        put("var/lib/pocketop/base", "ubuntu-base-26.04.1\n");
        put("var/lib/pocketop/guest-rev", "1\n");
        put("usr/bin/startplasma-wayland", "");
        assertTrue(state(true).desktopInterrupted());
        assertFalse(state(true).desktopUsable());
        put("var/lib/pocketop/desktop-installed", "ubuntu-r1-rc5-desktop\n");
        assertTrue(state(true).desktopDone());
        assertTrue(state(true).desktopUsable());
        assertEquals("ubuntu-r1-rc5-desktop", state(true).desktop, "예전 표시(팩 이름 한 줄)는 그대로");
        put("var/lib/pocketop/desktop-installed", "pack=ubuntu-r1-rc7-desktop\nkde=ubuntu-r1-rc7-desktop\n"
                + "kwin=4:6.6.7-0ubuntu0.1+droiddeck1\nmesa=ubuntu-r1-rc7\n");
        assertTrue(state(true).desktopDone());
        assertEquals("ubuntu-r1-rc7-desktop (KWin 6.6.7, Mesa ubuntu-r1-rc7)", state(true).desktop);
    }

    @Test void 깐_게스트에_새_팩으로_다시_설치하면_KDE_가_옛_판인_것을_보인다() throws IOException {
        put("var/lib/pocketop/base", "ubuntu-base-26.04.1\n");
        put("var/lib/pocketop/guest-rev", "1\n");
        put("usr/bin/startplasma-wayland", "");
        put("var/lib/pocketop/desktop-installed", "pack=ubuntu-r1-rc7-desktop\nkde=ubuntu-r1-rc5-desktop\n"
                + "kwin=4:6.6.6-0ubuntu0.1+droiddeck1\nmesa=ubuntu-r1-rc7\n");
        assertEquals("ubuntu-r1-rc7-desktop (KDE ubuntu-r1-rc5-desktop 그대로, KWin 6.6.6, Mesa ubuntu-r1-rc7)", state(true).desktop);
        TestTexts.use("en");
        assertEquals("ubuntu-r1-rc7-desktop (KDE ubuntu-r1-rc5-desktop kept, KWin 6.6.6, Mesa ubuntu-r1-rc7)", state(true).desktop);
    }
}
