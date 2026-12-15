package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.catalog.ExtensionEntry;
import io.github.gjaku1031.pocketop.catalog.TestCatalog;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.BackupTrip;
import io.github.gjaku1031.pocketop.guest.GuestCaller;
import io.github.gjaku1031.pocketop.guest.Trees;
import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.TestNotices;
import io.github.gjaku1031.pocketop.notice.UnlockSkip;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** 우분투를 다시 깔거나 복원한 뒤 깔려 있던 확장을 다시 까는 차례 (#35, 규격 5.4) */
@Timeout(30)
class AgainTest {
    @TempDir Path dir;
    private FakeExtensionPort port;
    private final Notices notices = TestNotices.make();
    private Extensions extensions;
    private PhoneRecords phone;

    @BeforeEach void make() {
        port = new FakeExtensionPort(dir.toFile());
        phone = new PhoneRecords(port.phone());
        extensions = new Extensions(port, notices);
    }

    private static Map<String, Object> manifest(String id, String... depends) {
        Map<String, Object> m = FakeExtensionPort.manifest(id, "1.0.0");
        if (depends.length > 0) m.put("depends", java.util.Arrays.stream(depends).map(d -> (Object) Examples.object("id", d, "version", "^1.0.0")).toList());
        return m;
    }

    /** 허용을 지나 깐다. 가짜 엔진은 기록을 쓰지 않으므로 대신 적는다 */
    private void install(Map<String, Object> m) throws Exception { install(m, FakeExtensionPort.OFFICIAL); }

    private void install(Map<String, Object> m, Origin from) throws Exception {
        CompletableFuture<Extensions.Result> f = CompletableFuture.supplyAsync(() -> extensions.install(FakeExtensionPort.offer(m, from), Set.of(), (id, o) -> null));
        while (notices.waiting().isEmpty()) Thread.sleep(2);
        port.installed(m, from.text());   // 엔진이 끝나기 전에 있어야 앱이 장부에 옮긴다
        allow();
        assertTrue(f.get(20, TimeUnit.SECONDS).done());
        port.calls.clear();
    }

    private void allow() throws InterruptedException { allow(notices); }

    static void allow(Notices notices) throws InterruptedException {
        UnlockSkip skip = new UnlockSkip(true);
        skip.set(true);
        assertEquals(Notices.Allow.DONE, notices.allow(TestNotices.first(notices).id(), TestNotices.locked(skip)));
    }

    /** 묻거나 끝날 때까지 기다린다: 묻지 않고 끝났으면 그 까닭을 보인다 */
    private CompletableFuture<Extensions.Result> again() throws Exception {
        CompletableFuture<Extensions.Result> f = CompletableFuture.supplyAsync(extensions::again);
        while (notices.waiting().isEmpty() && !f.isDone()) Thread.sleep(2);
        assertFalse(f.isDone(), () -> "묻지 않고 끝남: " + f.join() + " " + port.calls + " " + phone.read());
        return f;
    }
    private static Extensions.Result get(CompletableFuture<Extensions.Result> f) throws Exception { return f.get(20, TimeUnit.SECONDS); }
    private List<List<String>> installs() { return port.calls.stream().filter(c -> c.get(0).equals("install")).toList(); }

    private void restart() { extensions = new Extensions(port, notices); }

    /** 부품(#189)은 쓰는 확장과 함께 쉬고 함께 돌아온다. 안 돌아오면 저마다 다시 깔 줄이 있어야 한다 */
    @Test void 우분투가_바뀌면_부품도_묻고_못_깔면_제_줄로_보인다() throws Exception {
        TestCatalog list = new TestCatalog();
        String home = FakeExtensionPort.OFFICIAL.repository().toString();
        for (Map<String, Object> m : List.of(manifest("wine"), manifest("talk", "wine"))) {
            list.official(m, home, "", "a".repeat(40), FakeExtensionPort.digest(FakeExtensionPort.archive(m)));
            if (m.get("id").equals("wine")) list.component();
            install(m);
        }
        port.catalog = list.catalog(dir.resolve("lists").toFile(), List.of(list.key()), r -> { throw new AssertionError("목록만 받아야 함"); }, () -> 1);
        port.catalog.refresh();
        assertEquals(List.of("talk INSTALLED"), rows());
        port.freshUbuntu(true);
        restart();
        assertEquals(List.of("talk RESTING"), rows());
        CompletableFuture<Extensions.Result> f = again();
        String asked = TestNotices.first(notices).request().list().groups().toString();
        assertTrue(asked.contains("wine") && asked.contains("talk"), asked);
        notices.deny(TestNotices.first(notices).id());
        get(f);
        assertEquals(List.of("talk BROKEN", "wine BROKEN"), rows());
    }

    /** 공식 목록이 여럿을 하나로 합쳤다 (#216): 그 하나를 깔면 엔진에 이어받으라고 하고, 마켓은 옛것에서 그것을 권하고, 다 되면 폰의 장부에서 옛것을 뺀다 */
    @Test void 목록이_이었다고_한_깔린_확장을_이어받는다() throws Exception {
        String home = FakeExtensionPort.OFFICIAL.repository().toString();
        Map<String, Object> old = manifest("old"), other = manifest("other"), heir = FakeExtensionPort.manifest("heir", "2.0.0");
        install(old);
        install(other);
        TestCatalog list = new TestCatalog();
        list.official(heir, home, "", "a".repeat(40), FakeExtensionPort.digest(FakeExtensionPort.archive(heir))).replaces("old", home);
        port.catalog = list.catalog(dir.resolve("lists").toFile(), List.of(list.key()), r -> FakeExtensionPort.archive(heir).open(), () -> 1);
        port.catalog.refresh();
        Market m = extensions.market(port.catalog.view());
        Market.Item item = m.find(Market.Tab.INSTALLED, "old");
        assertEquals(Market.Mark.UPDATE, item.mark);
        assertTrue(item.why.contains("heir") && item.acts.contains(Market.Act.UPDATE), item.why);
        assertEquals(Market.Mark.INSTALLED, m.find(Market.Tab.INSTALLED, "other").mark);

        ExtensionEntry e = port.catalog.view().official().get(0);
        CompletableFuture<Extensions.Result> f = CompletableFuture.supplyAsync(() -> extensions.install(new CatalogOffers(port.catalog.view(), e, port.catalog::archive), Set.of()));
        while (notices.waiting().isEmpty() && !f.isDone()) Thread.sleep(2);
        assertFalse(f.isDone(), () -> "묻지 않고 끝남: " + f.join());
        String asked = TestNotices.first(notices).request().list().groups().toString();
        assertTrue(asked.contains("이어받아 지우는 확장") && asked.contains("old"), asked);
        port.installed(heir, "official");   // 가짜 엔진 대신: 새 것을 적고 옛것을 지운다
        Files.delete(Records.folder(port.guestHome()).toPath().resolve("old.json"));
        allow();
        Extensions.Result r = get(f);
        assertTrue(r.done(), r::toString);
        assertTrue(r.lines().stream().anyMatch(l -> l.startsWith("이어받았어요") && l.contains("old")), r::toString);
        assertTrue(installs().get(0).containsAll(List.of("--adopt", "old")), installs()::toString);
        assertFalse(installs().get(0).contains("other"));
        assertEquals(Set.of("heir", "other"), phone.read().keySet());
    }

    private List<String> rows() throws Exception { return extensions.market(port.catalog.view()).rows(Market.Tab.INSTALLED).stream().map(i -> i.id + " " + i.mark).toList(); }

    // ================= 터미널의 MCP (#148) =================
    private static Map<String, Object> terminal(String id) {
        Map<String, Object> m = manifest(id);
        m.put("permissions", Examples.object("mcp", "terminal"));
        return m;
    }

    private boolean mcp(String id, String... openedBy) { return mcp(false, id, openedBy); }
    private boolean mcp(boolean developer, String id, String... openedBy) { return extensions.mayUseMcp(new GuestCaller.Callers(List.of(id), new GuestCaller.Terminal(id, List.of(openedBy)), true), developer); }

    @Test void 공식_확장이_열게_한_터미널에서만_쓴다() throws Exception {
        install(terminal("term"));
        install(manifest("launcher"));
        port.installed(manifest("example.b"), "https://github.com/example/b");
        assertTrue(mcp("term", "launcher"));
        assertFalse(mcp("term", "example.b"));
        assertFalse(mcp("term", "launcher", "example.b"));
        assertFalse(mcp("term", "none"));
        assertFalse(mcp("launcher", "term"), "허락은 터미널의 확장이 받은 것이어야 한다");
    }

    @Test void 허락받고_깐_공식_확장만_터미널에서_MCP_를_쓴다() throws Exception {
        install(terminal("term"));
        install(manifest("other"));
        assertTrue(mcp("term"));
        assertFalse(extensions.mayUseMcp(new GuestCaller.Callers(List.of("term"), null, true), true), "그 확장의 서비스");
        for (String id : List.of("other", "none", "../term", "")) assertFalse(mcp(id), id);
    }

    // ================= 서버의 에이전트 (#210) =================
    private static Map<String, Object> servers(String id) {
        Map<String, Object> m = manifest(id);
        m.put("permissions", Examples.object("mcp", "servers"));
        return m;
    }

    private boolean serves(boolean whole, String... ids) { return extensions.mayServeServers(new GuestCaller.Callers(List.of(ids), null, whole), false); }

    @Test void 서버를_잇는_허락은_그_확장의_프로그램_하나에만() throws Exception {
        install(servers("ssh"));
        install(terminal("term"));
        port.installed(servers("example.b"), "https://github.com/example/b");
        assertTrue(serves(true, "ssh"));
        assertFalse(serves(false, "ssh"), "조상을 다 읽지 못했다");
        assertFalse(serves(true, "ssh", "term"), "다른 확장이 띄웠다");
        assertFalse(serves(true, "term", "ssh"));
        assertFalse(serves(true), "확장이 띄운 것이 아니다");
        assertFalse(serves(true, "term"), "터미널만 허락받았다");
        assertFalse(serves(true, "example.b"), "공식이 아니다");
        assertFalse(extensions.mayServeServers(new GuestCaller.Callers(List.of("ssh"), new GuestCaller.Terminal("ssh", List.of()), true), true), "터미널 안");
        assertFalse(mcp("ssh"), "서버를 잇는 허락으로 터미널을 열지 않는다");
    }

    /** 개인 확장의 길 (#216): 개발자 옵션에서 파일로 깐 확장은 그 옵션이 켜져 있는 동안 공식 확장처럼 MCP 를 받는다. 목록 밖 저장소의 것은 아니다 */
    @Test void 파일에서_깐_확장은_개발자_옵션이_켜진_동안만_MCP_를_쓴다() throws Exception {
        install(terminal("me.term"), Origin.FILE);
        install(servers("me.ssh"), Origin.FILE);
        install(manifest("starter"));
        port.installed(terminal("example.b"), "https://github.com/example/b");
        assertTrue(mcp(true, "me.term", "starter"), "공식 확장의 단축키로 연 개인 터미널");
        assertFalse(mcp(false, "me.term"), "개발자 옵션이 꺼져 있다");
        assertFalse(mcp(true, "example.b"), "목록 밖 저장소의 것");
        assertTrue(extensions.mayServeServers(new GuestCaller.Callers(List.of("me.ssh"), null, true), true));
        assertFalse(extensions.mayServeServers(new GuestCaller.Callers(List.of("me.ssh"), null, true), false), "개발자 옵션이 꺼져 있다");
        assertFalse(mcp(true, "me.ssh"), "서버를 잇는 허락으로 터미널을 열지 않는다");
    }

    @Test void 깔린_뒤에_고친_manifest_는_보지_않는다() throws Exception {
        install(manifest("other"));
        port.installed(terminal("other"), "official");   // 설치 폴더와 기록이 바뀌었다: 장부의 해시와 다르다
        assertFalse(mcp("other"));
        install(terminal("term"));
        Files.writeString(phone.bundle(phone.read().get("term").digest()).toPath().resolve("more"), "x");
        assertFalse(mcp("term"), "남겨 둔 묶음이 그 묶음이 아니다");
    }

    @Test void 장부나_기록의_출처가_공식이_아니면_쓰지_못한다() throws Exception {
        install(terminal("term"));
        ledger("\"official\"", "\"file\"");
        assertFalse(mcp("term"));
        ledger("\"file\"", "\"official\"");
        assertTrue(mcp("term"));
        port.installed(terminal("term"), "https://github.com/example/tiles");
        assertFalse(mcp("term"));
    }

    private Declared.Port declaredPort() {
        return new Declared.Port() {
            @Override public Map<String, Records.Entry> records() { return phone.with(Records.read(port.guestHome())); }
            @Override public PhoneRecords phone() { return phone; }
            @Override public Fit.Ubuntu ubuntu() { return port.phone.ubuntu; }
            @Override public File guestRoot() { return port.guestRoot(); }
            @Override public byte[] schema() { return port.schema(); }
        };
    }

    /** 폰에서는 놓아 주기(Port.hold)가 앱이 쥔 목록을 다시 읽는다. 그때 장부가 이미 맞아 있어야 한다 */
    @Test void 깔자마자_장부와_견주어_검색창이_켜진다() throws Exception {
        Declared declared = new Declared(declaredPort());
        port.phone.builtins = AppFeatures.Feature.ids();
        port.services = ids -> declared::refresh;
        Map<String, Object> m = manifest("box");
        m.put("settings", Examples.searchBox().get("settings"));
        install(m);
        assertEquals(1, AppFeatures.users(declared, AppFeatures.Feature.SEARCH_BOX, false).size());
    }

    @Test void 설치_폴더의_manifest_를_고쳐도_늘어난_권한은_다시_묻는다() throws Exception {
        install(manifest("term"));
        Map<String, Object> next = terminal("term");
        next.put("version", "1.1.0");
        // 이미 허락받은 것처럼 설치 폴더의 것만 고친다: 기록의 해시는 그대로다
        Files.writeString(port.guestRoot().toPath().resolve("opt/pocketop/ext/term/1.0.0/extension.json"), new org.json.JSONObject(terminal("term")).toString());
        CompletableFuture<Extensions.Result> f = CompletableFuture.supplyAsync(() -> extensions.install(FakeExtensionPort.offer(next, FakeExtensionPort.OFFICIAL), Set.of(), (id, from) -> null));
        while (notices.waiting().isEmpty() && !f.isDone()) Thread.sleep(2);
        assertFalse(f.isDone(), "묻지 않고 끝남");
        notices.deny(TestNotices.first(notices).id());
        assertFalse(get(f).done());
        assertTrue(installs().isEmpty());
    }

    @Test void 우분투가_그대로면_묻지_않는다() throws Exception {
        install(manifest("aa"));
        assertNull(extensions.again());
        assertTrue(port.calls.isEmpty(), "엔진도 부르지 않는다");
    }

    @Test void 홈까지_지우고_다시_깔면_한_번_묻고_의존부터_그_묶음_그대로_깐다() throws Exception {
        install(manifest("zz"));
        install(manifest("aa", "zz"));
        Map<String, PhoneRecords.Entry> before = phone.read();
        assertEquals(Set.of("aa", "zz"), before.keySet());
        port.freshUbuntu(false);
        restart();
        CompletableFuture<Extensions.Result> f = again();
        PocketopRequest asked = TestNotices.first(notices).request();
        assertEquals(PocketopRequest.Kind.APPROVE, asked.kind());
        assertEquals("확장 2개를 다시 설치할까요?", asked.title());
        assertTrue(installs().isEmpty(), "허용하기 전에는 깔지 않는다");
        allow();
        Extensions.Result r = get(f);
        assertTrue(r.done(), r.toString());
        assertEquals("확장 2개를 다시 설치했어요", r.title());
        assertEquals(List.of(before.get("zz").digest(), before.get("aa").digest()), installs().stream().map(c -> c.get(3)).toList());
        assertFalse(installs().get(0).contains("--again"), "기록이 없으니 새로 까는 것이다");
        assertTrue(extensions.broken().isEmpty());
    }

    @Test void 홈을_남기면_같은_판을_다시_까는_것이다() throws Exception {
        install(manifest("aa"));
        port.freshUbuntu(true);
        CompletableFuture<Extensions.Result> f = again();
        allow();
        assertTrue(get(f).done());
        assertTrue(installs().get(0).contains("--again"));
        assertNull(extensions.again(), "한 번만 묻는다");
    }

    @Test void 복원한_뒤에는_멀쩡해도_한_번_묻고_거절하면_그대로_쓴다() throws Exception {
        install(manifest("aa"));
        Files.createFile(port.phone().toPath().resolve(PhoneRecords.RESTORED));
        restart();
        CompletableFuture<Extensions.Result> f = again();
        notices.deny(TestNotices.first(notices).id());
        assertNull(get(f));
        assertTrue(installs().isEmpty());
        assertTrue(extensions.broken().isEmpty(), "가져온 우분투에 있는 것은 고장이 아니다");
        assertNull(extensions.again());
    }

    @Test void 거절하면_없어진_것은_고장이고_제거할_수_있다() throws Exception {
        install(manifest("aa"));
        port.freshUbuntu(false);
        CompletableFuture<Extensions.Result> f = again();
        notices.deny(TestNotices.first(notices).id());
        assertNull(get(f));
        assertEquals(Map.of("aa", "1.0.0"), extensions.broken());
        assertNull(extensions.again(), "다시 묻지 않는다");
        assertEquals(List.of(), extensions.planRemoval("aa").data());
        assertTrue(extensions.remove("aa", false, false, false).done());
        assertTrue(extensions.broken().isEmpty());
        assertFalse(port.commands().contains("uninstall"), "게스트에는 지울 것이 없다");
    }

    /** 우분투를 다시 깐 뒤 거절했거나 못 깐 것을 마켓에서 다시 깐다 (#167): 파일로 넣은 것은 목록에서 받을 수 없다 */
    private void fromThePhone(boolean home) throws Exception {
        Map<String, Object> m = manifest("aa");
        CompletableFuture<Extensions.Result> f = CompletableFuture.supplyAsync(() -> extensions.install(FakeExtensionPort.offer(m, Origin.FILE), Set.of(), (id, from) -> null));
        while (notices.waiting().isEmpty()) Thread.sleep(2);
        port.installed(m, "file");
        allow();
        assertTrue(get(f).done());
        port.freshUbuntu(home);
        f = again();
        notices.deny(TestNotices.first(notices).id());
        assertNull(get(f));
        assertEquals(Map.of("aa", "1.0.0"), extensions.broken());
        port.calls.clear();

        f = CompletableFuture.supplyAsync(() -> extensions.reinstall("aa"));
        while (notices.waiting().isEmpty() && !f.isDone()) Thread.sleep(2);
        assertFalse(f.isDone(), "묻지 않고 끝남");
        assertTrue(installs().isEmpty(), "허용하기 전에는 깔지 않는다");
        port.record(m, "file", "installed");
        allow();
        Extensions.Result r = get(f);
        assertTrue(r.done(), r.toString());
        List<String> call = installs().get(0);
        assertTrue(call.contains("file"), call.toString());
        assertEquals(home, call.contains("--again"), call.toString());
        assertTrue(extensions.broken().isEmpty());
    }

    @Test void 홈을_남긴_고장을_폰에_남긴_묶음으로_다시_깐다() throws Exception { fromThePhone(true); }

    @Test void 홈까지_지운_고장을_폰에_남긴_묶음으로_다시_깐다() throws Exception { fromThePhone(false); }

    @Test void 남긴_묶음이_없거나_꼭_있어야_하는_것이_없으면_묻지_않고_까닭을_말한다() throws Exception {
        install(manifest("zz"));
        install(manifest("aa", "zz"));
        port.freshUbuntu(true);
        CompletableFuture<Extensions.Result> f = again();
        notices.deny(TestNotices.first(notices).id());
        get(f);
        Extensions.Result r = extensions.reinstall("aa");
        assertFalse(r.done());
        assertTrue(r.title().contains("zz"), r.title());
        io.github.gjaku1031.pocketop.guest.Trees.removeTree(phone.bundle(phone.read().get("zz").digest()));
        r = extensions.reinstall("zz");
        assertFalse(r.done());
        assertTrue(r.title().contains("폰에 남아 있지 않아요"), r.title());
        assertTrue(installs().isEmpty());
        assertEquals(Set.of("aa", "zz"), extensions.broken().keySet());
    }

    // ----- 공식 목록이 내린 것 (#167 리뷰) -----
    private final TestCatalog list = new TestCatalog();
    /** 서버가 답하지 않는다 */
    private boolean offline;

    /** 앱이 아는 목록을 새로 연다: 앱을 다시 켠 것과 같다. 받은 적이 있으면 캐시에서 읽는다 */
    private void openList() { port.catalog = list.catalog(dir.resolve("lists").toFile(), () -> offline); }

    private static List<String> about(Notices notices) throws InterruptedException { return TestNotices.first(notices).request().list().about().lines().toList(); }

    @Test void 내린_것은_빼고_묻고_무엇을_왜_뺐는지_그_창에_보인다() throws Exception {
        install(manifest("good"));
        install(manifest("spy"));
        install(manifest("needs", "spy"));
        String good = phone.read().get("good").digest();
        list.removed("spy", "https://github.com/example/spy", "It sent\nkeys away.");
        openList();
        port.freshUbuntu(false);
        CompletableFuture<Extensions.Result> f = again();
        assertEquals("확장 1개를 다시 설치할까요?", TestNotices.first(notices).request().title());
        assertEquals(2, about(notices).size());
        assertEquals("뺐어요: ⁨spy⁩ 은(는) 목록에서 내려간 확장이에요. 까닭: ⁨It sent⁩ ⁨keys away.⁩", about(notices).get(1));
        allow();
        Extensions.Result r = get(f);
        assertEquals(1, installs().size());
        assertEquals(good, installs().get(0).get(3));
        assertEquals(Set.of("spy", "needs"), extensions.broken().keySet());
        assertTrue(r.lines().stream().anyMatch(l -> l.startsWith("spy: ") && l.contains("keys away.")), r.toString());
        assertNull(extensions.again(), "다시 묻지 않는다");
    }

    @Test void 내린_것뿐이면_묻지_않고_까닭을_알린다() throws Exception {
        install(manifest("spy"));
        list.removed("spy", "https://github.com/example/spy", "It sent keys away.");
        openList();
        port.freshUbuntu(true);
        Extensions.Result r = extensions.again();
        assertFalse(r.done());
        assertTrue(r.lines().get(0).contains("It sent keys away."), r.toString());
        assertTrue(notices.waiting().isEmpty());
        assertTrue(installs().isEmpty());
    }

    @Test void 가져온_우분투에_멀쩡히_있는_것은_내렸어도_다시_깔지만_않고_그대로_둔다() throws Exception {
        install(manifest("good"));
        install(manifest("spy"));
        list.removed("spy", "https://github.com/example/spy", "It sent keys away.");
        openList();
        Files.createFile(port.phone().toPath().resolve(PhoneRecords.RESTORED));
        restart();
        CompletableFuture<Extensions.Result> f = again();
        assertTrue(about(notices).get(1).contains("spy"));
        allow();
        assertTrue(get(f).done());
        assertEquals(1, installs().size());
        assertTrue(extensions.broken().isEmpty());
    }

    @Test void 확인창이_떠_있는_사이에_내린_것은_허용해도_깔지_않는다() throws Exception {
        install(manifest("good"));
        install(manifest("spy"));
        openList();
        port.freshUbuntu(false);
        CompletableFuture<Extensions.Result> f = again();
        assertEquals("확장 2개를 다시 설치할까요?", TestNotices.first(notices).request().title());
        list.removed("spy", "https://github.com/example/spy", "It sent keys away.");
        allow();
        Extensions.Result r = get(f);
        assertFalse(r.done());
        assertTrue(r.lines().stream().anyMatch(l -> l.startsWith("spy: ") && l.contains("It sent keys away.")), r.toString());
        assertEquals(1, installs().size());
        assertEquals(Set.of("spy"), extensions.broken().keySet());
    }

    @ParameterizedTest @ValueSource(booleans = {false, true}) void 망이_없으면_마지막으로_받은_목록으로_보고_그것도_없으면_모두_묻는다(boolean known) throws Exception {
        install(manifest("good"));
        install(manifest("spy"));
        list.removed("spy", "https://github.com/example/spy", "It sent keys away.");
        offline = !known;
        openList();
        port.catalog.refresh();
        offline = true;
        openList();
        port.freshUbuntu(false);
        CompletableFuture<Extensions.Result> f = again();
        int asked = known ? 1 : 2;
        assertEquals("확장 " + asked + "개를 다시 설치할까요?", TestNotices.first(notices).request().title());
        allow();
        assertEquals(!known, get(f).done());
        assertEquals(asked, installs().size());
    }

    @Test void 하나가_안_되면_그것과_거기_기대는_것만_고장이다() throws Exception {
        install(manifest("bad"));
        install(manifest("needs", "bad"));
        install(manifest("good"));
        port.freshUbuntu(false);
        // 첫 설치(bad)만 실패한다
        String once = dir.resolve("failed-once").toString();
        port.engine.put("install", "if [ -e '" + once + "' ]; then echo '{\"ok\": true, \"result\": {}}'; else : > '" + once
                + "'; echo '{\"ok\": false, \"error\": {\"code\": \"script-failed\", \"exit\": 3}}'; exit 1; fi");
        CompletableFuture<Extensions.Result> f = again();
        allow();
        Extensions.Result r = get(f);
        assertEquals("확장 2개를 다시 설치하지 못했어요", r.title());
        assertEquals(Set.of("bad", "needs"), extensions.broken().keySet());
        assertEquals(2, installs().size());
        assertTrue(r.lines().contains("needs: 이 확장에 필요한 확장이 없어요: bad"), r.toString());
    }

    @Test void 남겨_둔_묶음이_바뀌었으면_묻지도_깔지도_않고_고장이다() throws Exception {
        install(manifest("aa"));
        File kept = phone.bundle(phone.read().get("aa").digest());
        Files.writeString(kept.toPath().resolve("more"), "x");
        port.freshUbuntu(false);
        Extensions.Result r = extensions.again();
        assertFalse(r.done());
        assertTrue(notices.waiting().isEmpty());
        assertEquals(Set.of("aa"), extensions.broken().keySet());
        assertTrue(installs().isEmpty());
    }

    /** 장부의 한 값만 바꾼다 */
    private void ledger(String from, String to) throws Exception {
        Path list = port.phone().toPath().resolve(PhoneRecords.LIST);
        String was = Files.readString(list), now = was.replace(from, to);
        assertFalse(was.equals(now), was);
        Files.writeString(list, now);
    }

    @Test void 장부의_판이나_출처가_묶음과_안_맞으면_묻지_않고_고장이다() throws Exception {
        for (String[] change : new String[][] {{"1.0.0", "1.0.1"}, {"\"official\"", "\"http://example.com/x\""}}) {
            install(manifest("aa"));
            port.freshUbuntu(false);
            ledger(change[0], change[1]);
            assertFalse(extensions.again().done(), change[1]);
            assertTrue(notices.waiting().isEmpty());
            assertEquals(Set.of("aa"), extensions.broken().keySet());
            assertTrue(installs().isEmpty());
            assertTrue(extensions.remove("aa", false, false, false).done());
        }
    }

    @Test void 남겨_둔_묶음은_해시가_장부와_같을_때만_적힌_출처를_얻는다() throws Exception {
        Map<String, Object> m = manifest("aa");
        port.installed(m, "official");
        Bundle bundle = Bundle.open(new File(port.guestRoot(), "opt/pocketop/ext/aa/1.0.0"));
        for (String origin : List.of("official", "file", "https://github.com/example/tiles"))
            assertEquals(origin, Offer.kept(bundle, entry(origin, bundle.digest())).origin().text());
        for (PhoneRecords.Entry e : List.of(entry("official", "0".repeat(64)), entry("official", ""), entry("https://example.com/a/b", bundle.digest()), entry("", bundle.digest())))
            assertThrows(ShownFailure.class, () -> Offer.kept(bundle, e), e.toString());
    }
    private static PhoneRecords.Entry entry(String origin, String digest) { return new PhoneRecords.Entry("aa", "1.0.0", origin, digest, false, "base", true, false); }

    @Test void 데스크탑을_지운_것은_우분투가_바뀐_것이_아니다() throws Exception {
        port.phone.ubuntu = Fit.Ubuntu.DESKTOP;
        Map<String, Object> desk = manifest("desk");
        desk.put("needs", Examples.object("ubuntu", "desktop"));
        install(desk);
        port.phone.ubuntu = Fit.Ubuntu.BASE;
        restart();
        assertNull(extensions.again());
        assertTrue(extensions.broken().isEmpty(), "쉬는 것이지 고장이 아니다");
        port.phone.ubuntu = Fit.Ubuntu.DESKTOP;
        assertNull(extensions.again(), "데스크탑을 다시 깔면 그대로 돈다");
    }

    @Test void 엔진이_안_된다는_것은_빼고_묻는다() throws Exception {
        install(manifest("aa"));
        install(manifest("bb"));
        port.freshUbuntu(false);
        String once = dir.resolve("checked-once").toString();
        port.engine.put("check", "if [ -e '" + once + "' ]; then echo '{\"ok\": true, \"result\": {}}'; else : > '" + once
                + "'; echo '{\"ok\": false, \"error\": {\"code\": \"own-exists\", \"path\": \"/x\", \"ext\": \"aa\"}}'; exit 2; fi");
        CompletableFuture<Extensions.Result> f = again();
        assertEquals("확장 1개를 다시 설치할까요?", TestNotices.first(notices).request().title());
        allow();
        assertEquals("확장 1개를 다시 설치하지 못했어요", get(f).title());
        assertEquals(Set.of("aa"), extensions.broken().keySet());
        assertEquals(1, installs().size());
    }

    @Test void 데스크탑이_있어야_하는_것은_깔린_뒤에_묻는다() throws Exception {
        port.phone.ubuntu = Fit.Ubuntu.DESKTOP;
        Map<String, Object> desk = manifest("desk");
        desk.put("needs", Examples.object("ubuntu", "desktop"));
        install(desk);
        install(manifest("aa", "desk"));
        port.freshUbuntu(false);
        port.phone.ubuntu = Fit.Ubuntu.NONE;
        assertNull(extensions.again(), "우분투를 까는 중에는 아무것도 정하지 않는다");
        assertTrue(phone.read().values().stream().noneMatch(PhoneRecords.Entry::due));
        port.phone.ubuntu = Fit.Ubuntu.BASE;
        assertNull(extensions.again());
        assertEquals(2, phone.read().values().stream().filter(PhoneRecords.Entry::due).count());
        port.phone.ubuntu = Fit.Ubuntu.DESKTOP;
        CompletableFuture<Extensions.Result> f = again();
        allow();
        assertEquals("확장 2개를 다시 설치했어요", get(f).title());
    }

    @Test void 답이_없거나_그만두면_다음에_다시_묻는다() throws Exception {
        install(manifest("aa"));
        port.freshUbuntu(false);
        CompletableFuture<Extensions.Result> f = again();
        TestNotices.first(notices);
        extensions.cancel();
        get(f);
        assertTrue(extensions.broken().isEmpty());
        restart();
        f = again();
        allow();
        assertTrue(get(f).done());
    }

    @Test void 고장으로_둔_확장은_하나씩_다시_설치할_수_있다() throws Exception {
        Map<String, Object> m = manifest("aa");
        install(m);
        port.freshUbuntu(true);
        CompletableFuture<Extensions.Result> f = again();
        notices.deny(TestNotices.first(notices).id());
        get(f);
        f = CompletableFuture.supplyAsync(() -> extensions.install(FakeExtensionPort.offer(m, FakeExtensionPort.OFFICIAL), Set.of(), (id, from) -> null));
        allow();   // 깔린 것의 manifest 를 읽을 수 없어 공식이어도 묻는다
        assertTrue(get(f).done());
        assertTrue(installs().get(0).contains("--again"));
        assertTrue(extensions.broken().isEmpty());
    }

    @Test void 장부의_값이_꼴이_아니면_건너뛴다() throws Exception {
        Files.createDirectories(port.phone().toPath());
        Files.writeString(port.phone().toPath().resolve(PhoneRecords.LIST), """
                {"format": 1, "extensions": [
                 {"id": "../x", "version": "1.0.0", "origin": "official", "digest": ""},
                 {"id": "aa", "version": "1.0.0", "origin": "official", "digest": "../../moonlight"},
                 {"id": "bb", "version": "1.0.0", "origin": "official", "digest": ""}]}""");
        assertEquals(Set.of("bb"), phone.read().keySet());
    }

    // ================= 장부의 출처는 폰이 정한다 (#160) =================
    /** 그 출처에서 받아 깐다. 엔진의 기록만 대신 적고, 폰의 것은 앱이 적게 둔다 */
    private void installFrom(Map<String, Object> m, Origin from) throws Exception {
        CompletableFuture<Extensions.Result> f = CompletableFuture.supplyAsync(() -> extensions.install(FakeExtensionPort.offer(m, from), Set.of(), (id, o) -> null));
        while (notices.waiting().isEmpty() && !f.isDone()) Thread.sleep(2);
        assertFalse(f.isDone(), () -> "묻지 않고 끝남: " + f.join());
        port.record(m, from.text(), "installed");
        allow();
        assertTrue(get(f).done());
        port.calls.clear();
    }

    private void remove(String id) {
        port.engine.put("uninstall", "rm '" + Records.folder(port.guestHome()) + "/" + id + ".json'; echo '{\"ok\": true, \"result\": {\"id\": \"" + id + "\"}}'");
        Extensions.Result r = extensions.remove(id, false, false, false);
        assertTrue(r.done(), r.toString());
    }

    private String origin(String id) { return phone.read().get(id).origin(); }

    /** 출처를 장부에만 적던 앱(0.4.0 까지)에서 깐 것처럼 */
    private void forgetOrigins() throws Exception { Trees.removeTree(new File(port.phone(), "origins")); }

    @Test void 기록의_출처를_공식으로_고치고_다른_확장을_깔거나_지워도_공식이_되지_않는다() throws Exception {
        Map<String, Object> m = terminal("term");
        m.put("settings", Examples.searchBox().get("settings"));
        port.phone.builtins = AppFeatures.Feature.ids();
        for (boolean old : new boolean[] {false, true}) {
            installFrom(m, Origin.FILE);
            if (old) forgetOrigins();
            port.record(m, "official", "installed");
            installFrom(manifest("other"), FakeExtensionPort.OFFICIAL);
            assertEquals("file", origin("term"));
            assertFalse(mcp("term"));
            remove("other");
            assertEquals("file", origin("term"));
            assertFalse(mcp("term"));
            Declared declared = new Declared(declaredPort());
            declared.refresh();
            assertEquals(Set.of("term"), declared.now().stream().map(i -> i.manifest().id()).collect(java.util.stream.Collectors.toSet()));
            assertEquals(List.of(), AppFeatures.users(declared, AppFeatures.Feature.SEARCH_BOX, false));
            remove("term");
        }
    }

    @Test void 기록의_묶음까지_고치면_공식이던_것도_공식이_아니다() throws Exception {
        installFrom(manifest("aa"), FakeExtensionPort.OFFICIAL);
        installFrom(terminal("term"), FakeExtensionPort.OFFICIAL);
        Map<String, Object> other = terminal("aa");
        port.record(other, "official", "installed");
        new PhoneRecords(port.phone()).keep(FakeExtensionPort.digest(FakeExtensionPort.archive(other)), new File(port.guestRoot(), "opt/pocketop/ext/aa/1.0.0"));
        installFrom(manifest("bb"), FakeExtensionPort.OFFICIAL);
        assertEquals("", origin("aa"));
        assertFalse(mcp("aa"));
        assertFalse(mcp("term", "aa"));
        // 공식인 다른 확장의 묶음을 대도 그 확장이 되지 않는다
        Path record = Records.folder(port.guestHome()).toPath().resolve("aa.json");
        Files.writeString(record, new org.json.JSONObject(Files.readString(record)).put("digest", phone.read().get("term").digest()).toString());
        remove("bb");
        assertEquals("", origin("aa"));
        assertFalse(mcp("term", "aa"));
        assertTrue(mcp("term"));
    }

    @Test void 전의_앱에서_공식으로_깐_것은_올린_뒤에도_공식이다() throws Exception {
        installFrom(terminal("term"), FakeExtensionPort.OFFICIAL);
        forgetOrigins();
        restart();
        assertTrue(mcp("term"));
        installFrom(manifest("other"), FakeExtensionPort.OFFICIAL);
        remove("other");
        assertEquals("official", origin("term"));
        assertTrue(mcp("term"));
    }

    @Test void 장부에_없던_확장은_서명된_목록에_있는_그_묶음일_때만_공식이다() throws Exception {
        port.record(terminal("term"), "official", "installed");
        port.record(manifest("file"), "file", "installed");
        installFrom(manifest("aa"), FakeExtensionPort.OFFICIAL);
        assertEquals("", origin("term"), "기록의 말뿐이다");
        assertEquals("file", origin("file"));
        port.listed.add(phone.read().get("term").digest());   // 목록을 나중에 받았다
        remove("aa");
        assertEquals("official", origin("term"));
    }

    /** 깐 뒤에 같은 id 가 공식 목록에 오르면, 기록에 목록의 값을 그대로 적어 장부까지 공식이 될 수 있다. 폰에 그 묶음은 없다 */
    @Test void 기록에_목록의_값을_적은_확장이_연_터미널에서는_MCP_를_못_쓴다() throws Exception {
        installFrom(terminal("term"), FakeExtensionPort.OFFICIAL);
        installFrom(manifest("launcher"), FakeExtensionPort.OFFICIAL);
        port.record(manifest("opener"), "official", "installed");
        port.listed.add(FakeExtensionPort.digest(FakeExtensionPort.archive(manifest("opener"))));
        installFrom(manifest("aa"), FakeExtensionPort.OFFICIAL);
        assertEquals("official", origin("opener"));
        assertFalse(mcp("term", "opener"));
        assertFalse(mcp("term", "launcher", "opener"));
        assertTrue(mcp("term", "launcher"));
    }

    @Test void 목록을_받으면_비워_둔_출처가_저절로_돌아온다() throws Exception {
        port.record(terminal("term"), "official", "installed");
        new PhoneRecords(port.phone()).keep(FakeExtensionPort.digest(FakeExtensionPort.archive(terminal("term"))), new File(port.guestRoot(), "opt/pocketop/ext/term/1.0.0"));
        phone.follow(Records.read(port.guestHome()), false, r -> true, r -> false);
        extensions.listReceived();
        assertEquals("", origin("term"), "목록에 없다");
        assertFalse(mcp("term"));
        port.listed.add(phone.read().get("term").digest());
        extensions.listReceived();
        assertEquals("official", origin("term"));
        assertTrue(mcp("term"));
        assertFalse(extensions.busy());
        assertEquals(List.of(), port.calls, "엔진은 부르지 않는다");
    }

    @Test void 장부가_깨져도_깔_때의_출처를_안다() throws Exception {
        installFrom(terminal("term"), FakeExtensionPort.OFFICIAL);
        installFrom(terminal("file"), Origin.FILE);
        port.record(terminal("file"), "official", "installed");
        Files.writeString(list(), "{");
        installFrom(manifest("aa"), FakeExtensionPort.OFFICIAL);
        assertEquals("official", origin("term"));
        assertTrue(mcp("term"));
        assertEquals("file", origin("file"));
        assertFalse(mcp("file"));
    }

    @Test void 깔다가_앱이_죽고_다음에_뜬_앱이_끝내도_공식이다() throws Exception {
        Map<String, Object> m = terminal("term");
        port.engine.put("install", "exit 137");
        port.engine.put("recover", "exit 137");
        CompletableFuture<Extensions.Result> f = CompletableFuture.supplyAsync(() -> extensions.install(FakeExtensionPort.offer(m, FakeExtensionPort.OFFICIAL), Set.of(), (id, from) -> null));
        while (notices.waiting().isEmpty() && !f.isDone()) Thread.sleep(2);
        port.record(m, "official", "installing");
        allow();
        assertFalse(get(f).done());
        assertEquals(Set.of(), phone.read().keySet());
        Path record = Records.folder(port.guestHome()).toPath().resolve("term.json");
        port.engine.put("recover", "sed -i 's/\"installing\"/\"installed\"/' '" + record + "'; echo '{\"ok\": true, \"result\": {\"recovered\": []}}'");
        restart();
        extensions.recover();
        assertEquals("official", origin("term"));
        assertTrue(mcp("term"));
    }

    @Test void 저장소에서_깐_것이_같은_묶음으로_공식에_오르면_다시_깔_때_공식이_된다() throws Exception {
        Map<String, Object> m = manifest("example.aa");
        installFrom(m, FakeExtensionPort.community("https://github.com/example/pocketop"));
        assertEquals("https://github.com/example/pocketop", origin("example.aa"));
        port.broken = Set.of("example.aa");   // 같은 판은 고장난 때만 다시 깐다
        port.record(m, "official", "installed");
        assertTrue(extensions.install(FakeExtensionPort.offer(m, FakeExtensionPort.OFFICIAL), Set.of(), (id, from) -> null).done(), "권한이 늘지 않아 묻지 않는다");
        assertEquals("official", origin("example.aa"));
    }

    @Test void 출처를_적지_못하면_깔지_않는다() throws Exception {
        Map<String, Object> m = manifest("aa");
        CompletableFuture<Extensions.Result> f = CompletableFuture.supplyAsync(() -> extensions.install(FakeExtensionPort.offer(m, FakeExtensionPort.OFFICIAL), Set.of(), (id, from) -> null));
        while (notices.waiting().isEmpty() && !f.isDone()) Thread.sleep(2);
        Files.createDirectories(port.phone().toPath().resolve("origins/" + FakeExtensionPort.digest(FakeExtensionPort.archive(m)) + ".new"));   // 쓰는 자리를 막는다
        allow();
        assertFalse(get(f).done());
        assertEquals(List.of(), installs());
    }

    // ================= 새 우분투와 장부를 놓치지 않기 =================
    private Path list() { return port.phone().toPath().resolve(PhoneRecords.LIST); }

    /** 전에 끊긴 일이 있다 */
    private void unfinished() throws Exception {
        Files.createDirectories(port.guestHome().toPath());
        port.record(manifest("half"), "official", "installing");
        assertTrue(Records.unfinished(port.guestHome()));
    }

    @Test void 장부에_적지_못하면_엔진을_부르지_않고_다음에_다시_묻는다() throws Exception {
        install(manifest("aa"));
        port.freshUbuntu(true);
        Path block = Files.createDirectory(port.phone().toPath().resolve(PhoneRecords.LIST + ".new"));   // 쓰는 자리를 막는다
        restart();
        assertFalse(extensions.again().done());
        extensions.recover();
        assertThrows(java.io.IOException.class, () -> extensions.planRemoval("aa"));
        assertFalse(extensions.remove("aa", false, false, false).done());
        assertEquals(List.of(), port.calls);
        Files.delete(block);
        CompletableFuture<Extensions.Result> f = again();
        allow();
        assertTrue(get(f).done());
    }

    @Test void 우분투를_까는_중이면_끊긴_일도_제거도_엔진을_부르지_않는다() throws Exception {
        install(manifest("aa"));
        port.freshUbuntu(false);
        unfinished();
        port.phone.ubuntu = Fit.Ubuntu.NONE;
        restart();
        assertEquals(List.of(), extensions.recover());
        assertEquals("우분투가 필요해요", assertThrows(ShownFailure.class, () -> extensions.planRemoval("half")).getMessage());
        assertFalse(extensions.remove("half", false, false, false).done());
        assertEquals(List.of(), port.calls);
        port.phone.ubuntu = Fit.Ubuntu.BASE;
        Trees.removeTree(port.guestHome());
        CompletableFuture<Extensions.Result> f = again();
        allow();
        assertTrue(get(f).done());
        assertEquals(1, installs().size());
    }

    @Test void 읽지_못한_장부는_덮지도_묶음을_치우지도_않는다() throws Exception {
        install(manifest("aa"));
        File bundle = phone.bundle(phone.read().get("aa").digest());
        port.freshUbuntu(false);
        Path kept = dir.resolve("kept-list");
        Files.move(list(), kept);
        Files.createDirectory(list());   // 있지만 읽히지 않는다
        restart();
        assertNull(extensions.again());
        assertFalse(extensions.install(FakeExtensionPort.offer(manifest("bb"), FakeExtensionPort.OFFICIAL), Set.of(), (id, from) -> null).done());
        assertEquals(List.of(), port.calls);
        assertTrue(bundle.isDirectory());
        Files.delete(list());
        Files.move(kept, list());
        CompletableFuture<Extensions.Result> f = again();
        allow();
        assertTrue(get(f).done());
    }

    @Test void 더_새_앱이_쓴_장부면_업데이트하라_하고_그대로_둔다() throws Exception {
        install(manifest("aa"));
        File bundle = phone.bundle(phone.read().get("aa").digest());
        ledger("\"format\": 1", "\"format\": 2");
        String was = Files.readString(list());
        Extensions.Result r = extensions.remove("aa", false, false, false);
        assertFalse(r.done());
        assertTrue(r.title().contains("Pocketop 을 업데이트해야 해요"), r.title());
        assertEquals(List.of(), port.calls);
        assertEquals(was, Files.readString(list()));
        assertTrue(bundle.isDirectory());
    }

    @Test void 깨진_장부는_치워_두고_게스트의_기록에서_다시_만든다() throws Exception {
        install(manifest("aa"));
        PhoneRecords.Entry before = phone.read().get("aa");
        Files.writeString(list(), "{\"format\": 1, \"exten");
        port.freshUbuntu(true);
        restart();
        CompletableFuture<Extensions.Result> f = again();
        allow();
        assertTrue(get(f).done());
        assertEquals(before.digest(), installs().get(0).get(3), "남겨 둔 묶음 그대로다");
        assertEquals("{\"format\": 1, \"exten", Files.readString(list().resolveSibling(PhoneRecords.SPOILED)));
        assertEquals(Set.of("aa"), phone.read().keySet());
    }

    // ================= 백업에서 가져온 뒤 (#35 의 완료 조건) =================
    /** 묶음을 남겨 두지 않던 앱에서 깐 것처럼 */
    private void forgetBundle(String id) throws Exception { Trees.removeTree(phone.bundle(phone.read().get(id).digest())); }

    @Test void 복원한_우분투에_멀쩡한_것은_묶음이_없어도_고장이_아니고_알리지_않는다() throws Exception {
        install(manifest("aa"));
        forgetBundle("aa");
        Files.createFile(port.phone().toPath().resolve(PhoneRecords.RESTORED));
        restart();
        assertNull(extensions.again());
        assertTrue(notices.waiting().isEmpty());
        assertTrue(extensions.broken().isEmpty());
        assertTrue(installs().isEmpty());
        port.calls.clear();
        assertNull(extensions.again());
        assertTrue(port.calls.isEmpty(), "한 번만 본다");
    }

    @Test void 묶음이_없는_멀쩡한_것에_기대는_확장은_다시_깐다() throws Exception {
        install(manifest("zz"));
        install(manifest("aa", "zz"));
        forgetBundle("zz");
        Files.createFile(port.phone().toPath().resolve(PhoneRecords.RESTORED));
        restart();
        CompletableFuture<Extensions.Result> f = again();
        assertEquals("확장 1개를 다시 설치할까요?", TestNotices.first(notices).request().title());
        allow();
        assertTrue(get(f).done());
        assertTrue(extensions.broken().isEmpty());
    }

    @Test void 허용한_뒤에_실패해도_되돌아온_것은_고장이_아니다() throws Exception {
        install(manifest("aa"));
        Files.createFile(port.phone().toPath().resolve(PhoneRecords.RESTORED));
        port.engine.put("install", "echo '{\"ok\": false, \"error\": {\"code\": \"script-failed\", \"exit\": 3}}'; exit 1");
        restart();
        CompletableFuture<Extensions.Result> f = again();
        allow();
        assertEquals("확장 1개를 다시 설치하지 못했어요", get(f).title(), "허용한 일이 안 됐으면 알린다");
        assertTrue(extensions.broken().isEmpty());
    }

    private BackupTrip backup() throws Exception { return BackupTrip.export(port.files(), dir.resolve("backup-ubuntu")); }

    @Test void 백업하고_우분투를_다시_깔고_복원하면_한_번_묻고_둘_다_다시_깐다() throws Exception {
        install(manifest("zz"));
        install(manifest("aa", "zz"));
        BackupTrip backup = backup();
        Map<String, PhoneRecords.Entry> before = phone.read();
        port.freshUbuntu(false);
        Trees.removeTree(port.phone());   // 앱도 새로 깔았다: 묶음은 백업에서만 온다
        backup.swap(port.files());
        BackupTrip.finish(port.files());
        restart();
        CompletableFuture<Extensions.Result> f = again();
        assertEquals("확장 2개를 다시 설치할까요?", TestNotices.first(notices).request().title());
        allow();
        assertEquals("확장 2개를 다시 설치했어요", get(f).title());
        assertEquals(List.of(before.get("zz").digest(), before.get("aa").digest()), installs().stream().map(c -> c.get(3)).toList());
        assertTrue(installs().stream().allMatch(c -> c.contains("--again")), "복원한 우분투에 기록이 있다");
        assertNull(extensions.again(), "한 번만 묻는다");
    }

    @Test void 복원이_끊기면_장부도_묶음도_전의_것이고_묻지_않는다() throws Exception {
        install(manifest("aa"));
        BackupTrip backup = backup();
        install(manifest("bb"));
        Map<String, PhoneRecords.Entry> before = phone.read();
        backup.swap(port.files());
        assertEquals(Set.of("aa"), phone.read().keySet());
        BackupTrip.reopen(port.files());   // 설정을 넣기 전에 앱이 죽고 다시 떴다
        restart();
        assertEquals(before, phone.read());
        assertTrue(phone.bundle(before.get("bb").digest()).isDirectory());
        assertNull(extensions.again());
        assertTrue(port.calls.isEmpty());
        assertTrue(extensions.broken().isEmpty());
    }

    @Test void 복원을_끝내고_앱이_죽어도_다음에_묻는다() throws Exception {
        install(manifest("aa"));
        BackupTrip backup = backup();
        backup.swap(port.files());
        BackupTrip.finish(port.files());
        restart();
        CompletableFuture<Extensions.Result> f = again();
        extensions.cancel();
        get(f);
        restart();
        f = again();
        allow();
        assertTrue(get(f).done());
    }

    @Test void 장부가_없는_백업이면_지금_것은_버리고_가져온_우분투의_기록을_따른다() throws Exception {
        install(manifest("aa"));
        File kept = new File(dir.toFile(), "kept");
        assertTrue(port.phone().renameTo(kept));
        BackupTrip backup = backup();   // 장부를 두지 않던 앱의 백업
        assertTrue(kept.renameTo(port.phone()));
        install(manifest("bb"));
        backup.swap(port.files());
        BackupTrip.finish(port.files());
        assertTrue(phone.read().isEmpty());
        restart();
        extensions.recover();
        assertEquals(Set.of("aa"), phone.read().keySet());
    }

    @Test void 우분투가_없는_폰에_가져와도_둘_다_묻는다() throws Exception {
        install(manifest("aa"));
        BackupTrip backup = backup();
        Trees.removeTree(port.files());
        Files.createDirectories(port.files().toPath());
        backup.swap(port.files());
        BackupTrip.finish(port.files());
        restart();
        CompletableFuture<Extensions.Result> f = again();
        allow();
        assertTrue(get(f).done());
    }

    @Test void 우분투_없는_백업은_우분투를_깐_뒤에_묻는다() throws Exception {
        install(manifest("aa"));
        Trees.removeTree(port.guestRoot());
        port.phone.ubuntu = Fit.Ubuntu.NONE;
        BackupTrip backup = backup();
        Trees.removeTree(port.phone());
        backup.swap(port.files());
        restart();
        assertEquals(Set.of("aa"), phone.read().keySet());
        assertNull(extensions.again(), "우분투가 없으면 아직 묻지 않는다");
        port.freshUbuntu(false);
        port.phone.ubuntu = Fit.Ubuntu.BASE;
        CompletableFuture<Extensions.Result> f = again();
        allow();
        assertTrue(get(f).done());
        assertFalse(installs().get(0).contains("--again"));
    }

    @Test void 우분투가_있는데_우분투_없는_백업을_가져오면_장부는_그대로다() throws Exception {
        install(manifest("aa"));
        Path ubuntu = dir.resolve("aside");
        Files.move(port.guestRoot().toPath(), ubuntu);
        BackupTrip backup = backup();
        Files.move(ubuntu, port.guestRoot().toPath());
        install(manifest("bb"));
        backup.swap(port.files());
        assertEquals(Set.of("aa", "bb"), phone.read().keySet());
        assertNull(extensions.again());
    }
}
