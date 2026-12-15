package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.catalog.Catalog;
import io.github.gjaku1031.pocketop.catalog.TestCatalog;
import io.github.gjaku1031.pocketop.extension.Market.Act;
import io.github.gjaku1031.pocketop.extension.Market.Mark;
import io.github.gjaku1031.pocketop.extension.Market.Tab;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 마켓의 칸마다 무엇이 보이고 무엇을 할 수 있나 (규격 5.5, 3.2, 3.4) */
class MarketTest {
    static final String HOME = "https://github.com/example/pocketop", ALICE = "https://github.com/alice/tools", COMMIT = "a".repeat(40), SHA = "b".repeat(64);

    @TempDir Path dir;
    private FakeExtensionPort port;
    private final TestCatalog list = new TestCatalog();
    private boolean busy;
    private List<PhoneRecords.Entry> lost = List.of();
    private int caches;

    @BeforeEach void make() { port = new FakeExtensionPort(dir.resolve("phone").toFile()); }

    private static Map<String, Object> ext(String id, String version) { return FakeExtensionPort.manifest(id, version); }

    private MarketTest official(Map<String, Object> m) throws Exception { list.official(m, HOME, "", COMMIT, SHA); return this; }
    private MarketTest community(Map<String, Object> m) throws Exception { list.community(m, ALICE, "", COMMIT, SHA); return this; }

    private Market market() throws Exception {
        Catalog.View v = list.received(dir.resolve("list" + caches++).toFile());
        assertNull(v.problem);
        return new Market(v, port, lost, busy);
    }

    private static void check(Market.Item i, Mark mark, String why, Act... acts) {
        assertEquals(mark, i.mark);
        assertEquals(why, i.why);
        assertEquals(List.of(acts), i.acts);
    }

    @Test void 칸마다_제_목록을_보이고_깔린_것은_따로_모은다() throws Exception {
        official(ext("ssh", "1.0.0")).community(ext("alice.note", "1.0.0"));
        port.installed(ext("ssh", "1.0.0"), "official");
        Market m = market();
        check(m.find(Tab.OFFICIAL, "ssh"), Mark.INSTALLED, null, Act.REMOVE);
        check(m.find(Tab.COMMUNITY, "alice.note"), Mark.NONE, null, Act.INSTALL);
        assertFalse(m.find(Tab.COMMUNITY, "alice.note").official);
        assertEquals(1, m.items(Tab.INSTALLED).size());
        assertNull(m.find(Tab.INSTALLED, "alice.note"));
    }

    @Test void 만든_것은_내가_만든_것으로_보이고_지울_수_있다() throws Exception {
        port.installed(ext("my.todo", "1.0.0"), "made");
        port.installed(ext("my.file", "1.0.0"), "file");
        port.record(ext("my.file", "1.0.0"), "made", "installed");
        Market m = market();
        Market.Item i = m.find(Tab.INSTALLED, "my.todo");
        assertTrue(i.made);
        assertFalse(i.official);
        check(i, Mark.INSTALLED, null, Act.REMOVE);
        assertEquals("우분투의 Claude 가 만든 확장이에요. Pocketop 이 살펴보지 않았어요", m.detail(i).warning());
        assertTrue(m.detail(i).toString().contains("이 폰의 우분투에서 만들었어요"), m.detail(i).toString());
        assertFalse(m.find(Tab.INSTALLED, "my.file").made, "폰의 장부가 아는 출처만 본다");
    }

    /** 게스트의 기록은 게스트의 프로그램이 고칠 수 있다: 공식 표시는 폰이 아는 출처만 본다 (#160) */
    @Test void 기록만_공식으로_고친_확장은_공식으로_보이지_않는다() throws Exception {
        official(ext("ssh", "1.1.0"));
        port.installed(ext("ssh", "1.0.0"), "file");
        port.record(ext("ssh", "1.0.0"), "official", "installed");
        Market m = market();
        Market.Item i = m.find(Tab.INSTALLED, "ssh");
        assertFalse(i.official);
        check(i, Mark.INSTALLED, null, Act.REMOVE);
        assertTrue(m.detail(i).warning().startsWith("확인 안 됨: 파일로 넣은"), m.detail(i).warning());
        check(m.find(Tab.OFFICIAL, "ssh"), Mark.NONE, "ssh 이(가) 이미 다른 곳에서 받아 설치돼 있어요. 그것을 먼저 제거해 주세요");
    }

    @Test void 폰이_출처를_모르는_확장은_공식으로_보이지_않지만_공식_판으로_올릴_수_있다() throws Exception {
        official(ext("ssh", "1.1.0"));
        port.record(ext("ssh", "1.0.0"), "official", "installed");
        for (boolean followed : new boolean[] {false, true}) {
            if (followed) {
                new PhoneRecords(port.phone()).follow(Records.read(port.guestHome()), false, r -> true, r -> false);
                assertEquals("", new PhoneRecords(port.phone()).read().get("ssh").origin());
            }
            Market m = market();
            for (Tab tab : List.of(Tab.INSTALLED, Tab.OFFICIAL)) {
                Market.Item i = m.find(tab, "ssh");
                assertFalse(i.official);
                check(i, Mark.UPDATE, null, Act.UPDATE, Act.REMOVE);
                assertEquals("확인 안 됨: 어디서 받은 확장인지 Pocketop 이 알 수 없어요", m.detail(i).warning());
            }
        }
    }

