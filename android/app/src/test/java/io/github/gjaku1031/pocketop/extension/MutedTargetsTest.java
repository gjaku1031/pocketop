package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

/** 알림을 끈 대상들의 기록 (ADR-0063) */
class MutedTargetsTest {
    @Test void 넣고_빼고_확장마다_따로() {
        MutedTargets m = MutedTargets.read("").with("ssh", "dev 워커 1").with("ssh", "dev 워커 1").with("example.a", "dev 워커 1").with("ssh", "a: b");
        assertEquals(Set.of("dev 워커 1", "a: b"), m.of("ssh"));
        assertEquals(m.write(), MutedTargets.read(m.write()).write());
        assertEquals(Set.of("a: b"), m.without("ssh", "dev 워커 1").of("ssh"));
        assertEquals(Set.of("dev 워커 1"), m.without("ssh", "dev 워커 1").of("example.a"));
        assertEquals(Set.of(), m.of("example"));
        assertEquals("", m.without("ssh", "dev 워커 1").without("ssh", "a: b").without("example.a", "dev 워커 1").write());
        assertEquals(List.of("example.a", "ssh", "ssh"), m.all().stream().map(MutedTargets.Target::ext).toList());
    }

    @Test void 대상의_꼴() {
        for (String ok : List.of("a", " 앞의 빈칸", "x".repeat(Asks.TITLE), "\ud83d\ude00".repeat(Asks.TITLE))) assertTrue(MutedTargets.valid(ok), ok);
        for (String bad : List.of("", "  ", "\u200b", "a\nb", "a\tb", "a\u0085b", "\ud800", "x".repeat(Asks.TITLE + 1))) assertFalse(MutedTargets.valid(bad), bad);
    }

    @Test void 가져오는_글을_가린다() {
        for (String ok : List.of("", "ssh dev 워커\nexample.a x")) assertTrue(MutedTargets.validStored(ok), ok);
        for (String bad : List.of("ssh", "ssh ", "SSH x", "ssh a\n\nssh b", "ssh a\tb")) assertFalse(MutedTargets.validStored(bad), bad);
    }
}
