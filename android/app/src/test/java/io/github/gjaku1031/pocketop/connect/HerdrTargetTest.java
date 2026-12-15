package io.github.gjaku1031.pocketop.connect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 게스트 pocketop-herdr 가 쓰는 붙은 herdr 표시 "/run/pocketop/herdr-target" 읽기 (#372, 여러 줄 #412) */
class HerdrTargetTest {
    @Test
    void 머신_이름과_살아_있는_셸_pid() {
        assertEquals("dev", HerdrTarget.parse("dev 12345\n", pid -> pid == 12345));
        assertEquals("my-host.lan", HerdrTarget.parse("my-host.lan 7", pid -> true));
        assertEquals("dev", HerdrTarget.machine("dev"));
        assertTrue(HerdrTarget.inHerdr("dev"));
    }

    @Test
    void 로컬_herdr_는_칩을_숨기되_herdr_안으로_본다() {
        String a = HerdrTarget.parse("@local 99", pid -> true);
        assertEquals(HerdrTarget.LOCAL, a);
        assertNull(HerdrTarget.machine(a));
        assertTrue(HerdrTarget.inHerdr(a));
    }

    @Test
    void 셸이_죽어_남은_파일은_STALE() {
        String a = HerdrTarget.parse("dev 12345\n", pid -> false);
        assertEquals(HerdrTarget.STALE, a);
        assertNull(HerdrTarget.machine(a));
        assertFalse(HerdrTarget.inHerdr(a));
    }

    @Test
    void 꼴이_틀리면_없음() {
        assertNull(HerdrTarget.parse(null, pid -> true));
        assertNull(HerdrTarget.parse("", pid -> true));
        assertNull(HerdrTarget.parse("dev", pid -> true));
        assertNull(HerdrTarget.parse("dev abc", pid -> true));
        assertNull(HerdrTarget.parse("dev -3", pid -> true));
        assertNull(HerdrTarget.parse("$(rm) 12", pid -> true));
        assertNull(HerdrTarget.parse("a b 12", pid -> true));
        assertFalse(HerdrTarget.inHerdr(null));
    }

    @Test
    void 폰_데스크탑_어디서_붙었든_마지막으로_붙은_것() {
        assertEquals("dev", HerdrTarget.parse("dev 12 desktop", pid -> true), "데스크탑 터미널의 herdr (#412)");
        assertEquals(HerdrTarget.LOCAL, HerdrTarget.parse("@local 12 phone", pid -> true), "폰 터미널의 herdr (#412)");
        assertEquals(HerdrTarget.STALE, HerdrTarget.parse("dev 12 desktop", pid -> false));
        assertNull(HerdrTarget.parse("dev 12 unknown", pid -> true), "모르는 터미널(POCKETOP_TERM 없음)은 보지 않는다");
        assertEquals("dev", HerdrTarget.parse("dev 12", pid -> true), "터미널 칸이 없는 옛 줄 (#377 전 pocketop-herdr)");
        assertNull(HerdrTarget.parse("dev 12 desktop x", pid -> true));
    }

    @Test
    void 없앤_모니터_터미널의_옛_줄은_버린다() {
        // #412 ②: 모니터 터미널을 없앴다. 옛 판이 남긴 monitor 줄은 붙은 것으로 보지 않는다 (ADR-0031 결정 4)
        assertNull(HerdrTarget.parse("dev 12 monitor", pid -> true));
        assertEquals("arch", HerdrTarget.parse("arch 11 desktop\ndev 12 monitor\n", pid -> true), "뒤에 남은 monitor 줄에 가리지 않는다");
    }

    @Test
    void 여러_줄이면_살아_있는_마지막_줄() {
        String two = "dev 11 phone\narch 22 desktop\n";
        assertEquals("arch", HerdrTarget.parse(two, pid -> true), "마지막으로 붙은 것이 이긴다 (#412)");
        assertEquals("dev", HerdrTarget.parse(two, pid -> pid == 11), "마지막 것의 셸이 죽었으면 그 앞에 붙어 아직 도는 것");
        assertEquals(HerdrTarget.STALE, HerdrTarget.parse(two, pid -> false), "모두 죽었으면 STALE");
        assertEquals("dev", HerdrTarget.parse("dev 11 desktop\n$(rm) 3\narch 4 unknown\n\n", pid -> true), "꼴이 틀린 줄·모르는 터미널 줄은 건너뛴다");
    }
}