    /** 까는 동안과 올리는 동안에도 표시가 흔들리지 않는다 */
    @Test void 하는_중인_공식_확장도_공식으로_보인다() throws Exception {
        official(ext("ssh", "1.0.0"));
        port.installed(ext("ssh", "1.0.0"), "official");
        port.record(ext("ssh", "1.0.0"), "official", "installing");
        busy = true;
        assertTrue(market().find(Tab.INSTALLED, "ssh").official);
    }

    @Test void 앱에_든_게임_스트리밍이_공식_칸의_맨_앞이고_목록의_같은_것은_숨긴다() throws Exception {
        official(ext("ssh", "1.0.0")).official(ext("game-streaming", "9.0.0"));
        Market m = market();
        assertEquals(List.of("game-streaming", "ssh"), m.items(Tab.OFFICIAL).stream().map(i -> i.id).toList());
        check(m.find(Tab.OFFICIAL, "game-streaming"), Mark.NONE, null, Act.INSTALL);
        assertNull(m.find(Tab.INSTALLED, "game-streaming"));
        assertEquals(List.of(), m.detail(m.find(Tab.OFFICIAL, "game-streaming")).groups());
        assertEquals(List.of("제작자: Pocketop", "Pocketop 에 들어 있어요. 받을 것 없이 바로 켜고 꺼요.", "필요한 것: PC 에 Apollo 가 필요해요"),
                m.detail(m.find(Tab.OFFICIAL, "game-streaming")).facts());
        port.carried = true;
        check(market().find(Tab.INSTALLED, "game-streaming"), Mark.INSTALLED, null, Act.REMOVE);
    }

    @Test void 게임_스트리밍을_쓰는_확장이_있으면_지우지_못하고_누가_쓰는지_보인다() throws Exception {
        Map<String, Object> couch = Examples.set(ext("couch", "1.0.0"), "/settings", Examples.array(Examples.object("id", "x", "type", "builtin", "builtin", "game-streaming")));
        port.installed(couch, "official");
        port.carried = true;
        Market.Item i = market().find(Tab.INSTALLED, "game-streaming");
        assertEquals(List.of(), i.acts);
        assertTrue(i.why.contains("couch"), i.why);
    }

    private static PhoneRecords.Entry lost(String id, String origin) { return new PhoneRecords.Entry(id, "1.0.0", origin, SHA, false, "base", false, true); }

    /** 우분투를 다시 깐 뒤 거절했거나 못 깐 것 (규격 5.4·5.5) */
    @Test void 다시_깔지_못한_것은_기록이_없어도_고장으로_보이고_다시_깔거나_지운다() throws Exception {
        official(ext("ssh", "1.2.0"));
        lost = List.of(lost("alice.note", ALICE), lost("ssh", "official"));
        Market m = market();
        check(m.find(Tab.OFFICIAL, "ssh"), Mark.BROKEN, "우분투가 바뀐 뒤 다시 설치되지 않았어요", Act.AGAIN, Act.REMOVE);
        check(m.find(Tab.INSTALLED, "ssh"), Mark.BROKEN, "우분투가 바뀐 뒤 다시 설치되지 않았어요", Act.AGAIN, Act.REMOVE);
        check(m.find(Tab.INSTALLED, "alice.note"), Mark.BROKEN, "우분투가 바뀐 뒤 다시 설치되지 않았어요", Act.REMOVE);
        assertFalse(m.find(Tab.INSTALLED, "alice.note").official);
        assertNotNull(m.detail(m.find(Tab.INSTALLED, "alice.note")).warning(), "확인 안 됨 은 그대로 말한다");
        assertEquals(List.of(), m.updates());
    }

    @Test void 우분투와_함께_없어져_물음을_기다리는_것은_설치됨이_아니다() throws Exception {
        official(ext("office", "1.1.0")).official(ext("ssh", "1.0.0"));
        port.installed(Examples.set(ext("office", "1.0.0"), "/needs/ubuntu", "desktop"), "official");
        port.installed(ext("ssh", "1.0.0"), "official");
        port.freshUbuntu(true);
        port.phone.ubuntu = Fit.Ubuntu.BASE;
        Market m = market();
        check(m.find(Tab.OFFICIAL, "office"), Mark.RESTING, "우분투가 바뀌어서 지금은 없어요. 데스크탑을 설치하면 다시 설치할지 물어요", Act.REMOVE);
        check(m.find(Tab.INSTALLED, "ssh"), Mark.RESTING, "우분투가 바뀌어서 지금은 없어요. 다시 설치할지 물을 때 허용하면 돌아와요", Act.REMOVE);
        assertEquals(List.of(), m.updates());

        // 장부에 옮긴 뒤(엔진이 새 우분투를 정리했다)에도 같다
        new PhoneRecords(port.phone()).follow(Records.read(port.guestHome()), true, r -> false, r -> true);
        Path settled = port.guestRoot().toPath().resolve("var/lib/pocketop/ext-engine");
        Files.createDirectories(settled.getParent());
        Files.createFile(settled);
        assertEquals(Mark.RESTING, market().find(Tab.INSTALLED, "office").mark);

        // 데스크탑을 깔면 까닭이 바뀌고, 다시 깔리면 설치됨이다
        port.phone.ubuntu = Fit.Ubuntu.DESKTOP;
        assertEquals("우분투가 바뀌어서 지금은 없어요. 다시 설치할지 물을 때 허용하면 돌아와요", market().find(Tab.INSTALLED, "office").why);
        port.installed(ext("ssh", "1.0.0"), "official");
        check(market().find(Tab.INSTALLED, "ssh"), Mark.INSTALLED, null, Act.REMOVE);
    }

