package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.gjaku1031.pocketop.extension.Dependencies.Candidate;
import io.github.gjaku1031.pocketop.failure.ShownFailure;

import io.github.gjaku1031.pocketop.catalog.Repository;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** 함께 깔 것 고르기 (규격 3.4): 의존이 먼저이고, 풀 수 없으면 어느 확장이 어느 판을 바라는지 적어 거절한다 */
class DependenciesTest {
    /** 목록에 있는 판과 깔린 확장. "a 1.0.0: b ^1.0.0, c? *, !d" = a 1.0.0 이 b 에 기대고 c 를 권하고 d 와 충돌한다 */
    private final Map<String, Candidate> list = new TreeMap<>();
    private final Map<String, Records.Entry> installed = new TreeMap<>();
    /** 찾아본 id */
    private final List<String> asked = new ArrayList<>();
    private Set<String> optional = Set.of();

    private static Candidate candidate(String text, Origin from) {
        String[] head = text.split(": ");
        String[] id = head[0].split(" ");
        List<Object> depends = new ArrayList<>(), conflicts = new ArrayList<>();
        if (head.length > 1) for (String one : head[1].split(", ")) {
            if (one.startsWith("!")) { conflicts.add(one.substring(1)); continue; }
            String[] d = one.split(" ", 2);
            boolean optional = d[0].endsWith("?");
            depends.add(Examples.object("id", d[0].replace("?", ""), "version", d[1], "optional", optional));
        }
        return new Candidate(new Manifest(Examples.object("id", id[0], "version", id[1], "depends", depends, "conflicts", conflicts)), from);
    }

    private void listed(String... all) { for (String t : all) listed(t, FakeExtensionPort.OFFICIAL); }
    private void listed(String text, Origin from) { Candidate c = candidate(text, from); list.put(c.id(), c); }

    private void installed(String... all) { for (String t : all) installedFrom("official", t); }
    private void installedFrom(String origin, String text) {
        Candidate c = candidate(text, FakeExtensionPort.OFFICIAL);
        installed.put(c.id(), new Records.Entry(c.id(), c.version(), "installed", origin, null, "/opt/x", "base", false, Depend.of(c.manifest()),
                Manifest.strings(c.manifest().json(), "conflicts"), List.of()));
    }

    private String plan(String root) throws Exception { return plan(root, FakeExtensionPort.OFFICIAL); }
    private String plan(String root, Origin from) throws Exception {
        List<Candidate> out = Dependencies.resolve(candidate(root, from), optional, installed, (id, asker) -> { asked.add(id); return list.get(id); });
        return String.join(", ", out.stream().map(c -> c.id() + " " + c.version()).toList());
    }

    private String refused(String root) { return assertThrows(ShownFailure.class, () -> plan(root)).getMessage(); }

    @Test void 의존을_먼저_깐다() throws Exception {
        listed("wine 9.0.0: box64 ^1.0.0", "box64 1.2.0", "fonts 1.0.0");
        assertEquals("fonts 1.0.0, box64 1.2.0, wine 9.0.0, game 1.0.0", plan("game 1.0.0: wine ^9.0.0, fonts *"));
        assertEquals("plain 1.0.0", plan("plain 1.0.0"));
    }

    @Test void 같은_것에_둘이_기대면_한_번만_깐다() throws Exception {
        listed("b 1.0.0: d ^1.0.0", "c 1.0.0: d >=1.1.0", "d 1.1.0");
        assertEquals("d 1.1.0, b 1.0.0, c 1.0.0, a 1.0.0", plan("a 1.0.0: b *, c *"));
    }

    @Test void 깔린_판이_맞으면_그대로_쓰고_찾지도_않는다() throws Exception {
        installed("box64 1.0.0");
        listed("box64 1.2.0");
        assertEquals("wine 9.0.0", plan("wine 9.0.0: box64 ^1.0.0"));
        assertEquals(List.of(), asked);
    }

