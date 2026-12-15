package io.github.gjaku1031.pocketop.guest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 앱이 herdr 를 준비해 주던 홈 가리기 (#144) */
class HerdrHomeTest {
    @TempDir File home;

    private boolean with(String bashrc) throws IOException {
        Files.write(new File(home, ".bashrc").toPath(), bashrc.getBytes(StandardCharsets.UTF_8));
        return HerdrHome.of(home);
    }

    @Test void 예전_판이_쓴_블록이_있으면_쓰던_홈() throws IOException {
        // 예전 판이 쓴 글자 그대로: 상수를 바꾸면 쓰던 사람이 모두 빠진다
        assertTrue(with("export A=1\n# >>> Pocketop: herdr alias (Pocketop 이 고쳐 씀) >>>\nx\n# <<< Pocketop: herdr alias <<<\n"));
        assertTrue(with("# >>> Pocketop: herdr 대상 (Pocketop 이 고쳐 씀) >>>\n"));
    }

    @Test void 새_홈이거나_사용자가_블록을_지웠으면_아니다() throws IOException {
        assertFalse(HerdrHome.of(home), ".bashrc 가 없다");
        assertFalse(with(""));
        assertFalse(with("# ~/.bashrc: executed by bash(1) for non-login shells.\nalias dev='herdr --remote dev'\n"));
        assertFalse(with("echo '# >>> Pocketop: herdr alias'\n"), "줄 첫머리만 본다");
    }

    @Test void 읽지_못하면_쓰던_홈으로_본다() throws IOException {
        File f = new File(home, ".bashrc");
        with("x\n");
        org.junit.jupiter.api.Assumptions.assumeTrue(f.setReadable(false) && !f.canRead());   // root 로 돌면 건너뛴다
        assertTrue(HerdrHome.of(home));
    }
}