    @Test void 홈에_기록이_남은_것도_다시_깔지_못했으면_고장이다() throws Exception {
        official(ext("ssh", "1.0.0"));
        port.installed(ext("ssh", "1.0.0"), "official");
        lost = List.of(lost("ssh", "official"));
        Market m = market();
        assertEquals(1, m.items(Tab.INSTALLED).size());
        assertEquals(Mark.BROKEN, m.find(Tab.INSTALLED, "ssh").mark);
    }

    private static Map<String, Object> hello(String version) {
        Map<String, Object> m = ext("alice.hello", version);
        m.put("name", Examples.object("en", "Hello", "ko", "안녕"));
        return m;
    }

    /** 깔 때 폰에 남기는 묶음 ({@link PhoneRecords#keep}) */
    private void kept(Map<String, Object> m) throws Exception {
        Path from = java.nio.file.Files.createDirectories(dir.resolve("from"));
        java.nio.file.Files.writeString(from.resolve("extension.json"), new org.json.JSONObject(m).toString());
        new PhoneRecords(port.phone()).keep(SHA, from.toFile());
    }

    @Test void 고장_난_것도_폰에_남긴_묶음의_이름으로_보인다() throws Exception {
        kept(hello("1.0.0"));
        lost = List.of(lost("alice.hello", "file"));
        Market m = market();
        assertEquals("⁨안녕⁩", m.find(Tab.INSTALLED, "alice.hello").name);
        assertEquals("⁨안녕⁩", m.name("alice.hello"), "지울지 묻는 글도");
        check(m.find(Tab.INSTALLED, "alice.hello"), Mark.BROKEN, "우분투가 바뀐 뒤 다시 설치되지 않았어요", Act.AGAIN, Act.REMOVE);
    }

    @Test void 폰에_남긴_묶음이_이_폰에_안_맞으면_다시_깔기를_권하지_않는다() throws Exception {
        Map<String, Object> m = hello("1.0.0");
        m.put("minAppVersion", "99.0.0");
        kept(m);
        lost = List.of(lost("alice.hello", "file"));
        check(market().find(Tab.INSTALLED, "alice.hello"), Mark.BROKEN, "우분투가 바뀐 뒤 다시 설치되지 않았어요", Act.REMOVE);
    }

    @Test void 고장_난_것의_묶음이_없으면_목록의_이름이고_그것도_없으면_id_다() throws Exception {
        lost = List.of(lost("alice.hello", ALICE));
        assertEquals("alice.hello", market().find(Tab.INSTALLED, "alice.hello").name);
        community(hello("1.0.0"));
        assertEquals("⁨안녕⁩", market().find(Tab.INSTALLED, "alice.hello").name);
        lost = List.of(lost("alice.hello", "file"));
        assertEquals("alice.hello", market().find(Tab.INSTALLED, "alice.hello").name, "다른 곳에서 받은 같은 id 의 이름은 쓰지 않는다");
    }

    /** 홈은 남고 우분투만 새로 깔렸거나, 설치 폴더가 망가졌다 */
    @Test void 기록은_있는데_설치_폴더를_읽지_못해도_이름이_보인다() throws Exception {
        community(hello("1.0.0"));
        port.installed(hello("1.0.0"), ALICE);
        Path manifest = port.guestRoot().toPath().resolve("opt/pocketop/ext/alice.hello/1.0.0/extension.json");
        java.nio.file.Files.writeString(manifest, "{");
        assertEquals("⁨안녕⁩", market().find(Tab.INSTALLED, "alice.hello").name);
        java.nio.file.Files.delete(manifest);
        lost = List.of(lost("alice.hello", ALICE));
        Market.Item i = market().find(Tab.INSTALLED, "alice.hello");
        assertEquals("⁨안녕⁩", i.name);
        assertEquals(Mark.BROKEN, i.mark);
    }

    @Test void 높은_판이_오르면_업데이트고_낮은_판은_아니다() throws Exception {
        official(ext("ssh", "1.10.0")).official(ext("old", "1.0.0")).community(ext("alice.note", "2.0.0"));
        port.installed(ext("ssh", "1.9.0"), "official");
        port.installed(ext("old", "1.1.0"), "official");
        port.installed(ext("alice.note", "1.0.0"), ALICE);
        Market m = market();
        check(m.find(Tab.INSTALLED, "ssh"), Mark.UPDATE, null, Act.UPDATE, Act.REMOVE);
        check(m.find(Tab.OFFICIAL, "ssh"), Mark.UPDATE, null, Act.UPDATE, Act.REMOVE);
        check(m.find(Tab.INSTALLED, "old"), Mark.INSTALLED, null, Act.REMOVE);
        assertEquals(List.of("alice.note", "ssh"), m.updates().stream().map(i -> i.id).toList());
        assertEquals("판: 1.9.0 설치됨, 새 판 1.10.0", m.detail(m.find(Tab.INSTALLED, "ssh")).facts().get(1));
    }