    @Test void 깔린_판이_낮으면_올린다() throws Exception {
        installed("box64 1.0.0");
        listed("box64 1.2.0");
        assertEquals("box64 1.2.0, wine 9.0.0", plan("wine 9.0.0: box64 ^1.1.0"));
    }

    @Test void 찾지_못하거나_판이_안_맞으면_누가_무엇을_바라는지_알린다() {
        assertEquals("wine 에 필요한 확장을 찾지 못했어요: box64 (^1.0.0)", refused("wine 9.0.0: box64 ^1.0.0"));
        listed("box64 2.0.0");
        assertEquals("wine 에는 box64 의 ^1.0.0 판이 필요한데, 여기서 쓸 수 있는 판은 2.0.0 이에요", refused("wine 9.0.0: box64 ^1.0.0"));
        installed("box64 1.5.0");
        listed("box64 1.4.0");
        assertEquals("wine 에는 box64 의 ~1.4.0 판이 필요한데, 여기서 쓸 수 있는 판은 1.5.0 이에요", refused("wine 9.0.0: box64 ~1.4.0"), "낮은 판으로는 가지 않는다");
    }

    @Test void 둘이_바라는_판이_다르면_거절한다() {
        listed("b 1.0.0: d ^1.0.0", "c 1.0.0: d ^2.0.0", "d 1.1.0");
        assertEquals("c 에는 d 의 ^2.0.0 판이 필요한데, 여기서 쓸 수 있는 판은 1.1.0 이에요", refused("a 1.0.0: b *, c *"));
    }

    @Test void 올리면_깨지는_확장은_함께_올릴_수_있을_때만() throws Exception {
        installed("chips 1.0.0", "starter 1.0.0: chips ^1.0.0");
        assertEquals("starter 에는 chips 의 ^1.0.0 판이 필요한데, 여기서 쓸 수 있는 판은 2.0.0 이에요", refused("chips 2.0.0"));
        listed("starter 1.0.0: chips ^1.0.0");
        assertEquals("starter 에는 chips 의 ^1.0.0 판이 필요한데, 여기서 쓸 수 있는 판은 2.0.0 이에요", refused("chips 2.0.0"), "같은 판은 올리는 것이 아니다");
        listed("starter 1.1.0: chips ^1.0.0");
        assertEquals("starter 에는 chips 의 ^1.0.0 판이 필요한데, 여기서 쓸 수 있는 판은 2.0.0 이에요", refused("chips 2.0.0"), "올려도 안 맞는다");
        listed("starter 1.1.0: chips ^2.0.0, fonts *", "fonts 1.0.0");
        assertEquals("chips 2.0.0, fonts 1.0.0, starter 1.1.0", plan("chips 2.0.0"));
        installed("starter 1.0.0: chips? ^1.0.0");
        assertEquals("chips 2.0.0", plan("chips 2.0.0"), "권할 뿐인 범위는 막지 않는다");
    }

    @Test void 이번에_건드리지_않는_어긋남은_막지_않는다() throws Exception {
        installed("old 1.0.0: gone ^1.0.0");
        assertEquals("a 1.0.0", plan("a 1.0.0"));
    }

    @Test void 순환이면_거절하고_고리를_보인다() {
        listed("b 1.0.0: c *", "c 1.0.0: a *");
        assertEquals("확장들이 돌아가며 서로를 필요로 해요: a → b → c → a", refused("a 1.0.0: b *"));
        listed("x 1.0.0: y *", "y 1.0.0: x *");
        assertEquals("확장들이 돌아가며 서로를 필요로 해요: x → y → x", refused("a 2.0.0: x *"), "고른 확장이 고리 밖에 있어도");
    }

    @Test void 깔린_확장을_지나_도는_고리도_거절한다() {
        installed("a 1.0.0", "b 1.0.0: a *");
        assertEquals("확장들이 돌아가며 서로를 필요로 해요: a → b → a", refused("a 1.1.0: b *"));
    }

