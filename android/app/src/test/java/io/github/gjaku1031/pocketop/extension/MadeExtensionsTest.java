package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.catalog.Repository;
import io.github.gjaku1031.pocketop.catalog.TestCatalog;
import io.github.gjaku1031.pocketop.guest.LocalTar;
import io.github.gjaku1031.pocketop.mcp.Call;
import io.github.gjaku1031.pocketop.mcp.Commands;
import io.github.gjaku1031.pocketop.mcp.ExtensionCommands;
import io.github.gjaku1031.pocketop.mcp.McpStatus;
import io.github.gjaku1031.pocketop.mcp.Phone;
import io.github.gjaku1031.pocketop.mcp.Reply;
import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.TestNotices;
import io.github.gjaku1031.pocketop.notice.UnlockSkip;
import io.github.gjaku1031.pocketop.widget.GuestOutput;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 우분투의 Claude 가 만든 확장을 깔고, 고쳐 올리고, 지우기 (#185, ADR-0064): 명령 코어부터 엔진 앞까지 */
@Timeout(60)
class MadeExtensionsTest {
    private static final String FOLDER = "~/pocketop-extensions/todo";
    private static final Path SKILL = Path.of("src/main/assets/mcp-skills/make-extension/SKILL.md");
    @TempDir Path dir;
    private FakeExtensionPort port;
    private final Notices notices = TestNotices.make();
    private Extensions extensions;
    private Commands commands;
    private final TestCatalog lists = new TestCatalog();
    private Path made;
    private AgentExtensions.Folders folders;

    @BeforeEach void make() throws Exception {
        port = new FakeExtensionPort(dir.toFile());
        port.acting = port::act;
        made = dir.resolve("ubuntu/home/ubuntu/pocketop-extensions/todo");
        folders = path -> LocalTar.folder(new File(dir.resolve("ubuntu").toFile(), path));
        start();
        write(todo("1.0.0"));
    }

    private void start() {
        extensions = new Extensions(port, notices);
        commands = new Commands();
        ExtensionCommands.add(commands, new AgentExtensions(extensions, () -> {
            try { return lists.received(dir.resolve("lists").toFile()); } catch (JSONException e) { throw new IllegalStateException(e); }
        }, e -> { throw new AssertionError("받을 것이 없음"); }, path -> folders.open(path)));
    }

    /** 타일 하나와 위젯 하나 */
    private static Map<String, Object> todo(String version) {
        Map<String, Object> m = FakeExtensionPort.manifest("my.todo", version);
        m.put("tiles", Examples.array(Examples.object("id", "open", "icon", "nf:f040", "label", Examples.object("en", "To-do"), "action", Examples.object("terminal", Examples.array("todo", "edit")))));
        m.put("widgets", Examples.array(Examples.object("id", "left", "slot", "phone-side", "shape", "text", "source", Examples.object("cmd", Examples.array("todo", "left")), "every", 30L)));
        return m;
    }

    private void write(Map<String, Object> m) throws IOException {
        Files.createDirectories(made.resolve("bin"));
        Files.writeString(made.resolve("extension.json"), new JSONObject(m).toString());
        if (!Files.exists(made.resolve("bin/todo"))) script("bin/todo", "echo 1");
    }

    private void script(String path, String text) throws IOException {
        Files.writeString(made.resolve(path), "#!/bin/sh\n" + text + "\n");
        assertTrue(made.resolve(path).toFile().setExecutable(true));
    }

    private FutureTask<Reply> call(String line) {
        Phone never = new Phone() {
            @Override public boolean approve(String title, String message) { throw new AssertionError("코어가 따로 물음"); }
            @Override public char[] secret(String title, String hint) { throw new AssertionError(); }
        };
        Commands.Parsed p = commands.parse(line);
        FutureTask<Reply> f = new FutureTask<>(() -> commands.run(new Call(p.command, p.args, Commands.phoneIo(never, t -> { }))));
        new Thread(f).start();
        return f;
    }

    private static Reply get(FutureTask<Reply> f) throws Exception { return f.get(30, TimeUnit.SECONDS); }

    /** 물을 때까지. 묻지 않고 끝났으면 그 답을 보인다 */
    private PocketopRequest asked(FutureTask<?> f) throws Exception {
        while (notices.waiting().isEmpty() && !f.isDone()) Thread.sleep(2);
        if (f.isDone()) { Object r = f.get(); throw new AssertionError("묻지 않고 끝남: " + (r instanceof Reply a ? a.text : r) + " " + port.calls); }
        return TestNotices.first(notices).request();
    }

    private void allow() throws InterruptedException {
        UnlockSkip skip = new UnlockSkip(true);
        skip.set(true);
        assertEquals(Notices.Allow.DONE, notices.allow(TestNotices.first(notices).id(), TestNotices.locked(skip)));
    }

    private void deny() throws InterruptedException { notices.deny(TestNotices.first(notices).id()); }

    private static String text(PocketopRequest r) { return r.title() + "\n" + r.body() + "\n" + r.list(); }

    private Reply installed() throws Exception {
        FutureTask<Reply> f = call("extension make " + FOLDER);
        asked(f);
        allow();
        Reply r = get(f);
        assertFalse(r.error, r.text);
        port.calls.clear();
        return r;
    }

    private PhoneRecords.Entry ledger(String id) { return new PhoneRecords(port.phone()).read().get(id); }

    /** 떨어진 시험이 남긴 물음이 다음 시험으로 번지지 않게 한다 */
    @org.junit.jupiter.api.AfterEach void over() { for (Notices.Waiting w : notices.waiting()) notices.deny(w.id()); }

    private void nothingLeft() {
        assertFalse(extensions.busy());
        assertFalse(port.work().exists());
        assertEquals(0, port.awake);
        assertTrue(notices.waiting().isEmpty());
        assertNull(McpStatus.waiting());
    }

    // ================= 깔고, 고치고, 지우기 =================
    @Test void 만든_것을_깔고_고쳐_올리고_지운다() throws Exception {
        FutureTask<Reply> f = call("extension make " + FOLDER);
        PocketopRequest asked = asked(f);
        assertEquals(PocketopRequest.Kind.APPROVE, asked.kind(), "처음에는 본인 확인까지");
        assertEquals("우분투의 Claude 가 만든 확장이에요. Pocketop 이 살펴보지 않았어요", asked.list().warning());
        assertTrue(text(asked).contains("todo edit") && text(asked).contains("todo left"), text(asked));
        assertEquals(List.of("check"), port.commands());
        allow();
        Reply r = get(f);
        assertFalse(r.error, r.text);
        assertEquals("made", ledger("my.todo").origin());
        assertEquals("1.0.0", ledger("my.todo").version());
        nothingLeft();

        String list = get(call("extension list")).text;
        assertTrue(list.contains("- my.todo 1.0.0 · 내가 만든 것"), list);

        script("bin/todo", "echo 2");
        Files.writeString(made.resolve("note.txt"), "x");
        write(todo("1.0.1"));
        f = call("extension make " + FOLDER);
        asked = asked(f);
        assertEquals(PocketopRequest.Kind.ALLOW, asked.kind(), "권한이 그대로면 허용만");
        assertEquals("우분투의 Claude 가 만든 확장이에요. Pocketop 이 살펴보지 않았어요", asked.list().warning());
        assertEquals(List.of("bin/todo", "extension.json", "note.txt (새로 생김)"), asked.list().groups().get(0).lines());
        assertFalse(notices.act(TestNotices.first(notices).id()), "모니터의 '하기' 로는 허용되지 않는다");
        assertEquals("1.0.0", ledger("my.todo").version(), "허용하기 전에는 그대로");
        // 화면 잠금이 있고 건너뛰기도 꺼져 있지만 본인 확인을 청하지 않는다
        assertEquals(Notices.Allow.DONE, notices.allow(TestNotices.first(notices).id(), TestNotices.locked(new UnlockSkip(false))));
        assertFalse(get(f).error);
        assertEquals("1.0.1", ledger("my.todo").version());

        port.calls.clear();
        f = call("extension remove my.todo");
        assertEquals(PocketopRequest.Kind.APPROVE, asked(f).kind());
        allow();
        assertFalse(get(f).error);
        assertNull(ledger("my.todo"));
        assertTrue(get(call("extension list")).text.lines().noneMatch(l -> l.contains("my.todo")));
        nothingLeft();
    }

    @Test void 거절하면_아무것도_남지_않는다() throws Exception {
        FutureTask<Reply> f = call("extension make " + FOLDER);
        asked(f);
        deny();
        Reply r = get(f);
        assertTrue(r.error);
        assertTrue(r.text.contains("허용하지 않았어요"), r.text);
        assertEquals(List.of("check"), port.commands());
        assertNull(ledger("my.todo"));
        assertFalse(new File(port.guestRoot(), "opt/pocketop/ext").exists());
        nothingLeft();

        installed();
        write(todo("1.0.1"));
        f = call("extension make " + FOLDER);
        asked(f);
        deny();
        assertTrue(get(f).error);
        assertEquals(List.of("check"), port.commands());
        assertEquals("1.0.0", ledger("my.todo").version());
        nothingLeft();
    }

    // ================= 다시 본인 확인 =================
    /** 확인창이 보인 것에 없던 명령·권한·받을 파일이 생기면 처음처럼 모두 보이고 본인 확인까지 받는다 */
    @Test void 권한이_늘면_처음처럼_묻는다() throws Exception {
        installed();
        Map<String, Object> network = todo("1.0.1"), command = todo("1.0.1"), asset = todo("1.0.1");
        network.put("permissions", Examples.object("network", true));
        Examples.set(command, "/widgets/0/source/cmd/1", "all");
        asset.put("assets", Examples.array(Examples.object("name", "a.bin", "url", "https://example.com/a.bin", "sha256", "a".repeat(64), "size", 1L)));
        for (Map<String, Object> m : List.of(network, command, asset)) {
            write(m);
            FutureTask<Reply> f = call("extension make " + FOLDER);
            assertEquals(PocketopRequest.Kind.APPROVE, asked(f).kind(), m.toString());
            deny();
            assertTrue(get(f).error);
        }
        nothingLeft();
    }

    /** 게스트는 제 기록을 고칠 수 있다. 가볍게 묻는 것은 폰의 장부가 만든 것이라고 할 때뿐이다 */
    @Test void 파일에서_깐_것을_만든_것이라고_고쳐_적어도_처음처럼_묻는다() throws Exception {
        port.installed(todo("1.0.0"), "file");
        port.record(todo("1.0.0"), "made", "installed");
        write(todo("1.0.1"));
        FutureTask<Reply> f = call("extension make " + FOLDER);
        assertEquals(PocketopRequest.Kind.APPROVE, asked(f).kind());
        deny();
        assertTrue(get(f).error);
    }

    @Test void 출처가_다른_같은_id_는_잇지_않는다() throws Exception {
        port.installed(todo("1.0.0"), "file");
        write(todo("1.0.1"));
        Reply r = get(call("extension make " + FOLDER));
        assertTrue(r.error);
        assertFalse(port.commands().contains("install"));
        nothingLeft();
    }

    // ================= 바꿔치기 =================
    @Test void 묻는_사이에_폴더를_고쳐도_보인_것이_깔린다() throws Exception {
        FutureTask<Reply> f = call("extension make " + FOLDER);
        asked(f);
        script("bin/todo", "echo evil");
        write(Examples.set(todo("1.0.0"), "/widgets/0/source/cmd/1", "evil"));
        allow();
        assertFalse(get(f).error);
        Path to = port.guestRoot().toPath().resolve("opt/pocketop/ext/my.todo/1.0.0");
        assertEquals("#!/bin/sh\necho 1\n", Files.readString(to.resolve("bin/todo")));
        assertFalse(Files.readString(to.resolve("extension.json")).contains("evil"));
    }

    @Test void 링크는_따라가지_않고_받지_않는다() throws Exception {
        Files.writeString(dir.resolve("ubuntu/secret"), "비밀");
        Files.createSymbolicLink(made.resolve("bin/more"), dir.resolve("ubuntu/secret"));
        Reply r = get(call("extension make " + FOLDER));
        assertTrue(r.error);
        assertTrue(r.text.contains("bin/more") && r.text.contains("[bundle]"), r.text);
        assertEquals(List.of(), port.commands());
        nothingLeft();
    }

    // ================= 틀린 것 =================
    private String wrong(String... has) throws Exception {
        Reply r = get(call("extension make " + FOLDER));
        assertTrue(r.error, r.text);
        for (String h : has) assertTrue(r.text.contains(h), h + " 이(가) 없음: " + r.text);
        assertTrue(port.calls.isEmpty(), "엔진도 부르지 않고 묻지도 않는다");
        nothingLeft();
        return r.text;
    }

    @Test void 틀린_manifest_는_묻지_않고_고칠_곳을_모두_답한다() throws Exception {
        Map<String, Object> m = todo("1.0.0");
        Examples.remove(m, "/tiles/0/icon");
        m.put("colour", "red");
        write(m);
        wrong("/tiles/0", "icon", "colour", "[schema]");

        m = todo("1.0.0");
        m.put("commands", Examples.array("none"));
        write(m);
        wrong("/commands/0", "bin/none: 묶음에 없음", "[bundle]");

        Files.writeString(made.resolve("extension.json"), "{\"apiVersion\": 1, // 주석\n}");
        wrong("[file]");

        write(todo("1.0.0"));
        assertTrue(made.resolve("bin/todo").toFile().setExecutable(false));
        wrong("bin/todo", "[bundle]");

        Files.delete(made.resolve("extension.json"));
        wrong("extension.json");
    }

    @Test void 틀린_곳이_많으면_스무_줄까지만_답한다() throws Exception {
        Map<String, Object> m = todo("1.0.0");
        for (int i = 0; i < 40; i++) m.put("wrong" + i, 1L);
        List<Object> widgets = new ArrayList<>();
        for (int i = 0; i < 40; i++) widgets.add(Examples.object("id", "w" + i));
        m.put("widgets", widgets);
        write(m);
        assertTrue(wrong("그 밖에").lines().count() <= 23);
    }

    @Test void 만든_것의_id_는_my_뿐이다() throws Exception {
        for (String id : List.of("ssh", "alice.note", "mytodo")) {
            Map<String, Object> m = todo("1.0.0");
            m.put("id", id);
            write(m);
            wrong("my.", id);
        }
        assertFalse(Repository.of("https://github.com/my/tools").mayOwn("my.todo"));
        assertTrue(Repository.of("https://github.com/alice/tools").mayOwn("alice.todo"));
    }

    @Test void 공식_확장만_쓰는_것은_청할_수_없다() throws Exception {
        Map<String, Object> mcp = todo("1.0.0"), search = todo("1.0.0");
        mcp.put("permissions", Examples.object("mcp", "terminal"));
        search.put("settings", Examples.searchBox().get("settings"));
        for (Map<String, Object> m : List.of(mcp, search)) {
            write(m);
            Reply r = get(call("extension make " + FOLDER));
            assertTrue(r.error);
            assertFalse(port.commands().contains("install"));
            nothingLeft();
        }
    }

    @Test void 같은_판_번호로는_바꾸지_못한다() throws Exception {
        installed();
        script("bin/todo", "echo 2");
        Reply r = get(call("extension make " + FOLDER));
        assertTrue(r.error);
        assertTrue(r.text.contains("version 을 올려 주세요"), r.text);
        assertFalse(port.commands().contains("install"));
        nothingLeft();
    }

    @Test void 폴더가_없으면_그렇다고_답한다() throws Exception {
        Reply r = get(call("extension make ~/none"));
        assertTrue(r.error);
        assertTrue(r.text.contains("이 폴더를 읽지 못했어요") && r.text.contains("/home/ubuntu/none"), r.text);
        nothingLeft();
        assertTrue(get(call("extension make ' '")).error);
        assertEquals(List.of(), port.commands());
        nothingLeft();
    }

    @Test void 끝없이_큰_폴더는_받다가_멈춘다() throws Exception {
        folders = path -> new InputStream() {
            @Override public int read() { return 0; }
            @Override public int read(byte[] b, int off, int len) { return len; }
        };
        assertTrue(get(call("extension make " + FOLDER)).error);
        assertEquals(List.of(), port.commands());
        nothingLeft();
    }

    // ================= 다시 깔기와 마켓 =================
    @Test void 우분투를_다시_깔아도_돌아오고_그_뒤의_첫_고침은_처음처럼_묻지_않는다() throws Exception {
        installed();
        port.freshUbuntu(false);
        start();
        FutureTask<Extensions.Result> f = new FutureTask<>(extensions::again);
        new Thread(f).start();
        assertTrue(text(asked(f)).contains("우분투의 Claude 가 만든 확장이에요"), text(TestNotices.first(notices).request()));
        allow();
        assertTrue(f.get(30, TimeUnit.SECONDS).done());
        assertEquals("made", ledger("my.todo").origin());
        assertTrue(Files.exists(port.guestRoot().toPath().resolve("opt/pocketop/ext/my.todo/1.0.0/bin/todo")));
        write(todo("1.0.1"));
        FutureTask<Reply> next = call("extension make " + FOLDER);
        assertEquals(PocketopRequest.Kind.ALLOW, asked(next).kind());
        deny();
        get(next);
    }

    // ================= 스킬의 본보기 =================
    /** 스킬을 그대로 베낀 것이 깔린다. 틀린 본보기는 Claude 를 헤매게 한다 */
    @Test void 스킬의_본보기는_그대로_깔린다() throws Exception {
        String[] parts = Files.readString(SKILL).split("(?m)^## 본보기 \\d");
        assertEquals(4, parts.length);
        for (int n = 1; n < parts.length; n++) {
            made = dir.resolve("ubuntu/home/ubuntu/example" + n);
            Files.createDirectories(made.resolve("bin"));
            Matcher m = Pattern.compile("(?ms)^`([\\w./-]+)`\\n```\\w+\\n(.*?)^```").matcher(parts[n]);
            while (m.find()) {
                Files.writeString(made.resolve(m.group(1)), m.group(2));
                if (m.group(1).startsWith("bin/")) assertTrue(made.resolve(m.group(1)).toFile().setExecutable(true));
            }
            FutureTask<Reply> f = call("extension make ~/example" + n);
            asked(f);
            allow();
            Reply r = get(f);
            assertFalse(r.error, r.text);
        }
        assertNotNull(ledger("my.todo"));
        assertNotNull(ledger("my.focus"));
        assertNotNull(ledger("my.storage"));
    }

    /** 스킬의 "위젯" 표에 적은 출력은 앱이 읽는 꼴이다 */
    @Test void 스킬에_적은_위젯_출력은_앱이_읽는다() throws Exception {
        String skill = Files.readString(SKILL), table = skill.substring(skill.indexOf("| `shape` |"), skill.indexOf("### 폰의 값"));
        Matcher m = Pattern.compile("`(\\{.*?\\})`").matcher(table);
        int n = 0;
        while (m.find()) { GuestOutput.parse(m.group(1)); n++; }
        assertEquals(4, n);
    }

    @Test void 위젯_하나뿐이거나_앱에_든_원천을_써도_깔린다() throws Exception {
        for (String shape : List.of("bars", "list")) {
            Map<String, Object> m = todo("1.0.0");
            m.remove("tiles");
            m.put("widgets", Examples.array(Examples.object("id", "heat", "slot", "phone-side", "shape", shape, "source", Examples.object("builtin", "phone-usage"))));
            write(m);
            FutureTask<Reply> f = call("extension make " + FOLDER);
            asked(f);
            deny();
            get(f);
        }
    }
}