    @Test void 다른_저장소의_같은_id_는_잇지_않는다() throws Exception {
        official(ext("ssh", "2.0.0")).community(ext("alice.note", "2.0.0"));
        port.installed(ext("ssh", "1.0.0"), "file");
        port.installed(ext("alice.note", "1.0.0"), "https://github.com/alice/other");
        Market m = market();
        String why = " 이(가) 이미 다른 곳에서 받아 설치돼 있어요. 그것을 먼저 제거해 주세요";
        check(m.find(Tab.OFFICIAL, "ssh"), Mark.NONE, "ssh" + why);
        check(m.find(Tab.COMMUNITY, "alice.note"), Mark.NONE, "alice.note" + why);
        check(m.find(Tab.INSTALLED, "ssh"), Mark.INSTALLED, null, Act.REMOVE);
        assertTrue(m.detail(m.find(Tab.INSTALLED, "ssh")).warning().contains("파일로 넣은"));
        assertTrue(m.detail(m.find(Tab.INSTALLED, "alice.note")).warning().contains("alice"));
        assertEquals(List.of(), m.updates());
    }

    /** 공식에서 깐 것의 기록에는 저장소가 없다 */
    @Test void 내려간_확장은_까닭을_보이고_제거만_된다() throws Exception {
        list.removed("spy", HOME, "It sent keys away.").removed("again", "https://github.com/bob/old", "Old one.");
        official(ext("again", "2.0.0"));
        port.installed(ext("spy", "1.0.0"), "official");
        port.installed(ext("again", "1.0.0"), "official");
        Market m = market();
        check(m.find(Tab.INSTALLED, "spy"), Mark.GONE, "⁨It sent keys away.⁩", Act.REMOVE);
        assertTrue(m.detail(m.find(Tab.INSTALLED, "spy")).warning().contains("It sent keys away."));
        assertEquals(List.of("spy"), m.gone().stream().map(i -> i.id).toList());
        check(m.find(Tab.INSTALLED, "again"), Mark.UPDATE, null, Act.UPDATE, Act.REMOVE);   // 같은 id 로 다시 올라온 것이 앞선다
    }

    /** 우분투와 함께 기록까지 없어졌어도 (#167 리뷰): 묶음이 폰에 남아 있다고 내린 것을 다시 깔게 하지 않는다 */
    @Test void 내려간_확장은_우분투와_함께_없어졌어도_다시_깔기를_권하지_않는다() throws Exception {
        list.removed("alice.hello", ALICE, "It sent keys away.");
        kept(hello("1.0.0"));
        for (String origin : List.of(ALICE, "official")) {
            lost = List.of(lost("alice.hello", origin));
            Market m = market();
            check(m.find(Tab.INSTALLED, "alice.hello"), Mark.GONE, "⁨It sent keys away.⁩", Act.REMOVE);
            assertEquals("⁨안녕⁩", m.find(Tab.INSTALLED, "alice.hello").name);
            assertTrue(m.detail(m.find(Tab.INSTALLED, "alice.hello")).warning().contains("It sent keys away."));
            assertEquals(1, m.gone().size());
        }
    }

    @Test void 이_폰에_안_맞으면_까닭을_보이고_깔지_못한다() throws Exception {
        Map<String, Object> desktop = ext("wall", "1.0.0");
        desktop.put("needs", Examples.object("ubuntu", "desktop"));
        official(desktop).official(Examples.set(ext("next", "1.0.0"), "/minAppVersion", "9.0.0")).official(Examples.set(ext("odd", "1.0.0"), "/license", 3L));
        port.phone.ubuntu = Fit.Ubuntu.BASE;
        Market m = market();
        check(m.find(Tab.OFFICIAL, "wall"), Mark.NONE, "데스크탑이 필요해요");
        check(m.find(Tab.OFFICIAL, "next"), Mark.NONE, "Pocketop 을 업데이트해야 해요 (9.0.0 이상)");
        assertEquals("⁨next⁩", m.find(Tab.OFFICIAL, "next").name);
        check(m.find(Tab.OFFICIAL, "odd"), Mark.NONE, "확장에 오류가 있어요");
        assertNotNull(m.detail(m.find(Tab.OFFICIAL, "odd")));
    }

    /** 규격 7장: 업데이트만 미루고 지금 판은 계속 돈다 */
    @Test void 새_판이_안_맞으면_업데이트로_세지_않는다() throws Exception {
        official(Examples.set(ext("ssh", "2.0.0"), "/minAppVersion", "9.0.0"));
        port.installed(ext("ssh", "1.0.0"), "official");
        check(market().find(Tab.INSTALLED, "ssh"), Mark.INSTALLED, "새 판은 아직 설치할 수 없어요: Pocketop 을 업데이트해야 해요 (9.0.0 이상)", Act.REMOVE);
    }