    @Test void 권하는_것은_고른_것만_깐다() throws Exception {
        listed("chips 1.0.0", "dock 1.0.0: starter? *");
        String starter = "starter 1.0.0: chips *, dock? ^1.0.0, missing? *";
        assertEquals("chips 1.0.0, starter 1.0.0", plan(starter));
        optional = Set.of("dock");
        assertEquals("chips 1.0.0, dock 1.0.0, starter 1.0.0", plan(starter), "권하는 것이 되돌아 권해도 순환이 아니다");
        optional = Set.of("dock", "starter");
        assertEquals("chips 1.0.0, starter 1.0.0, dock 1.0.0", plan(starter), "고리면 꼭 있어야 하는 것의 차례만 지킨다");
        optional = Set.of("missing");
        assertEquals("starter 에 필요한 확장을 찾지 못했어요: missing (*)", refused(starter));
    }

    @Test void 꼭_있어야_하는_의존은_권하는_고리_속에서도_먼저다() throws Exception {
        listed("b 1.0.0: a *");
        optional = Set.of("b");
        assertEquals("a 1.0.0, b 1.0.0", plan("a 1.0.0: b? *"));
    }

    @Test void 충돌은_한쪽만_적어도_걸린다() throws Exception {
        installed("win 1.0.0");
        assertEquals("mac 와(과) win 은(는) 함께 쓸 수 없어요", refused("mac 1.0.0: !win"));
        installed("win 1.0.0: !mac");
        assertEquals("mac 와(과) win 은(는) 함께 쓸 수 없어요", refused("mac 1.0.0"));
        listed("dock 1.0.0: !win");
        assertEquals("dock 와(과) win 은(는) 함께 쓸 수 없어요", refused("other 1.0.0: dock *"), "따라오는 것도 본다");
        installed("old 1.0.0: !win");
        assertEquals("a 1.0.0", plan("a 1.0.0"), "이미 깔린 것끼리는 이번 일이 아니다");
    }

    @Test void 같은_id_라도_출처가_다르면_거절한다() throws Exception {
        String url = "https://github.com/example/tiles";
        installedFrom(url, "example.a 1.0.0");
        String other = "example.a 이(가) 이미 다른 곳에서 받아 설치돼 있어요. 그것을 먼저 제거해 주세요";
        assertEquals(other, refused("example.a 1.1.0"));
        assertEquals("example.a 1.1.0", plan("example.a 1.1.0", FakeExtensionPort.community("https://github.com/Example/Tiles")));
        assertEquals("example.a 1.1.0", plan("example.a 1.1.0", new Origin(Origin.Kind.OFFICIAL, Repository.of(url))), "같은 저장소 그대로 공식 목록에 올랐다 (결정 85)");
        installedFrom("file", "b 1.0.0");
        listed("b 2.0.0");
        assertEquals("b 이(가) 이미 다른 곳에서 받아 설치돼 있어요. 그것을 먼저 제거해 주세요", refused("a 1.0.0: b ^2.0.0"));
    }

    @Test void 확인하지_않은_저장소가_다른_저장소를_끌어오지_못한다() throws Exception {
        Origin mine = FakeExtensionPort.community("https://github.com/example/a"), others = FakeExtensionPort.community("https://github.com/example/b");
        listed("example.b 1.0.0", mine);
        assertEquals("example.b 1.0.0, example.a 1.0.0", plan("example.a 1.0.0: example.b *", mine));
        assertThrows(ShownFailure.class, () -> plan("a 1.0.0: example.b *"), "공식 확장은 공식 목록에서만");
        listed("example.b 1.0.0", others);
        assertThrows(ShownFailure.class, () -> plan("example.a 1.0.0: example.b *", mine));
        listed("ssh 1.0.0: example.b *");
        listed("example.b 1.0.0", mine);
        assertThrows(ShownFailure.class, () -> plan("example.a 1.0.0: ssh *", mine), "공식 확장을 거쳐서도");
    }
}
