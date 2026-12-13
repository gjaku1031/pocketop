package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.catalog.Catalog;
import io.github.gjaku1031.pocketop.catalog.TestCatalog;
import io.github.gjaku1031.pocketop.extension.Market.Act;
import io.github.gjaku1031.pocketop.extension.Market.Tab;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.TestNotices;
import io.github.gjaku1031.pocketop.notice.UnlockSkip;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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
    private Catalog catalog;
    private MarketDesk desk;

    private MarketDesk open() throws Exception {
        port = new FakeExtensionPort(dir.resolve("phone").toFile());
        catalog = list.catalog(dir.resolve("lists").toFile(), List.of(list.key()), r -> repositories.get(r.name).open(), now::get);
        desk = new MarketDesk(() -> catalog, new Extensions(port, notices), look, work, now::get);
        desk.watch(() -> { MarketDesk.Job j = desk.state().job(); if (j != null && j.stage() != null) stages.add(j.stage()); });
        return desk;
    }

    @AfterEach void stop() {
        look.shutdownNow();
        work.shutdownNow();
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
        assertEquals("확장 \u2068mac\u2069 을(를) 설치할까요?", TestNotices.first(notices).request().title());
        assertTrue(TestNotices.first(notices).request().list().toString().contains("chips"), "함께 가는 것도 확인창에 보인다");
        allow();
        until(() -> !desk.state().results().isEmpty());
        notices.deny(TestNotices.first(notices).id());
        assertEquals(List.of(true, false), done().stream().map(Extensions.Result::done).toList(), "함께 깔린 chips 는 다시 묻지 않는다");
        assertEquals(List.of("check", "install", "check"), port.commands(), "거절한 것은 깔리지 않았다");
        assertNull(item(desk.state().market(), Tab.OFFICIAL, "ssh").installed);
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
        Market m = shown();
        desk.askRemoval(m, item(m, Tab.INSTALLED, "ssh"));
        until(() -> desk.state().question() != null && !desk.state().busy());
        MarketDesk.Question q = desk.state().question();
        assertEquals("⁨ssh⁩ 을(를) 제거할까요?", q.title());
        assertEquals(List.of("이 확장과 함께 온 확장도 제거돼요: ⁨chips⁩", "설정과 데이터가 있는 자리: ~/.local/share/ssh"), q.lines());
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
        assertEquals("⁨windows⁩ 을(를) 제거하고 ⁨mac⁩ 을(를) 설치할까요?", q.title());
        // 엔진이 지우면 기록도 없어진다
        port.services = ids -> () -> { if (ids.contains("windows")) dir.resolve("phone/home/.local/state/pocketop/engine/records/windows.json").toFile().delete(); };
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
        desk = new MarketDesk(() -> catalog, others, look, work, now::get);
        assertNull(item(shown(), Tab.INSTALLED, "ssh"));
        port.installed(ext("ssh", "1.0.0"), "official");
        others.remove("ssh", false, false, false);
        until(() -> item(desk.state().market(), Tab.INSTALLED, "ssh") != null);
        assertNotNull(desk.state().market());
        assertNull(desk.state().job());
    }
}