    @Test void 조건이_사라지면_쉬는_중이다() throws Exception {
        Map<String, Object> desktop = ext("wall", "1.0.0");
        desktop.put("needs", Examples.object("ubuntu", "desktop"));
        port.installed(desktop, "official");
        port.phone.ubuntu = Fit.Ubuntu.BASE;
        check(market().find(Tab.INSTALLED, "wall"), Mark.RESTING, "데스크탑이 필요해요", Act.REMOVE);
    }

    @Test void 고장은_깔려_있는_그_묶음이_목록에_있을_때만_다시_깐다() throws Exception {
        Map<String, Object> ssh = ext("ssh", "1.0.0"), note = ext("note", "1.0.0"), top = ext("top", "1.0.0");
        list.official(ssh, HOME, "", COMMIT, FakeExtensionPort.digest(FakeExtensionPort.archive(ssh)));
        official(note).official(ext("top", "1.1.0"));
        for (Map<String, Object> m : List.of(ssh, note, top)) port.installed(m, "official");
        port.broken = Set.of("ssh", "note", "top");
        Market m = market();
        String why = "이 확장의 프로그램이 거듭 꺼져서 멈췄어요";
        check(m.find(Tab.INSTALLED, "ssh"), Mark.BROKEN, why, Act.AGAIN, Act.REMOVE);
        check(m.find(Tab.INSTALLED, "note"), Mark.BROKEN, why, Act.REMOVE);   // 판 번호는 같은데 내용이 다르다
        check(m.find(Tab.INSTALLED, "top"), Mark.BROKEN, why, Act.UPDATE, Act.REMOVE);
    }

    @Test void 하다_만_것은_일이_돌지_않을_때만_고장이다() throws Exception {
        official(ext("ssh", "2.0.0"));
        port.record(ext("ssh", "1.0.0"), "official", "updating");
        check(market().find(Tab.INSTALLED, "ssh"), Mark.BROKEN, "하다 만 일이 남아 있어요. 다음에 Pocketop 을 켤 때 정리해요", Act.REMOVE);
        busy = true;
        assertEquals(Mark.UPDATE, market().find(Tab.INSTALLED, "ssh").mark);
    }

    @Test void 함께_쓸_수_없는_것이_하나면_지우고_깔_수_있다() throws Exception {
        Map<String, Object> mac = ext("starter-mac", "1.0.0"), windows = ext("starter-windows", "1.0.0"), bar = ext("bar", "1.0.0");
        mac.put("conflicts", Examples.array("starter-windows"));
        bar.put("conflicts", Examples.array("starter-mac"));
        official(mac).official(windows);
        port.installed(windows, "official");
        check(market().find(Tab.OFFICIAL, "starter-mac"), Mark.NONE, "⁨starter-windows⁩ 와(과) 함께 쓸 수 없어요", Act.SWAP);
        port.installed(bar, "official");   // 저쪽이 적었어도 걸린다
        check(market().find(Tab.OFFICIAL, "starter-mac"), Mark.NONE, "⁨bar⁩, ⁨starter-windows⁩ 와(과) 함께 쓸 수 없어요");
    }

    @Test void 권하는_의존은_깔_수_있는_것만_고르게_한다() throws Exception {
        Map<String, Object> mac = ext("starter", "1.0.0");
        mac.put("depends", Examples.array(Examples.object("id", "chips", "version", "^1.0.0"), Examples.object("id", "dock", "version", "*", "optional", true),
                Examples.object("id", "have", "version", "*", "optional", true), Examples.object("id", "nowhere", "version", "*", "optional", true)));
        official(mac).official(ext("chips", "1.0.0")).official(ext("dock", "1.0.0")).official(ext("have", "1.0.0"));
        port.installed(ext("have", "1.0.0"), "official");
        Market m = market();
        Market.Detail d = m.detail(m.find(Tab.OFFICIAL, "starter"));
        assertEquals(List.of(new Market.Choice("dock", "⁨dock⁩")), d.choices());
        assertTrue(d.facts().contains("함께 있어야 하는 확장: ⁨chips⁩"), d.facts().toString());
    }

    @Test void 터미널의_MCP_를_청하는_목록_밖_확장은_받기_전에_까닭을_보인다() throws Exception {
        Object mcp = Examples.object("mcp", "terminal");
        Map<String, Object> term = ext("term", "1.0.0"), note = ext("alice.note", "1.0.0");
        term.put("permissions", mcp);
        note.put("permissions", mcp);
        Market m = official(term).community(note).market();
        check(m.find(Tab.OFFICIAL, "term"), Mark.NONE, null, Act.INSTALL);
        check(m.find(Tab.COMMUNITY, "alice.note"), Mark.NONE, "공식 확장만 받을 수 있는 권한을 요구해요: 터미널에서 Pocketop 기능 쓰기나 모니터 검색창");
    }

