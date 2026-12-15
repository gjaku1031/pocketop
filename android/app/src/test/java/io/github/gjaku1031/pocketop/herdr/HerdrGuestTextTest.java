package io.github.gjaku1031.pocketop.herdr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 모니터 herdr 준비에서 Pocketop 이 게스트 파일 글을 고치는 법 (ADR-0029 결정 1·5, #332 단순화) */
class HerdrGuestTextTest {
    // ---------- ~/.ssh/config: 예전 Pocketop 블록만 지운다 ----------
    private static final String OLD_BLOCK = "# >>> Pocketop 터미널 머신 (Pocketop 이 붙을 때마다 다시 씀, 고치지 마세요) >>>\n"
            + "Host dev\n    HostName 192.0.2.5\n    BatchMode yes\nHost *\n# <<< Pocketop 터미널 머신 <<<\n";

    @Test void 예전_Pocketop_블록만_지우고_사용자_줄은_그대로() {
        String user = "Host dev\n    HostName dev.example.net\n    User ubuntu\n";
        assertEquals(user, HerdrGuestText.withoutOldSshBlock(OLD_BLOCK + "\n" + user), "넣을 때 붙인 빈 줄 하나도 같이");
        assertEquals("# 내 설정\n" + user, HerdrGuestText.withoutOldSshBlock("# 내 설정\n" + OLD_BLOCK + user));
        assertEquals("", HerdrGuestText.withoutOldSshBlock(OLD_BLOCK));
    }

    @Test void 블록이_없으면_같은_글() {
        String user = "Host dev\n    User ubuntu\n";
        assertSame(user, HerdrGuestText.withoutOldSshBlock(user));
        assertSame("", HerdrGuestText.withoutOldSshBlock(""));
    }

    @Test void 끝_표시가_없으면_처음_표시_줄만() {
        assertEquals("Host a\n", HerdrGuestText.withoutOldSshBlock("# >>> Pocketop 터미널 머신 >>>\nHost a\n"));
    }

    // ---------- config.toml: [ui.toast] delivery = "terminal" ----------
    @Test void 설정이_없으면_ui_toast_를_새로() {
        assertEquals("[ui.toast]\ndelivery = \"terminal\"\n", HerdrGuestText.withTerminalToast(""));
        assertEquals("[theme]\nname = \"x\"\n\n[ui.toast]\ndelivery = \"terminal\"\n", HerdrGuestText.withTerminalToast("[theme]\nname = \"x\""));
    }

    @Test void ui_toast_가_있으면_머리_줄_아래에_한_줄만() {
        String old = "[ui]\nsound = true\n\n[ui.toast] # 알림\ndelay_seconds = 2\n\n[ui.toast.herdr]\nposition = \"top-right\"\n";
        assertEquals("[ui]\nsound = true\n\n[ui.toast] # 알림\ndelivery = \"terminal\"\ndelay_seconds = 2\n\n[ui.toast.herdr]\nposition = \"top-right\"\n",
                HerdrGuestText.withTerminalToast(old));
    }

    @Test void 사용자가_delivery_를_정했으면_어떤_값이든_그대로() {
        for (String old : new String[]{
                "[ui.toast]\ndelivery = \"system\"\n",
                "[ui.toast]\ndelivery = \"terminal\"\n",
                "[ui]\ntoast.delivery = \"off\"\n",
                "ui.toast.delivery = \"herdr\"\n",
                "[ui]\ntoast = { delivery = \"off\" }\n"})
            assertSame(old, HerdrGuestText.withTerminalToast(old), old);
    }

    @Test void 주석이거나_다른_표의_delivery_는_정한_것이_아니다() {
        assertEquals("[ui.toast]\ndelivery = \"terminal\"\n# delivery = \"off\"\n", HerdrGuestText.withTerminalToast("[ui.toast]\n# delivery = \"off\"\n"));
        assertEquals("[ui.toast]\ndelivery = \"terminal\"\n[ui.toast.clipboard]\ndelivery = 1\n",
                HerdrGuestText.withTerminalToast("[ui.toast]\n[ui.toast.clipboard]\ndelivery = 1\n"));
    }

    // ---------- ~/.bashrc: 머신 이름 alias 블록 ----------
    @Test void alias_블록을_파일_끝에_한_번() {
        String now = HerdrGuestText.withAliasBlock("export A=1");
        assertEquals("export A=1\n" + HerdrGuestText.BASH_BLOCK, now);
        assertTrue(HerdrGuestText.BASH_BLOCK.contains(". " + HerdrGuestText.ALIASES), "셸이 뜰 때마다 alias 스크립트를 읽는다");
        assertTrue(HerdrGuestText.BASH_BLOCK.contains(". " + HerdrGuestText.TIMEZONE), "켜 둔 셸이 폰의 시간대를 따른다 (#61)");
        assertSame(now, HerdrGuestText.withAliasBlock(now), "같으면 그대로");
        assertEquals(HerdrGuestText.BASH_BLOCK, HerdrGuestText.withAliasBlock(""));
    }

    @Test void 블록이_끝이_아니면_끝으로_옮기고_사용자_줄은_그대로() {
        String old = "a\n" + HerdrGuestText.BASH_BLOCK + "b\n";
        assertEquals("a\nb\n" + HerdrGuestText.BASH_BLOCK, HerdrGuestText.withAliasBlock(old));
    }

    @Test void 잠깐_쓴_대상_이름_블록은_지운다() {
        String old = "a\n# >>> Pocketop: herdr 대상 (Pocketop 이 고쳐 씀) >>>\nalias dev='pocketop-herdr dev'\n# <<< Pocketop: herdr 대상 <<<\nb\n";
        assertEquals("a\nb\n" + HerdrGuestText.BASH_BLOCK, HerdrGuestText.withAliasBlock(old));
    }

    @Test void 받는_곳은_최신_안정판_linux_aarch64() {
        assertEquals("https://github.com/herdrdev/herdr/releases/latest/download/herdr-linux-aarch64", HerdrGuestText.RELEASE_URL);
    }

    @Test void 확장에_넘기면_우리_블록만_빠진다() {
        assertEquals("export A=1\n", HerdrGuestText.withoutAliasBlock(HerdrGuestText.withAliasBlock("export A=1")));
        String ext = "# >>> pocketop:ssh >>>\nx\n# <<< pocketop:ssh <<<\n";
        assertEquals("a\n" + ext, HerdrGuestText.withoutAliasBlock("a\n" + HerdrGuestText.BASH_BLOCK + ext));
        assertEquals("a", HerdrGuestText.withoutAliasBlock("a"));
    }
}
