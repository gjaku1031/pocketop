package io.github.gjaku1031.pocketop.door;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** 상주 셋이 함께 쓰는 셸 한 줄. 상주마다의 글 전체는 RaceShellTest·InputShellTest·WorkerShellTest 가 글자까지 본다 */
class ResidentShellTest {
    private final ResidentShell shell = new ResidentShell(ResidentShellTest.class, "지어낸 상태: ");

    @Test void 작은따옴표는_셸에_맞게() {
        assertEquals("'a'\\''b'", ResidentShell.quote("a'b"));
    }

    @Test void 상태_줄은_마지막_것의_머리_뒤만() {
        assertEquals("상주 pid 2", shell.statusLine("WARNING: linker\n지어낸 상태: 상주 pid 1\n지어낸 상태: 상주 pid 2 \n끝\n"));
        assertNull(shell.statusLine("Error: Could not find or load main class\n"));
        assertNull(shell.statusLine("다른 상태: 상주 pid 1\n"), "다른 상주의 줄은 아니다");
    }
}