    /** 우분투 없는 폰에서 테마(none)가 권하는 스타터(desktop)를 고른 채로 두면 테마까지 거절된다 */
    @Test void 이_폰에_안_맞거나_충돌하는_것은_함께_깔기를_권하지_않는다() throws Exception {
        Map<String, Object> look = ext("look", "1.0.0"), mac = ext("starter-mac", "1.0.0"), windows = ext("starter-windows", "1.0.0");
        look.put("needs", Examples.object("ubuntu", "none"));
        look.put("depends", Examples.array(Examples.object("id", "starter-mac", "version", "*", "optional", true)));
        mac.put("needs", Examples.object("ubuntu", "desktop"));
        mac.put("conflicts", Examples.array("starter-windows"));
        official(look).official(mac).official(windows);
        port.phone.ubuntu = Fit.Ubuntu.DESKTOP;
        assertEquals(1, choices("look").size());
        port.phone.ubuntu = Fit.Ubuntu.NONE;
        assertEquals(List.of(), choices("look"));
        port.phone.ubuntu = Fit.Ubuntu.DESKTOP;
        port.installed(windows, "official");
        assertEquals(List.of(), choices("look"));
    }

    private static Map<String, Object> pack(String id, String... parts) {
        Map<String, Object> m = ext(id, "1.0.0");
        m.put("depends", java.util.Arrays.stream(parts).map(p -> (Object) Examples.object("id", p, "version", "^1.0.0", "optional", true)).toList());
        return m;
    }

    private static List<String> ids(List<Market.Item> items) { return items.stream().map(i -> i.id).toList(); }

    @Test void 다른_확장에_든_것은_줄로_보이지_않고_그_확장의_상세에_있다() throws Exception {
        official(pack("pack", "ssh", "chips")).official(ext("ssh", "1.0.0"));
        list.partOf("pack");
        official(ext("chips", "1.0.0"));
        list.partOf("pack");
        official(ext("office", "1.0.0"));
        port.installed(ext("ssh", "1.0.0"), "official");
        Market m = market();
        assertEquals(List.of("game-streaming", "pack", "office"), ids(m.rows(Tab.OFFICIAL)));
        assertEquals(List.of("ssh"), ids(m.rows(Tab.INSTALLED)), "깔린 것은 그대로 보인다");
        Market.Detail d = m.detail(m.find(Tab.OFFICIAL, "pack"));
        assertEquals(List.of("ssh", "chips"), ids(d.parts()));
        assertEquals(List.of("chips"), d.choices().stream().map(Market.Choice::id).toList(), "이미 깐 것은 다시 고르지 않는다");
        assertNull(d.whole());
        for (Tab tab : List.of(Tab.OFFICIAL, Tab.INSTALLED)) assertEquals("pack", m.detail(m.find(tab, "ssh")).whole().id);
        check(m.find(Tab.OFFICIAL, "chips"), Mark.NONE, null, Act.INSTALL);   // 그것 하나만 깔 수도 있다
        assertNull(m.detail(m.find(Tab.OFFICIAL, "office")).whole());
    }

    /** 품는다는 확장이 없거나, 기대지 않거나, 읽지 못하거나, 저도 든 것이면 어디서도 못 찾게 되므로 제 줄로 보인다 */
    @Test void 품는_확장에서_찾을_수_없는_것은_제_줄로_보인다() throws Exception {
        Map<String, Object> newer = pack("newer", "b");
        newer.put("minAppVersion", "99.0.0");
        official(ext("a", "1.0.0"));
        list.partOf("nowhere");
        official(ext("b", "1.0.0"));
        list.partOf("newer");
        official(newer).official(pack("other", "a")).official(ext("c", "1.0.0"));
        list.partOf("other");
        official(pack("loop", "loop-two"));
        list.partOf("loop-two");
        official(pack("loop-two", "loop"));
        list.partOf("loop");
        assertEquals(List.of("game-streaming", "a", "b", "newer", "other", "c", "loop", "loop-two"), ids(market().rows(Tab.OFFICIAL)));
    }

    // ================= 부품 (#189) =================
    /** 이것들이 꼭 있어야 하는 확장 */
    private static Map<String, Object> user(String id, String version, String range, String... needs) {
        Map<String, Object> m = ext(id, version);
        m.put("depends", java.util.Arrays.stream(needs).map(p -> (Object) Examples.object("id", p, "version", range)).toList());
        return m;
    }

    private MarketTest component(Map<String, Object> m) throws Exception { official(m); list.component(); return this; }

    @Test void 부품은_어느_칸에도_줄이_없다() throws Exception {
        component(ext("wine", "1.0.0")).official(user("talk", "1.0.0", "^1.0.0", "wine")).official(ext("office", "1.0.0"));
        assertEquals(List.of("game-streaming", "talk", "office"), ids(market().rows(Tab.OFFICIAL)));
        port.installed(ext("wine", "1.0.0"), "official");
        port.installed(user("talk", "1.0.0", "^1.0.0", "wine"), "official");
        Market m = market();
        assertEquals(List.of("game-streaming", "talk", "office"), ids(m.rows(Tab.OFFICIAL)));
        assertEquals(List.of("talk"), ids(m.rows(Tab.INSTALLED)));
        check(m.find(Tab.INSTALLED, "talk"), Mark.INSTALLED, null, Act.REMOVE);
        assertEquals(List.of(), m.updates());
        Market.Detail d = m.detail(m.find(Tab.INSTALLED, "talk"));
        assertEquals(List.of("wine 1.0.0"), d.components().stream().map(c -> c.item().id + " " + c.item().version()).toList(), "판과 설명과 권한은 쓰는 확장의 상세에 있다");
        assertEquals(List.of(), m.detail(m.find(Tab.OFFICIAL, "office")).components());
    }

