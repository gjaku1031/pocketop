package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.catalog.Catalog;
import io.github.gjaku1031.pocketop.catalog.Repository;
import io.github.gjaku1031.pocketop.catalog.TestCatalog;
import io.github.gjaku1031.pocketop.extension.Market.Act;
import io.github.gjaku1031.pocketop.extension.Market.Tab;
import io.github.gjaku1031.pocketop.guest.TarBuilder;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.TestNotices;
import io.github.gjaku1031.pocketop.notice.UnlockSkip;
import io.github.gjaku1031.pocketop.text.TestTexts;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

/** 마켓에서 시킨 일의 차례와 그동안 보이는 것 */
@Timeout(30)
class MarketDeskTest {
    private static final String HOME = "https://github.com/example/";

    @TempDir Path dir;
    private final Notices notices = TestNotices.make();
    private final TestCatalog list = new TestCatalog();
    /** 저장소 이름 → 묶음 */
    private final Map<String, Offer.Archive> repositories = new HashMap<>();
    private final ExecutorService look = Executors.newSingleThreadExecutor(), work = Executors.newSingleThreadExecutor();
    private final AtomicLong now = new AtomicLong(1_000_000_000_000L);
    /** 지나간 단계 */
    private final Set<Extensions.Stage> stages = Collections.synchronizedSet(new LinkedHashSet<>());
    private FakeExtensionPort port;
    /** 게임 스트리밍을 쓰는 다른 확장의 이름 */
    private List<String> streaming = List.of();
    private Catalog catalog;
    private MarketDesk desk;

    private MarketDesk open() throws Exception {
        port = new FakeExtensionPort(dir.resolve("phone").toFile());
        catalog = list.catalog(dir.resolve("lists").toFile(), List.of(list.key()), r -> repositories.get(r.name).open(), now::get);
        port.catalog = catalog;
        desk = new MarketDesk(() -> catalog, new Extensions(port, notices), features(), look, work, Runnable::run, now::get);
        desk.watch(() -> { MarketDesk.Job j = desk.state().job(); if (j != null && j.stage() != null) stages.add(j.stage()); });
        return desk;
    }

    /** 앱 설정의 스위치 대신 가짜 폰의 값을 켜고 끈다 */
    private AppFeatures features() {
        return new AppFeatures(new AppFeatures.Port() {
            @Override public boolean switched(AppFeatures.Feature f) { return port.carried; }
            @Override public void turn(AppFeatures.Feature f, boolean on) { port.carried = on; }
            @Override public List<String> users(AppFeatures.Feature f) { return streaming; }
            @Override public void erase(AppFeatures.Feature f) { port.erase(f); }
        });
    }