    /** 부품이 다른 부품을 쓰면 그 위의 확장까지 본다. 꼭 있어야 하는 확장이라도 부품이라 적지 않은 것은 줄로 보인다 */
    @Test void 부품의_부품도_숨고_부품이_아닌_의존은_보인다() throws Exception {
        component(ext("box", "1.0.0")).component(user("wine", "1.0.0", "^1.0.0", "box")).official(user("mac", "1.0.0", "^1.0.0", "wine", "chips")).official(ext("chips", "1.0.0"));
        for (Map<String, Object> m : List.of(ext("box", "1.0.0"), user("wine", "1.0.0", "^1.0.0", "box"), user("mac", "1.0.0", "^1.0.0", "wine", "chips"), ext("chips", "1.0.0"))) port.installed(m, "official");
        Market m = market();
        assertEquals(List.of("game-streaming", "mac", "chips"), ids(m.rows(Tab.OFFICIAL)));
        assertEquals(List.of("chips", "mac"), ids(m.rows(Tab.INSTALLED)));
    }

    @Test void 부품의_새_판은_쓰는_확장의_업데이트다() throws Exception {
        component(ext("wine", "1.1.0")).official(user("talk", "1.0.0", "^1.0.0", "wine"));
        port.installed(ext("wine", "1.0.0"), "official");
        port.installed(user("talk", "1.0.0", "^1.0.0", "wine"), "official");
        Market m = market();
        assertEquals(List.of("talk"), ids(m.rows(Tab.INSTALLED)));
        for (Tab tab : List.of(Tab.OFFICIAL, Tab.INSTALLED)) check(m.find(tab, "talk"), Mark.UPDATE, null, Act.UPDATE, Act.REMOVE);
        assertEquals(List.of("talk"), ids(m.updates()), "부품과 겹쳐 세지 않는다");
    }

    /** 누르면 늘 거절될 업데이트를 보이지 않는다 */
    @Test void 쓰는_확장의_범위를_벗어난_부품의_새_판은_보이지_않는다() throws Exception {
        component(ext("wine", "2.0.0")).official(user("talk", "1.0.0", "^1.0.0", "wine"));
        port.installed(ext("wine", "1.0.0"), "official");
        port.installed(user("talk", "1.0.0", "^1.0.0", "wine"), "official");
        Market m = market();
        assertEquals(List.of("talk"), ids(m.rows(Tab.INSTALLED)));
        check(m.find(Tab.INSTALLED, "talk"), Mark.INSTALLED, null, Act.REMOVE);
        assertEquals(List.of(), m.updates());
    }

    @Test void 홀로_남은_부품은_설치됨에_보인다() throws Exception {
        component(ext("wine", "1.1.0")).official(user("talk", "1.0.0", "^1.0.0", "wine"));
        port.installed(ext("wine", "1.0.0"), "official");
        Market m = market();
        assertEquals(List.of("game-streaming", "talk"), ids(m.rows(Tab.OFFICIAL)));
        assertEquals(List.of("wine"), ids(m.rows(Tab.INSTALLED)));
        assertEquals(List.of("wine"), ids(m.updates()));
        check(m.find(Tab.INSTALLED, "wine"), Mark.UPDATE, null, Act.UPDATE, Act.REMOVE);
    }

    @Test void 고장난_부품은_쓰는_확장이_있어도_설치됨에_보인다() throws Exception {
        component(ext("wine", "1.0.0")).official(user("talk", "1.0.0", "^1.0.0", "wine"));
        port.installed(ext("wine", "1.0.0"), "official");
        port.installed(user("talk", "1.0.0", "^1.0.0", "wine"), "official");
        port.broken = Set.of("wine");
        assertEquals(List.of("talk", "wine"), ids(market().rows(Tab.INSTALLED)));
        port.broken = Set.of();
        lost = List.of(lost("wine", "official"));   // 우분투를 다시 깐 뒤 못 깐 것
        Market m = market();
        assertEquals(List.of("talk", "wine"), ids(m.rows(Tab.INSTALLED)));
        assertEquals(Mark.BROKEN, m.find(Tab.INSTALLED, "wine").mark);
    }

    /** 쓰는 확장이 고장이면 그 줄의 단추는 다시 설치라, 부품의 업데이트는 제 줄에 있어야 한다 */
    @Test void 쓰는_확장이_고장이면_부품의_업데이트를_제_줄로_보인다() throws Exception {
        component(ext("wine", "1.1.0")).official(user("talk", "1.0.0", "^1.0.0", "wine"));
        port.installed(ext("wine", "1.0.0"), "official");
        port.installed(user("talk", "1.0.0", "^1.0.0", "wine"), "official");
        port.broken = Set.of("talk");
        Market m = market();
        assertEquals(List.of("talk", "wine"), ids(m.rows(Tab.INSTALLED)));
        assertEquals(List.of("wine"), ids(m.updates()));
    }

    @Test void 공식_목록에서_온_것이_아닌_같은_id_는_부품으로_숨기지_않는다() throws Exception {
        component(ext("wine", "1.0.0")).official(user("talk", "1.0.0", "^1.0.0", "wine"));
        port.installed(ext("wine", "1.0.0"), "file");
        port.installed(user("talk", "1.0.0", "^1.0.0", "wine"), "official");
        assertEquals(List.of("talk", "wine"), ids(market().rows(Tab.INSTALLED)));
    }

    /** 만든 것(#185)은 공식 목록의 부품을 쓰거나, 묶음에 든 것과 이름이 닮아도 제 줄이 있다 */
    @Test void 만든_것은_부품이나_든_것과_섞여_숨지_않는다() throws Exception {
        component(ext("wine", "1.1.0")).official(user("pack", "1.0.0", "^1.0.0", "ssh")).official(ext("ssh", "1.0.0"));
        list.partOf("pack");
        port.installed(ext("wine", "1.0.0"), "official");
        port.installed(user("my.talk", "1.0.0", "^1.0.0", "wine"), "made");
        port.installed(ext("my.wine", "1.0.0"), "made");
        port.installed(ext("my.ssh", "1.0.0"), "made");
        Market m = market();
        assertEquals(List.of("game-streaming", "wine", "pack"), ids(m.rows(Tab.OFFICIAL)), "목록에 wine 을 쓰는 확장이 없다");
        assertEquals(List.of("my.ssh", "my.talk", "my.wine"), ids(m.rows(Tab.INSTALLED)));
        Market.Item talk = m.find(Tab.INSTALLED, "my.talk");
        assertTrue(talk.made, "부품의 업데이트를 얹은 줄도 만든 것이다");
        assertFalse(talk.rises(), "올라가는 것은 부품뿐이다");
        check(talk, Mark.UPDATE, null, Act.UPDATE, Act.REMOVE);
        for (String id : List.of("my.ssh", "my.wine")) check(m.find(Tab.INSTALLED, id), Mark.INSTALLED, null, Act.REMOVE);
    }

    private List<Market.Choice> choices(String id) throws Exception {
        Market m = market();
        return m.detail(m.find(Tab.OFFICIAL, id)).choices();
    }

    @Test void 제작자가_쓴_글은_다른_글의_차례를_바꾸지_못한다() throws Exception {
        Map<String, Object> m = ext("alice.note", "1.0.0");
        m.put("summary", Examples.object("en", "x‮kcehc"));
        m.put("description", Examples.object("en", "first‮\nsecond​"));
        community(m);
        Market market = market();
        Market.Item i = market.find(Tab.COMMUNITY, "alice.note");
        assertEquals("⁨xkcehc⁩", i.summary);
        assertEquals("⁨first⁩\n⁨second⁩", market.detail(i).description());
        assertTrue(market.detail(i).warning().startsWith("확인 안 됨"));
    }

    @Test void 앱에_든_기능은_목록에_한_줄만_보이고_판과_설명은_상세에_있다() throws Exception {
        port.carried = true;
        Market m = market();
        Market.Item i = m.find(Tab.INSTALLED, "game-streaming");
        assertEquals("PC 화면을 모니터로", i.summary);
        Market.Detail d = m.detail(i);
        assertTrue(d.description().contains("Moonlight"), "바탕으로 한 것의 이름은 상세에 남는다 (결정 74)");
        assertTrue(d.facts().contains("판: " + i.installed + " (설치됨)"), d.facts().toString());
    }

    @Test void 예제_확장의_상세에는_확인창과_같은_줄이_보인다() throws Exception {
        Map<String, Object> ssh = Examples.one("ssh");
        official(ssh);
        Market m = market();
        Market.Detail d = m.detail(m.find(Tab.OFFICIAL, "ssh"));
        assertEquals(Consent.groups(Examples.manifest(ssh), true, true), d.groups());
        assertNull(d.warning());
        assertFalse(d.groups().isEmpty());
    }

    @Test void 파일에서_깐_확장의_상세는_개발자_옵션이_켜진_동안_MCP_를_쓴다고_보인다() throws Exception {
        Map<String, Object> note = ext("alice.note", "1.0.0");
        note.put("permissions", Examples.object("mcp", "terminal"));
        port.installed(note, "file");
        Market m = market();
        assertEquals(List.of("개발자 옵션이 켜져 있는 동안 이 터미널에서 연 프로그램은 Pocketop 기능(알림, 설정 등)을 쓸 수 있어요"),
                m.detail(m.find(Tab.INSTALLED, "alice.note")).groups().get(0).lines());
    }

    @Test void 파일에서_깐_확장의_상세에_검색창이_켜지는지_앱의_종류대로_보인다() throws Exception {
        Map<String, Object> box = ext("alice.box", "1.0.0");
        box.put("settings", Examples.searchBox().get("settings"));
        port.phone.builtins = AppFeatures.Feature.ids();
        port.installed(box, "file");
        for (boolean debug : new boolean[] {false, true}) {
            port.phone.debug = debug;
            Market m = market();
            assertEquals(debug ? "모니터에 검색창을 띄워요. 떠 있는 동안 누른 키는 검색창이 받아요" : "요청했지만 공식 확장만 쓸 수 있어요. 이 확장으로는 모니터 검색창과 클립보드 기록이 켜지지 않아요",
                    m.detail(m.find(Tab.INSTALLED, "alice.box")).groups().stream().filter(g -> g.title().equals("모니터 검색창")).findFirst().orElseThrow().lines().get(0));
        }
    }
}