    /** 뒤에서 돌던 일이 정말 끝날 때까지: 아직 쓰고 있으면 JUnit 이 임시 폴더를 지우지 못한다 */
    @AfterEach void stop() throws InterruptedException {
        for (ExecutorService e : List.of(look, work)) {
            e.shutdownNow();
            assertTrue(e.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    private void official(Map<String, Object> m) throws Exception {
        Offer.Archive a = FakeExtensionPort.archive(m);
        repositories.put((String) m.get("id"), a);
        list.official(m, HOME + m.get("id"), "", "a".repeat(40), FakeExtensionPort.digest(a));
    }

    private static Map<String, Object> ext(String id, String version) { return FakeExtensionPort.manifest(id, version); }

    private static void until(BooleanSupplier b) throws InterruptedException { while (!b.getAsBoolean()) Thread.sleep(2); }

    /** 목록을 받아 다 견주었다 */
    private Market shown() throws Exception {
        desk.opened();
        until(() -> desk.state().market() != null && !desk.state().refreshing());
        return desk.state().market();
    }

    private List<Extensions.Result> done() throws Exception {
        until(() -> !desk.state().busy());
        return desk.state().results();
    }

    private void allow() throws InterruptedException {
        UnlockSkip skip = new UnlockSkip(true);
        skip.set(true);
        assertEquals(Notices.Allow.DONE, notices.allow(TestNotices.first(notices).id(), TestNotices.locked(skip)));
    }

    private Market.Item item(Market m, Tab tab, String id) { return m.find(tab, id); }

    @Test void 고르면_묻고_깔고_깔린_것으로_보인다() throws Exception {
        official(ext("ssh", "1.0.0"));
        open();
        Market m = shown();
        // 엔진이 깔았을 때처럼 기록을 남긴다
        Map<String, Object> ssh = ext("ssh", "1.0.0");
        desk.install(item(m, Tab.OFFICIAL, "ssh"), Set.of());
        until(() -> desk.state().job() != null && desk.state().job().stage() == Extensions.Stage.ASKING);
        assertEquals(new MarketDesk.Job(Act.INSTALL, "⁨ssh⁩", 1, 1, Extensions.Stage.ASKING), desk.state().job());
        desk.install(item(m, Tab.OFFICIAL, "ssh"), Set.of());   // 두 번 누름
        port.installed(ssh, "official");
        allow();
        assertTrue(done().get(0).done());
        assertEquals(1, desk.state().results().size());
        assertEquals(Set.of(Extensions.Stage.values()), stages);
        assertEquals(Market.Mark.INSTALLED, item(desk.state().market(), Tab.OFFICIAL, "ssh").mark, "끝났을 때는 이미 다시 견준 뒤다");
        desk.opened();
        assertEquals(List.of(), desk.state().results(), "다시 열면 지난 결과는 치운다");
    }

    private Extensions.Result file(Offer.Archive a) throws Exception {
        assertTrue(desk.installFile(a::open));
        return done().get(0);
    }

    /** 개발자 옵션의 '파일에서 깔기' (이 저장소 #171): 확인 안 됨으로 묻고, 같은 길로 새 파일을 골라 올린다 */
    @Test void 파일에서_고른_것도_묻고_깔고_새_파일로_올린다() throws Exception {
        official(ext("ssh", "1.0.0"));
        open();
        shown();
        Map<String, Object> one = ext("alice.note", "1.0.0");
        assertTrue(desk.installFile(FakeExtensionPort.archive(one)::open));
        until(() -> desk.state().job() != null && desk.state().job().stage() == Extensions.Stage.ASKING);
        assertFalse(desk.installFile(FakeExtensionPort.archive(one)::open), "한 번에 하나");
        String asked = TestNotices.first(notices).toString();
        assertTrue(asked.contains("파일로 넣은 확장"), asked);
        port.installed(one, "file");
        allow();
        assertTrue(done().get(0).done());
        Market.Item i = item(desk.state().market(), Tab.INSTALLED, "alice.note");
        assertFalse(i.official);
        assertTrue(desk.state().market().detail(i).warning().contains("파일"));
        assertFalse(file(FakeExtensionPort.archive(one)).done(), "같은 판");
        assertTrue(desk.installFile(FakeExtensionPort.archive(ext("alice.note", "1.1.0"))::open));
        until(() -> desk.state().job() != null && desk.state().job().stage() == Extensions.Stage.ASKING);
        allow();
        assertTrue(done().get(0).title().contains("업데이트"), () -> desk.state().results().toString());
    }

    /** 묻기 전에, 우분투를 건드리지 않고 */
    @Test void 깨졌거나_너무_크거나_공식_id_를_쓴_파일은_까닭을_말하고_깔지_않는다() throws Exception {
        official(ext("ssh", "1.0.0"));
        official(ext("alice.star", "1.0.0"));
        open();
        shown();
        byte[] whole = FakeExtensionPort.archive(ext("alice.note", "1.0.0")).open().readAllBytes();
        byte[] gzips = FakeExtensionPort.emptyGzips(FakeExtensionPort.archive(ext("alice.note", "1.0.0")));
        TarBuilder big = new TarBuilder().file("x/big", 0644, "0".repeat((int) Bundle.MAX_BYTES + 1)), many = new TarBuilder();
        for (int i = 0; i <= Bundle.MAX_FILES; i++) many.file("x/" + i, 0644, "");
        InputStream endless = new InputStream() {
            @Override public int read() { return 7; }
            @Override public int read(byte[] b, int off, int len) { return len; }
        };
        Map<String, List<Offer.Archive>> refused = Map.of(
                "깨졌어요", List.of(() -> new ByteArrayInputStream(new byte[0]), () -> new ByteArrayInputStream("<html>".getBytes()), () -> new ByteArrayInputStream(whole, 0, whole.length / 2), () -> new ByteArrayInputStream(gzips),
                        FakeExtensionPort.archive(new TarBuilder().file("x/README.md", 0644, "manifest 가 없다"))),
                "너무 커요", List.of(FakeExtensionPort.archive(big), FakeExtensionPort.archive(many), () -> endless),
                "공식 확장이 쓰는 id", List.of(FakeExtensionPort.archive(ext("ssh", "9.0.0")), FakeExtensionPort.archive(ext("alice.star", "9.0.0")), FakeExtensionPort.archive(ext("newcomer", "1.0.0"))),
                "권한", List.of(() -> { throw new IOException(new SecurityException("Permission Denial")); }));
        for (Map.Entry<String, List<Offer.Archive>> e : refused.entrySet()) for (Offer.Archive a : e.getValue()) {
            Extensions.Result r = file(a);
            assertFalse(r.done());
            assertTrue(r.title().contains(e.getKey()), () -> e.getKey() + " ≠ " + r.title());
        }
        assertEquals(List.of(), port.commands());
        assertFalse(stages.contains(Extensions.Stage.ASKING));
    }

    /** 다른 곳에서 깐 확장을 파일이 덮지 못한다 */
    @Test void 다른_출처로_깐_같은_id_는_파일로_올리지_못한다() throws Exception {
        open();
        for (String from : List.of("official", "https://github.com/alice/note")) {
            port.installed(ext("alice.note", "1.0.0"), from);
            assertFalse(file(FakeExtensionPort.archive(ext("alice.note", "2.0.0"))).done(), from);
        }
        assertFalse(stages.contains(Extensions.Stage.ASKING));
    }

    @Test void 파일을_베끼는_동안에도_그만둘_수_있다() throws Exception {
        open();
        Extensions.Result r = file(() -> { desk.cancel(); return FakeExtensionPort.archive(ext("alice.note", "1.0.0")).open(); });
        assertEquals("확장을 설치하지 못했어요: 그만뒀어요", r.title());
    }

    private static final Repository ALICE = Repository.of("https://github.com/alice/tools");

    /** 개발자 옵션의 주소 추가 (결정 92): 더하기는 보이게만 하고, 깔 때는 빨간 "확인 안 됨" 으로 묻는 보통 길을 지난다 */
    @Test void 주소로_더한_것도_확인_안_됨으로_묻고_깐다() throws Exception {
        repositories.put("tools", FakeExtensionPort.archive(ext("alice.note", "1.0.0")));
        open();
        shown();
        assertTrue(desk.add(ALICE));
        assertEquals(List.of(new Extensions.Result(true, "저장소의 확장 1개를 커뮤니티 칸에 더했어요", List.of("alice.note 1.0.0"))), done());
        assertEquals(List.of(), port.commands(), "더하는 것은 우분투를 건드리지 않는다");
        Market m = desk.state().market();
        Market.Item i = item(m, Tab.COMMUNITY, "alice.note");
        assertFalse(i.official);
        assertEquals(List.of(Act.INSTALL), i.acts);
        assertTrue(m.detail(i).facts().contains("태그가 없어서 기본 브랜치의 마지막 커밋이에요 (fffffff)"));

        desk.install(i, Set.of());
        assertTrue(TestNotices.first(notices).request().list().warning().contains("alice"));
        assertFalse(port.commands().contains("install"));
        allow();
        assertTrue(done().get(0).done());
        assertTrue(port.calls.stream().anyMatch(c -> c.get(0).equals("install") && c.contains("https://github.com/alice/tools")));
    }

    /** 규격 2장: 태그 없는 저장소는 판 번호를 올리지 않고 고친 것도 사람이 다시 더하면 받는다. 태그가 있으면 아니다 */
    @Test void 태그_없는_저장소를_다시_더하면_같은_판도_바꿀_수_있다() throws Exception {
        Map<String, Object> changed = ext("alice.note", "1.0.0");
        changed.put("license", "Apache-2.0");
        repositories.put("tools", FakeExtensionPort.archive(changed));
        open();
        port.installed(ext("alice.note", "1.0.0"), ALICE.toString());
        shown();
        desk.add(ALICE);
        done();
        Market.Item i = item(desk.state().market(), Tab.INSTALLED, "alice.note");
        assertEquals(List.of(Act.AGAIN, Act.REMOVE), i.acts);
        assertTrue(desk.state().market().detail(i).facts().contains("라이선스: \u2068Apache-2.0\u2069"), "바꿀 것을 보인다");
        desk.install(i, Set.of());
        allow();
        assertEquals("확장 \u2068alice.note\u2069 을(를) 다시 설치했어요", done().get(0).title());

        list.tags.put("v1.0.0", "a".repeat(40));
        desk.add(ALICE);
        done();
        assertEquals(List.of(Act.REMOVE), item(desk.state().market(), Tab.INSTALLED, "alice.note").acts);
    }

    /** 거듭 꺼져 고장난, 파일로 넣은 확장 (#167): 목록에 없어 폰에 남긴 묶음으로 다시 깐다 */
    @Test void 목록에_없는_고장난_확장도_다시_깔_수_있다() throws Exception {
        open();
        Map<String, Object> m = ext("alice.note", "1.0.0");
        m.put("permissions", Examples.object("apt", Examples.array("htop")));
        port.installed(m, "file");
        new PhoneRecords(port.phone()).follow(Records.read(port.guestHome()), false, r -> true, r -> false);
        new PhoneRecords(port.phone()).settled(List.of("alice.note"), true);
        Market.Item i = item(shown(), Tab.INSTALLED, "alice.note");
        assertEquals(List.of(Act.AGAIN, Act.REMOVE), i.acts);
        assertFalse(desk.state().market().detail(i).groups().isEmpty(), "무엇을 허용하게 될지 보인다");
        desk.install(i, Set.of());
        allow();
        assertEquals("확장 \u2068alice.note\u2069 을(를) 다시 설치했어요", done().get(0).title());
        assertEquals(List.of(Act.REMOVE), item(desk.state().market(), Tab.INSTALLED, "alice.note").acts);
    }

    @Test void 주소로_더한_뒤에_저장소가_바뀌면_깔지_않는다() throws Exception {
        repositories.put("tools", FakeExtensionPort.archive(ext("alice.note", "1.0.0")));
        open();
        shown();
        desk.add(ALICE);
        done();
        repositories.put("tools", FakeExtensionPort.archive(ext("alice.note", "1.0.1")));
        desk.install(item(desk.state().market(), Tab.COMMUNITY, "alice.note"), Set.of());
        assertTrue(done().get(0).title().contains("목록의 것과 달라서"));
        assertEquals(List.of(), port.commands());
    }

    @Test void 못_더한_까닭을_말한다() throws Exception {
        official(ext("alice.star", "1.0.0"));
        repositories.put("tools", FakeExtensionPort.archive(new TarBuilder().file("top/README.md", 0644, "x")));
        open();
        shown();
        desk.add(ALICE);
        assertEquals("저장소의 확장을 더하지 못했어요: 세 단계 안의 폴더에 extension.json 이 없어요", done().get(0).title());
        repositories.put("tools", FakeExtensionPort.archive(ext("alice.star", "2.0.0")));
        desk.add(ALICE);
        assertEquals(List.of(new Extensions.Result(false, "저장소의 확장을 더하지 못했어요: 쓸 수 있는 확장이 없어요", List.of("alice.star: 공식 목록에 있거나 거기서 내려간 확장이라 더하지 않았어요"))), done());
        repositories.put("tools", () -> { throw new java.io.IOException("끊김"); });
        desk.add(ALICE);
        assertFalse(done().get(0).done());
        repositories.put("tools", () -> { desk.cancel(); return FakeExtensionPort.archive(ext("alice.note", "1.0.0")).open(); });
        desk.add(ALICE);
        assertEquals("저장소의 확장을 더하지 못했어요: 그만뒀어요", done().get(0).title());
        assertEquals(List.of(), desk.state().market().items(Tab.COMMUNITY));
    }

    @Test void 모두_업데이트는_하나가_안_돼도_나머지를_한다() throws Exception {
        for (String id : List.of("one", "two", "six")) official(ext(id, "1.1.0"));
        open();
        for (String id : List.of("one", "two", "six")) port.installed(ext(id, "1.0.0"), "official");
        repositories.put("one", FakeExtensionPort.archive(ext("one", "1.2.0")));   // 목록의 것이 아니다
        Market m = shown();
        assertEquals(3, m.updates().size());
        desk.updateAll(m);
        List<Extensions.Result> all = done();
        assertEquals(List.of(false, true, true), all.stream().map(Extensions.Result::done).toList());
        assertTrue(all.get(0).title().contains("목록의 것과 달라서"), all.get(0).title());
        assertEquals(List.of(), notices.waiting(), "권한이 늘지 않은 공식 업데이트는 묻지 않는다");
    }

    /** 가이드의 추천: 고른 채로 보였어도 확장마다 확인창을 거친다. 스타터의 권하는 의존은 함께 간다 */
    @Test void 추천한_것도_하나씩_묻고_깐다() throws Exception {
        Map<String, Object> mac = ext("mac", "1.0.0");
        mac.put("depends", Examples.array(Examples.object("id", "chips", "version", "^1.0.0", "optional", true)));
        official(mac);
        list.recommended("starter");
        official(ext("ssh", "1.0.0"));
        list.recommended("checked");
        official(ext("chips", "1.0.0"));
        list.recommended("checked");
        open();
        // 엔진이 깔면 기록이 생긴다
        port.services = ids -> () -> ids.forEach(id -> port.installed(id.equals("mac") ? mac : ext(id, "1.0.0"), "official"));
        Market m = shown();
        desk.installAll(m, List.of(item(m, Tab.OFFICIAL, "mac"), item(m, Tab.OFFICIAL, "ssh"), item(m, Tab.OFFICIAL, "chips")));
        assertEquals("\u2068mac\u2069 확장을 설치할까요?", TestNotices.first(notices).request().title());
        assertTrue(TestNotices.first(notices).request().list().toString().contains("chips"), "함께 가는 것도 확인창에 보인다");
        allow();
        until(() -> !desk.state().results().isEmpty());
        notices.deny(TestNotices.first(notices).id());
        assertEquals(List.of(true, false), done().stream().map(Extensions.Result::done).toList(), "함께 깔린 chips 는 다시 묻지 않는다");
        assertEquals(List.of("check", "install", "check"), port.commands(), "거절한 것은 깔리지 않았다");
        assertNull(item(desk.state().market(), Tab.OFFICIAL, "ssh").installed);
    }

    private static Map<String, Object> talk(String version) {
        Map<String, Object> m = ext("talk", version);
        m.put("depends", Examples.array(Examples.object("id", "wine", "version", "^1.0.0")));
        return m;
    }

    /** 부품은 줄이 없다: 쓰는 확장의 업데이트를 눌러 올린다 (#189) */
    @Test void 부품에만_새_판이_있으면_쓰는_확장의_업데이트가_부품을_올린다() throws Exception {
        official(ext("wine", "1.1.0"));
        list.component();
        official(talk("1.0.0"));
        open();
        port.installed(ext("wine", "1.0.0"), "official");
        port.installed(talk("1.0.0"), "official");
        port.services = ids -> () -> { if (ids.contains("wine")) port.installed(ext("wine", "1.1.0"), "official"); };
        Market m = shown();
        assertEquals(1, m.updates().size());
        desk.updateAll(m);
        assertEquals(List.of(true), done().stream().map(Extensions.Result::done).toList(), done().toString());
        assertEquals("1.1.0", item(desk.state().market(), Tab.INSTALLED, "wine").installed);
        assertEquals(List.of(), desk.state().market().updates());
        assertTrue(port.calls.stream().filter(c -> c.get(0).equals("install")).noneMatch(c -> c.toString().contains("talk")), port.calls.toString());
    }

    @Test void 쓰는_확장과_부품에_모두_새_판이_있으면_둘_다_올라간다() throws Exception {
        official(ext("wine", "1.1.0"));
        list.component();
        official(talk("1.1.0"));
        open();
        port.installed(ext("wine", "1.0.0"), "official");
        port.installed(talk("1.0.0"), "official");
        port.services = ids -> () -> {
            if (ids.contains("wine")) port.installed(ext("wine", "1.1.0"), "official");
            if (ids.contains("talk")) port.installed(talk("1.1.0"), "official");
        };
        Market m = shown();
        assertEquals(1, m.updates().size());
        desk.install(item(m, Tab.INSTALLED, "talk"), Set.of());
        assertEquals(List.of(true, true), done().stream().map(Extensions.Result::done).toList(), done().toString());
        assertEquals(List.of(), desk.state().market().updates());
    }

    /** 숨기는 것은 줄이지 허락받는 내용이 아니다 */
    @Test void 부품의_권한과_받는_크기는_확인창에_그대로_보인다() throws Exception {
        Map<String, Object> wine = ext("wine", "1.0.0");
        wine.put("permissions", Examples.object("network", true, "scriptPackages", Examples.array("hangover-wine")));
        wine.put("install", "install.sh");
        Offer.Archive a = FakeExtensionPort.archive(new TarBuilder().file("wine-a/extension.json", 0644, new org.json.JSONObject(wine).toString()).file("wine-a/install.sh", 0755, "#!/bin/sh\n"));
        repositories.put("wine", a);
        list.official(wine, HOME + "wine", "", "a".repeat(40), FakeExtensionPort.digest(a)).component();
        official(talk("1.0.0"));
        open();
        desk.install(item(shown(), Tab.OFFICIAL, "talk"), Set.of());
        String asked = TestNotices.first(notices).request().list().groups().toString();
        assertTrue(asked.contains("wine") && asked.contains("hangover-wine"), asked);
        allow();
        assertTrue(done().get(0).done(), done().toString());
        List<String> install = port.calls.stream().filter(c -> c.get(0).equals("install")).findFirst().orElseThrow();
        assertEquals(1, install.stream().filter("--auto"::equals).count(), "부품은 따라온 것으로 깐다: " + install);
    }

    @Test void 앞의_것이_함께_올린_것은_다시_올리지_않는다() throws Exception {
        official(ext("one", "1.1.0"));
        official(ext("two", "1.1.0"));
        open();
        for (String id : List.of("one", "two")) port.installed(ext(id, "1.0.0"), "official");
        Market m = shown();
        port.services = ids -> () -> { if (ids.contains("one")) port.installed(ext("two", "1.1.0"), "official"); };
        desk.updateAll(m);
        assertEquals(1, done().size());
    }

    @Test void 그만두면_남은_업데이트도_하지_않는다() throws Exception {
        for (String id : List.of("alice.a", "alice.b")) {
            Offer.Archive a = FakeExtensionPort.archive(ext(id, "1.1.0"));
            repositories.put("tools", a);
            list.community(ext(id, "1.1.0"), "https://github.com/alice/tools", "", "a".repeat(40), FakeExtensionPort.digest(a));
        }
        open();
        for (String id : List.of("alice.a", "alice.b")) port.installed(ext(id, "1.0.0"), "https://github.com/alice/tools");
        repositories.put("tools", FakeExtensionPort.archive(ext("alice.a", "1.1.0")));
        Market m = shown();
        desk.updateAll(m);
        TestNotices.first(notices);
        desk.cancel();
        List<Extensions.Result> all = done();
        assertEquals(1, all.size());
        assertTrue(all.get(0).title().contains("그만뒀어요"), all.get(0).title());
        assertFalse(port.commands().contains("install"));
    }

    /** 마켓의 그만두기는 마켓이 시킨 그 일의 것이다: 뒤에 MCP 나 복원이 시킨 일까지 그만두지 않는다 */
    @Test void 그만둔_뒤에_마켓_밖에서_시킨_설치는_그대로_한다() throws Exception {
        official(ext("ssh", "1.0.0"));
        open();
        Extensions others = new Extensions(port, notices);
        desk = new MarketDesk(() -> catalog, others, features(), look, work, Runnable::run, now::get);
        Market m = shown();
        desk.install(item(m, Tab.OFFICIAL, "ssh"), Set.of());
        TestNotices.first(notices);
        desk.cancel();
        assertTrue(done().get(0).title().contains("그만뒀어요"));
        java.util.concurrent.Future<Extensions.Result> outside = work.submit(() ->
                others.install(new CatalogOffers(catalog.view(), catalog.view().official().get(0), catalog::archive), Set.of()));
        until(() -> outside.isDone() || !notices.waiting().isEmpty());
        assertFalse(outside.isDone(), () -> { try { return outside.get().title(); } catch (Exception e) { return e.toString(); } });
        allow();
        assertTrue(outside.get().done());
    }

    @Test void 개발자_옵션을_끄면_주소로_더한_것이_빠진다() throws Exception {
        repositories.put("tools", FakeExtensionPort.archive(ext("alice.note", "1.0.0")));
        open();
        shown();
        desk.add(ALICE);
        done();
        assertNotNull(item(desk.state().market(), Tab.COMMUNITY, "alice.note"));
        desk.forgetAdded();
        until(() -> item(desk.state().market(), Tab.COMMUNITY, "alice.note") == null);
    }

    /** 앱에 든 게임 스트리밍 (ADR-0054): 목록이 비어도 있고, 우분투를 건드리지 않고 스위치만 바꾼다 */
    @Test void 게임_스트리밍은_스위치로_깔고_지운다() throws Exception {
        open();
        Market m = shown();
        desk.installAll(m, List.of(item(m, Tab.OFFICIAL, "game-streaming")));
        assertTrue(done().get(0).done());
        assertTrue(port.carried);
        m = desk.state().market();
        assertNotNull(item(m, Tab.INSTALLED, "game-streaming"));
        desk.askRemoval(m, item(m, Tab.INSTALLED, "game-streaming"));
        done();
        MarketDesk.Question q = desk.state().question();
        assertTrue(q.data(), "PC 목록과 페어링 키를 같이 지울지 묻는다");
        desk.remove(q, true, false);
        assertTrue(done().get(0).done());
        assertFalse(port.carried);
        assertNull(item(desk.state().market(), Tab.INSTALLED, "game-streaming"));
        assertEquals(List.of(), port.commands());
        assertEquals(List.of(), notices.waiting());
    }

    @Test void 묻는_사이에_쓰는_확장이_생기면_게임_스트리밍을_지우지_않는다() throws Exception {
        open();
        port.carried = true;
        Market m = shown();
        desk.askRemoval(m, item(m, Tab.INSTALLED, "game-streaming"));
        done();
        streaming = List.of("Couch");
        desk.remove(desk.state().question(), false, false);
        Extensions.Result r = done().get(0);
        assertFalse(r.done());
        assertTrue(r.title().contains("Couch"), r.title());
        assertTrue(port.carried);
    }

    @Test void 시작하기_전에_그만둬도_깔지_않는다() throws Exception {
        official(ext("ssh", "1.0.0"));
        open();
        Market m = shown();
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        work.execute(() -> { try { go.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } });
        desk.install(item(m, Tab.OFFICIAL, "ssh"), Set.of());
        desk.cancel();
        go.countDown();
        assertTrue(done().get(0).title().contains("그만뒀어요"));
        assertEquals(List.of(), port.commands());
    }

    @Test void 제거는_물을_것을_보이고_답대로_한다() throws Exception {
        open();
        for (String id : List.of("ssh", "chips")) port.installed(ext(id, "1.0.0"), "official");
        port.engine.put("plan-uninstall", "echo '{\"ok\": true, \"result\": {\"orphans\": [\"chips\"], \"data\": [\"~/.local/share/ssh\"]}}'");
        port.open = java.util.Set.of("chips", "other");
        Market m = shown();
        desk.askRemoval(m, item(m, Tab.INSTALLED, "ssh"));
        until(() -> desk.state().question() != null && !desk.state().busy());
        MarketDesk.Question q = desk.state().question();
        assertEquals("⁨ssh⁩ 확장을 제거할까요?", q.title());
        assertEquals(List.of("⁨chips⁩ 에서 연 프로그램이 닫혀요.", "이 확장과 함께 온 확장도 제거돼요: ⁨chips⁩", "설정과 데이터가 있는 자리: ~/.local/share/ssh"), q.lines());
        assertTrue(q.data());
        assertFalse(q.changed());
        assertFalse(port.commands().contains("uninstall"), "묻기만 했다");

        desk.remove(q, true, false);
        desk.remove(q, true, false);
        assertTrue(done().get(0).done());
        assertNull(desk.state().question());
        assertEquals(List.of(List.of("uninstall", "ssh", "--changed", "restore", "--purge")), port.calls.stream().filter(c -> c.get(0).equals("uninstall")).toList());
    }

    @Test void 물을_것을_알_수_없으면_까닭을_보인다() throws Exception {
        open();
        port.installed(ext("ssh", "1.0.0"), "official");
        Market m = shown();
        port.other = "우분투 백업";
        desk.askRemoval(m, item(m, Tab.INSTALLED, "ssh"));
        assertEquals("확장을 제거하지 못했어요: 우분투 백업 중이에요. 끝난 뒤에 다시 해 주세요", done().get(0).title());
        assertNull(desk.state().question());
    }

    @Test void 그것을_지우고_설치는_지운_다음에_묻고_깐다() throws Exception {
        Map<String, Object> mac = ext("mac", "1.0.0");
        mac.put("conflicts", Examples.array("windows"));
        official(mac);
        open();
        port.installed(ext("windows", "1.0.0"), "official");
        Market m = shown();
        desk.askSwap(m, item(m, Tab.OFFICIAL, "mac"), Set.of());
        until(() -> desk.state().question() != null && !desk.state().busy());
        MarketDesk.Question q = desk.state().question();
        assertEquals("⁨windows⁩ 확장을 제거하고 ⁨mac⁩ 확장을 설치할까요?", q.title());
        // 엔진이 지우면 기록도 없어진다
        port.services = ids -> () -> { if (ids.contains("windows")) new java.io.File(port.guestHome(), ".local/state/pocketop/engine/records/windows.json").delete(); };
        desk.remove(q, false, false);
        allow();
        assertEquals(List.of(true, true), done().stream().map(Extensions.Result::done).toList());
        assertEquals(List.of("plan-uninstall", "plan-uninstall", "uninstall", "check", "install"), port.commands());
    }

    @Test void 기다리는_사이에_목록에서_바뀌었으면_깔지_않는다() throws Exception {
        official(ext("ssh", "1.0.0"));
        open();
        Market m = shown();
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        work.execute(() -> { try { go.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } });
        desk.install(item(m, Tab.OFFICIAL, "ssh"), Set.of());
        list.clear().removed("ssh", HOME + "ssh", "Broken.");
        desk.refresh();
        until(() -> !desk.state().refreshing());
        go.countDown();
        assertEquals("목록이 그새 바뀌어 \u2068ssh\u2069 을(를) 설치하지 않았어요. 다시 골라 주세요", done().get(0).title());
        assertEquals(List.of(), port.commands());
    }

    /** 폰에 남긴 묶음으로 다시 깔 때 (#167 리뷰): 줄을 선 사이에든 확인창이 떠 있는 사이에든 공식 목록이 내렸으면 깔지 않는다 */
    @ParameterizedTest @ValueSource(booleans = {false, true}) void 다시_까는_사이에_내려갔으면_깔지_않는다(boolean asked) throws Exception {
        open();
        port.installed(ext("alice.note", "1.0.0"), ALICE.toString());
        new PhoneRecords(port.phone()).follow(Records.read(port.guestHome()), false, r -> true, r -> false);
        new PhoneRecords(port.phone()).settled(List.of("alice.note"), true);
        Market.Item i = item(shown(), Tab.INSTALLED, "alice.note");
        assertEquals(List.of(Act.AGAIN, Act.REMOVE), i.acts);
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        if (!asked) work.execute(() -> { try { go.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } });
        desk.install(i, Set.of());
        if (asked) until(() -> !notices.waiting().isEmpty());
        list.clear().removed("alice.note", ALICE.toString(), "It sent keys away.");
        desk.refresh();
        until(() -> !desk.state().refreshing());
        go.countDown();
        if (asked) allow();
        Extensions.Result r = done().get(0);
        assertFalse(r.done());
        assertTrue(r.title().contains("It sent keys away."), r.title());
        assertFalse(port.commands().contains("install"));
        assertEquals(List.of(Act.REMOVE), item(desk.state().market(), Tab.INSTALLED, "alice.note").acts);
    }

    @Test void 지우지_못했으면_깔지_않는다() throws Exception {
        Map<String, Object> mac = ext("mac", "1.0.0");
        mac.put("conflicts", Examples.array("windows"));
        official(mac);
        open();
        port.installed(ext("windows", "1.0.0"), "official");
        port.engine.put("uninstall", "echo '{\"ok\": false, \"error\": {\"code\": \"not-installed\"}}'; exit 2");
        Market m = shown();
        desk.askSwap(m, item(m, Tab.OFFICIAL, "mac"), Set.of());
        until(() -> desk.state().question() != null && !desk.state().busy());
        desk.remove(desk.state().question(), false, false);
        assertEquals(List.of(false), done().stream().map(Extensions.Result::done).toList());
        assertFalse(port.commands().contains("install"));
    }

    @Test void 열지_않아도_가끔_목록을_본다() throws Exception {
        official(ext("ssh", "1.0.0"));
        open();
        desk.glance();
        until(() -> desk.state().market() != null && !desk.state().refreshing() && !desk.state().market().items(Tab.OFFICIAL).isEmpty());
        Market first = desk.state().market();
        now.addAndGet(MarketDesk.PERIOD_MS - 1);
        desk.glance();
        look.submit(() -> { }).get();
        look.submit(() -> { }).get();
        assertEquals(first, desk.state().market(), "아직 때가 아니다");
        now.addAndGet(1);
        desk.glance();
        until(() -> desk.state().market() != first);
    }

    /** MCP 나 디버그 명령이 깐 것도 마켓에 보인다 */
    @Test void 마켓이_시키지_않은_일이_끝나도_다시_견준다() throws Exception {
        open();
        Extensions others = new Extensions(port, notices);
        desk = new MarketDesk(() -> catalog, others, features(), look, work, Runnable::run, now::get);
        assertNull(item(shown(), Tab.INSTALLED, "ssh"));
        port.installed(ext("ssh", "1.0.0"), "official");
        others.remove("ssh", false, false, false);
        until(() -> item(desk.state().market(), Tab.INSTALLED, "ssh") != null);
        assertNotNull(desk.state().market());
        assertNull(desk.state().job());
    }

    /** 마켓을 연 채 앱의 언어를 바꾸면 왼쪽 목록의 이름도 새 언어로 다시 적는다 (market-lang) */
    @Test void 언어를_바꾸면_목록을_새_언어로_다시_적는다() throws Exception {
        Map<String, Object> hello = ext("alice.hello", "1.0.0");
        hello.put("name", Examples.object("en", "Hello", "ko", "안녕"));
        official(hello);
        open();
        Market before = shown();
        assertTrue(item(before, Tab.OFFICIAL, "alice.hello").name.contains("안녕"), item(before, Tab.OFFICIAL, "alice.hello").name);
        TestTexts.use("en");
        desk.languageChanged();
        until(() -> desk.state().market() != before);
        assertTrue(item(desk.state().market(), Tab.OFFICIAL, "alice.hello").name.contains("Hello"), item(desk.state().market(), Tab.OFFICIAL, "alice.hello").name);
    }

    @Test void 견준_적이_없으면_언어가_바뀌어도_아무것도_하지_않는다() throws Exception {
        open();
        desk.languageChanged();
        look.submit(() -> { }).get();
        assertNull(desk.state().market());
    }
}
