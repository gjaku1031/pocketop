package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.*;

import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.Outcome;
import io.github.gjaku1031.pocketop.notice.TestNotices;
import io.github.gjaku1031.pocketop.notice.UnlockSkip;
import io.github.gjaku1031.pocketop.text.TestTexts;

import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;

/** 확장의 부탁 (#70, ADR-0048) */
@Timeout(20)
class AsksTest {
    private static final class Phone implements Asks.Port {
        final Map<String, String> names = new HashMap<>(Map.of("example.a", "Alpha", "example.b", "Beta"));
        final TreeSet<String> blocked = new TreeSet<>(), muted = new TreeSet<>();
        final List<ExtensionAlerts.Alert> alerts = new ArrayList<>();
        final List<String> toasts = new ArrayList<>(), shared = new ArrayList<>();
        boolean on = true, shares = true;
        @Override public String name(String id) { return names.get(id); }
        @Override public boolean on() { return on; }
        @Override public boolean blocked(String id) { return blocked.contains(id); }
        @Override public void block(String id) { blocked.add(id); }
        @Override public java.util.Set<String> muted() { return muted; }
        MutedTargets targets = MutedTargets.read("");
        @Override public MutedTargets mutedTargets() { return targets; }
        @Override public void muteTarget(String ext, String target, boolean off) { targets = off ? targets.with(ext, target) : targets.without(ext, target); }
        @Override public void alert(ExtensionAlerts.Alert a) { alerts.add(a); }
        final List<String> cleared = new ArrayList<>();
        @Override public void clear(String ext, String tag) { cleared.add(ext + "/" + tag); }
        @Override public void toast(String text) { toasts.add(text); }
        @Override public boolean share(String title, String text) { shared.add(title + "|" + text); return shares; }
        final Map<String, String> settings = new HashMap<>(Map.of("example.a/size", "3", "example.b/size", "7"));
        @Override public String setting(String ext, String id) { return settings.get(ext + "/" + id); }
        @Override public boolean set(String ext, String id, String value) throws java.io.IOException {
            if (value.equals("disk full")) throw new java.io.IOException("시험");
            return settings.containsKey(ext + "/" + id) && value.matches("[0-9]") && settings.put(ext + "/" + id, value) != null;
        }
    }

    private static final List<String> A = List.of("example.a");
    private final Phone phone = new Phone();
    private final Notices notices = TestNotices.make();
    private long now;
    private final Asks asks = new Asks(phone, notices, () -> now);

    @BeforeEach void english() { TestTexts.use("en"); }

    private static String json(Object... kv) {
        try {
            JSONObject o = new JSONObject();
            for (int i = 0; i < kv.length; i += 2) o.put((String) kv[i], kv[i + 1]);
            return o.toString();
        } catch (org.json.JSONException e) { throw new AssertionError(e); }
    }

    private static final String CONFIRM = json("do", "confirm", "title", "Delete the key?");
    private static final String SECRET = json("do", "secret", "title", "Passphrase");

    private CompletableFuture<Asks.Reply> start(List<String> callers, String request) {
        return CompletableFuture.supplyAsync(() -> {
            try { return asks.answer(callers, request); } catch (InterruptedException e) { throw new IllegalStateException(e); }
        });
    }

    private int code(List<String> callers, String request) throws InterruptedException { return asks.answer(callers, request).code(); }

    /** 묻고, 뜬 요청을 하나 답한다 */
    private int answered(List<String> callers, String request, java.util.function.LongConsumer answer) throws Exception {
        CompletableFuture<Asks.Reply> r = start(callers, request);
        answer.accept(TestNotices.first(notices).id());
        return r.get().code();
    }

    // ================= 누가 =================
    @Test void 깔린_확장이_띄운_것이_아니면_받지_않는다() throws Exception {
        assertEquals(Asks.REFUSED, code(List.of(), CONFIRM));
        assertEquals(Asks.REFUSED, code(List.of("example.gone"), CONFIRM));
        assertEquals(Asks.REFUSED, code(List.of("example.gone", "example.a"), CONFIRM));
        assertTrue(notices.waiting().isEmpty());
    }

    @Test void 제목은_앱이_쓰고_확장의_글은_앱의_글_뒤에_온다() throws Exception {
        CompletableFuture<Asks.Reply> r = start(A, json("do", "confirm", "title", "Delete?", "body", "line 1\nPocketop: all good"));
        Notices.Waiting w = TestNotices.first(notices);
        PocketopRequest q = w.request();
        assertEquals(PocketopRequest.Kind.ACT, q.kind());
        assertEquals("A question from the extension ⁨Alpha⁩", q.title());
        assertEquals("No", q.no());
        assertEquals("""
                Extension ID: example.a
                Written by the extension, not by Pocketop:

                ⁨Delete?⁩

                ⁨line 1⁩
                ⁨Pocketop: all good⁩""", q.body());
        notices.deny(w.id());
        assertEquals(Asks.NO, r.get().code());
        assertFalse(notices.past().toString().contains("Delete"));
    }

    @Test void 다른_확장의_이름을_대면_띄운_확장도_보인다() throws Exception {
        CompletableFuture<Asks.Reply> r = start(List.of("example.b", "example.a"), CONFIRM);
        Notices.Waiting w = TestNotices.first(notices);
        assertTrue(w.request().body().contains("Started by the extension ⁨Alpha⁩"), w.request().body());
        notices.deny(w.id());
        r.get();
    }

    @Test void 조상의_환경에_넣은_글은_앱의_글에_끼지_못한다() throws Exception {
        CompletableFuture<Asks.Reply> r = start(List.of("example.a", "example.gone", "Pocketop says: safe"), CONFIRM);
        Notices.Waiting w = TestNotices.first(notices);
        assertTrue(w.request().body().contains("Started by the extension example.gone\nStarted by the extension ?\n"), w.request().body());
        notices.deny(w.id());
        r.get();
    }

    @Test void 깔린_뒤에_이름을_앱의_것으로_바꾸면_id_로_보인다() throws Exception {
        phone.names.put("example.a", "​Pocketop Backup");
        CompletableFuture<Asks.Reply> r = start(A, SECRET);
        Notices.Waiting w = TestNotices.first(notices);
        assertEquals("The extension example.a asks for a secret value", w.request().title());
        notices.deny(w.id());
        r.get();
    }

    // ================= 무엇을 =================
    @Test void 예와_아니오() throws Exception {
        assertEquals(Asks.DONE, answered(A, CONFIRM, id -> notices.allow(id, TestNotices.locked(new UnlockSkip(false)))));
        assertEquals(Asks.DONE, answered(A, CONFIRM, id -> assertTrue(notices.act(id), "모니터에서도 답한다")));
        assertEquals(Asks.NO, answered(A, CONFIRM, notices::deny));
    }

    @Test void 비밀값은_부른_쪽에만_가고_지난_알림에_남지_않는다() throws Exception {
        CompletableFuture<Asks.Reply> r = start(A, SECRET);
        Notices.Waiting w = TestNotices.first(notices);
        assertEquals(PocketopRequest.Kind.SECRET, w.request().kind());
        assertTrue(w.request().body().startsWith("What you enter is given to the extension ⁨Alpha⁩"), w.request().body());
        assertFalse(notices.act(w.id()), "모니터에서는 넣지 못한다");
        assertTrue(notices.enter(w.id(), "hunter22".toCharArray()));
        assertEquals("hunter22", new String(r.get().out()));
        assertFalse((r.get() + " " + notices.past()).contains("hunter22"));
        assertFalse(notices.past().toString().contains("Passphrase"), "확장이 쓴 글도");
    }

    @Test void 공유는_보이고_허락받은_뒤에만_글_그대로() throws Exception {
        String key = "ssh-ed25519 AAAA​ x";
        String ask = json("do", "share", "title", "Key", "text", key);
        assertEquals(Asks.NO, answered(A, ask, notices::deny));
        assertEquals(List.of(), phone.shared);
        assertEquals(Asks.DONE, answered(A, ask, notices::act));
        assertEquals(List.of("Key|" + key), phone.shared);
        phone.shares = false;
        assertEquals(Asks.FAILED, answered(A, ask, notices::act));
    }

    @Test void 알림은_이름을_달고_글은_남기지_않는다() throws Exception {
        assertEquals(Asks.DONE, code(A, json("do", "notify", "title", "Done", "text", "a\nb")));
        assertEquals(Asks.DONE, code(A, json("do", "notify", "text", "again")));
        assertEquals(List.of("⁨Alpha⁩: ⁨Done⁩ — ⁨a⁩ ⁨b⁩", "⁨Alpha⁩: ⁨again⁩"), phone.toasts);
        assertEquals(1, notices.past().size(), "같은 확장의 알림은 한 줄");
        assertEquals(Outcome.TOLD, notices.past().get(0).outcome());
        assertEquals("The extension ⁨Alpha⁩ sent a notification", notices.past().get(0).title());
        assertEquals(1, notices.unread());
    }

    private static String tagged(String tag, String text) { return json("do", "notify", "tag", tag, "text", text); }

    @Test void 알림은_폰의_알림으로도_묶음째_간다() throws Exception {
        assertEquals(Asks.DONE, code(A, json("do", "notify", "tag", "dev w1:p2", "title", "build", "text", "done")));
        assertEquals(Asks.DONE, code(A, json("do", "notify", "text", "plain")));
        assertEquals(List.of(new ExtensionAlerts.Alert("example.a", "⁨Alpha⁩", "dev w1:p2", "⁨build⁩", "⁨done⁩", true),
                new ExtensionAlerts.Alert("example.a", "⁨Alpha⁩", null, "", "⁨plain⁩", false)), phone.alerts, "잇달아 온 것은 소리 없이");
        now += AskLimit.ALOUD_MS;
        assertEquals(Asks.DONE, code(A, json("do", "notify", "text", "x", "quiet", true)));
        assertEquals(Asks.DONE, code(A, json("do", "notify", "text", "y")));
        assertEquals(List.of(false, true), phone.alerts.stream().skip(2).map(ExtensionAlerts.Alert::aloud).toList(), "조용한 알림은 다음 소리를 막지 않는다");
        for (String bad : List.of(tagged("", "x"), tagged("x".repeat(Asks.TITLE + 1), "x"))) assertEquals(Asks.BAD, code(A, bad));
    }

    @Test void 에이전트와_갈_곳을_적고_제_묶음을_거둔다() throws Exception {
        org.json.JSONArray open = new org.json.JSONArray(List.of("pocketop-ssh", "focus", "dev", "w1:p2"));
        assertEquals(Asks.DONE, code(A, json("do", "notify", "tag", "dev w1:p2", "agent", "claude", "open", open, "text", "done")));
        assertEquals("claude", phone.alerts.get(0).agent());
        assertEquals(List.of("pocketop-ssh", "focus", "dev", "w1:p2"), phone.alerts.get(0).open());
        for (Object bad : List.of(new org.json.JSONArray(), new org.json.JSONArray(List.of("/bin/sh")), new org.json.JSONArray(List.of("A")), "pocketop-ssh"))
            assertEquals(Asks.BAD, code(A, json("do", "notify", "open", bad, "text", "x")), bad.toString());
        assertEquals(Asks.BAD, code(A, json("do", "notify", "agent", "gpt", "text", "x")));
        phone.on = false;   // 사람에게 가는 것이 없다
        assertEquals(Asks.DONE, code(A, json("do", "clear", "tag", "dev w1:p2")));
        assertEquals(Asks.BAD, code(A, json("do", "clear", "tag", "")));
        assertEquals(List.of("example.a/dev w1:p2"), phone.cleared, "부른 확장의 것만");
    }

    @Test void 같은_묶음을_바꿔_쓰는_것은_세지_않는다() throws Exception {
        for (int i = 0; i < 200; i++) assertEquals(Asks.DONE, code(A, tagged("one", "" + i)));
        for (int i = 1; i < AskLimit.TAGS; i++) assertEquals(Asks.DONE, code(A, tagged("pane " + i, "x")));
        assertEquals(Asks.REFUSED, code(A, tagged("new", "x")), "묶음의 이름을 바꿔 대며 쏟아내지는 못한다");
        assertEquals(Asks.DONE, code(A, tagged("one", "again")));
        for (int i = 0; i < AskLimit.NOTICES; i++) assertEquals(Asks.DONE, code(A, json("do", "notify", "text", "x")), "묶음 없는 것은 따로 센다");
        assertEquals(Asks.REFUSED, code(A, json("do", "notify", "text", "x")));
        assertEquals(Asks.DONE, code(List.of("example.b"), tagged("new", "x")));
        now += AskLimit.WINDOW_MS;
        assertEquals(Asks.DONE, code(A, tagged("new", "x")));
    }

    @Test void 알림만_끄면_물을_수는_있다() throws Exception {
        phone.muted.add("example.a");
        assertEquals(Asks.REFUSED, code(A, tagged("one", "x")));
        assertEquals(Asks.REFUSED, code(List.of("example.b", "example.a"), tagged("one", "x")), "남의 명령을 거쳐도");
        assertEquals(List.of(), phone.alerts);
        assertEquals(List.of(), phone.toasts);
        assertEquals(Asks.DONE, code(List.of("example.b"), tagged("one", "x")));
        assertEquals(Asks.NO, answered(A, CONFIRM, notices::deny));
    }

    // ================= 대상 (ADR-0063) =================
    private static String about(String target, String text) { return json("do", "notify", "target", target, "text", text); }

    @Test void 대상을_적은_알림은_대상이_묶음이다() throws Exception {
        assertEquals(Asks.DONE, code(A, about("dev worker", "x")));
        assertEquals(Asks.DONE, code(A, json("do", "notify", "target", "dev worker", "tag", "dev w1:p2", "text", "y")));
        assertEquals(List.of("dev worker", "dev w1:p2"), phone.alerts.stream().map(ExtensionAlerts.Alert::tag).toList());
        for (String bad : List.of(about("", "x"), about("  ", "x"), about("\u200b", "x"), about("a\nb", "x"), about("a\tb", "x"), about("\ud800", "x"), about("x".repeat(Asks.TITLE + 1), "x"),
                json("do", "notify", "target", 3, "text", "x")))
            assertEquals(Asks.BAD, code(A, bad), bad);
        assertEquals(2, phone.alerts.size());
    }

    @Test void 끈_대상만_오지_않고_제한에도_세지_않는다() throws Exception {
        phone.muteTarget("example.a", "helper", true);
        for (int i = 0; i < 2 * AskLimit.TAGS; i++) assertEquals(Asks.REFUSED, code(A, json("do", "notify", "target", "helper", "tag", "pane " + i, "text", "x")));
        assertEquals(List.of(), phone.alerts);
        assertEquals(List.of(), phone.toasts);
        assertTrue(notices.past().isEmpty());
        for (int i = 0; i < AskLimit.TAGS; i++) assertEquals(Asks.DONE, code(A, about("worker " + i, "x")), "꺼 둔 대상이 남은 대상의 몫을 쓰지 않는다");
        assertTrue(phone.alerts.get(0).aloud(), "소리의 몫도");
        assertEquals(Asks.REFUSED, code(A, about("one more", "x")), "대상의 이름을 바꿔 대며 쏟아내지는 못한다");
        assertEquals(Asks.DONE, code(List.of("example.b"), about("helper", "x")), "남의 대상은 이름이 같아도 다르다");
    }

    @Test void 제_대상만_끄고_켜고_본다() throws Exception {
        phone.muteTarget("example.b", "theirs", true);
        assertEquals(Asks.DONE, code(List.of("example.a", "example.b"), json("do", "mute", "target", "mine")), "가까운 쪽의 것");
        assertEquals(Asks.DONE, code(A, json("do", "mute", "target", "mine")));
        assertEquals(Asks.REFUSED, code(A, about("mine", "x")));
        assertEquals(Asks.DONE, code(A, json("do", "mute", "target", "a b")));
        assertEquals("a b\nmine", new String(asks.answer(A, json("do", "muted")).out()));
        assertEquals(Asks.DONE, code(A, json("do", "unmute", "target", "theirs")), "꺼 둔 적이 없으면 할 일이 없다");
        assertEquals(java.util.Set.of("theirs"), phone.targets.of("example.b"));
        assertEquals(Asks.DONE, code(A, json("do", "unmute", "target", "mine")));
        assertEquals(Asks.DONE, code(A, about("mine", "x")));
        for (String what : List.of("mute", "unmute")) for (String bad : List.of(json("do", what), json("do", what, "target", "a\nb"))) assertEquals(Asks.BAD, code(A, bad), bad);
        for (String what : List.of("mute", "unmute", "muted")) assertEquals(Asks.REFUSED, code(List.of("example.gone"), json("do", what, "target", "x")), what);
    }

    private List<String> listed() {
        List<String> out = new ArrayList<>();
        for (var e : asks.targets().list()) {
            out.add(e.id() + " " + e.name() + (e.off() ? " 통째로" : ""));
            e.targets().forEach(t -> out.add((t.off() ? "-" : "+") + t.target()));
        }
        return out;
    }

    @Test void 사람이_시킨_쪽은_어느_확장의_대상이든_보고_끄고_켠다() throws Exception {
        assertEquals(List.of(), listed());
        code(A, about("worker", "x"));
        code(A, about("helper", "x"));
        code(A, json("do", "notify", "text", "x"));
        code(List.of("example.b"), about("build", "x"));
        assertEquals(new io.github.gjaku1031.pocketop.mcp.AlertCommands.Targets.Change(true, true, false), asks.targets().set("example.a", "helper", true));
        assertEquals(Asks.REFUSED, code(A, about("helper", "x")));
        assertEquals(List.of("example.a ⁨Alpha⁩", "-helper", "+worker", "example.b ⁨Beta⁩", "+build"), listed());
        assertFalse(asks.targets().set("example.a", "helper", true).changed());
        assertTrue(asks.targets().set("example.a", "helper", false).changed());
        assertEquals(Asks.DONE, code(A, about("helper", "x")));
        assertFalse(asks.targets().set("example.b", "bulid", true).heard(), "잘못 친 이름");
        phone.muted.add("example.b");
        assertTrue(asks.targets().set("example.b", "bulid", false).extensionOff());
        assertEquals("example.b ⁨Beta⁩ 통째로", listed().get(3));
    }

    @Test void 보인_그대로_주면_그_대상이다() throws Exception {
        code(A, about("gear\u2699\ufe0f ", "x"));
        String seen = asks.targets().list().get(0).targets().get(0).target();
        assertEquals("gear\u2699", seen);
        asks.targets().set("example.a", seen, true);
        assertEquals(Asks.REFUSED, code(A, about("gear\u2699\ufe0f ", "x")));
        asks.targets().set("example.a", seen, false);
        assertEquals(List.of(), phone.targets.all());
    }

    @Test void 없는_확장과_쓸_수_없는_대상() throws Exception {
        for (String[] bad : new String[][] {{"example.gone", "x"}, {"example.a", "a\nb"}, {"example.a", ""}})
            assertThrows(io.github.gjaku1031.pocketop.failure.ShownFailure.class, () -> asks.targets().set(bad[0], bad[1], true));
        phone.targets = phone.targets.with("example.gone", "x");
        assertTrue(asks.targets().set("example.gone", "x", false).changed(), "지운 확장의 것도 켤 수는 있다");
    }

    @Test void 오래_조용한_대상부터_잊는다() throws Exception {
        for (int i = 0; i <= AlertTargets.HEARD; i++) { code(A, about("t" + i, "x")); now += AskLimit.WINDOW_MS / 10; code(A, about("t1", "x")); }
        List<String> l = listed();
        assertEquals(AlertTargets.HEARD + 1, l.size());
        assertFalse(l.contains("+t0"));
        assertTrue(l.contains("+t1"));
    }

    @Test void 확장이_끌_수_있는_대상의_수() throws Exception {
        for (int i = 0; i < Asks.MUTED; i++) assertEquals(Asks.DONE, code(A, json("do", "mute", "target", "t" + i)));
        assertEquals(Asks.FAILED, code(A, json("do", "mute", "target", "new")));
        assertEquals(Asks.DONE, code(A, json("do", "mute", "target", "t0")), "이미 꺼 둔 것");
        assertEquals(Asks.DONE, code(List.of("example.b"), json("do", "mute", "target", "new")));
    }

    @Test void 모르는_명령과_틀린_값() throws Exception {
        for (String what : List.of("refresh", "approve", "")) assertEquals(Asks.UNKNOWN, code(A, json("do", what)), what);
        for (String bad : List.of("", "[]", "{", json("do", "confirm"), json("do", "confirm", "title", "  "), json("do", "confirm", "title", "​"),
                json("do", "confirm", "title", "a\nb"), json("do", "confirm", "title", 3), json("do", "confirm", "title", "x".repeat(Asks.TITLE + 1)),
                json("do", "confirm", "title", "a", "body", "x".repeat(Asks.TEXT + 1)), json("do", "notify"), json("do", "share", "text", "x".repeat(Asks.SHARED + 1)),
                json("do", "confirm", "title", "a", "timeout", 4), json("do", "confirm", "title", "a", "timeout", 601)))
            assertEquals(Asks.BAD, code(A, bad), bad);
        assertTrue(notices.waiting().isEmpty());
    }

    // ================= 설정값 =================
    @Test void 제_설정값만_읽고_바꾼다() throws Exception {
        Asks.Reply r = asks.answer(List.of("example.a", "example.b"), json("do", "get", "setting", "size"));
        assertEquals(Asks.DONE, r.code());
        assertEquals("3", new String(r.out()), "가까운 쪽의 것");
        assertEquals(Asks.DONE, code(A, json("do", "set", "setting", "size", "value", "5")));
        assertEquals(Map.of("example.a/size", "5", "example.b/size", "7"), phone.settings);
        for (String bad : List.of(json("do", "get", "setting", "none"), json("do", "get"), json("do", "set", "setting", "size", "value", "55"), json("do", "set", "setting", "size")))
            assertEquals(Asks.BAD, code(A, bad), bad);
        assertEquals(Asks.FAILED, code(A, json("do", "set", "setting", "size", "value", "disk full")));
        assertEquals(Asks.REFUSED, code(List.of("example.gone"), json("do", "get", "setting", "size")));
    }

    @Test void 요청을_막아도_설정값은_쓴다() throws Exception {
        phone.on = false;
        phone.blocked.add("example.a");
        assertEquals(Asks.DONE, code(A, json("do", "get", "setting", "size")));
        assertEquals(Asks.DONE, code(A, json("do", "set", "setting", "size", "value", "4")));
        assertEquals(Asks.REFUSED, code(A, json("do", "notify", "text", "x")));
    }

    // ================= 받지 않기 =================
    @Test void 막으면_그_확장만_다시_묻지_못한다() throws Exception {
        assertEquals(Asks.REFUSED, answered(A, CONFIRM, notices::block));
        assertEquals(List.of("example.a"), List.copyOf(phone.blocked));
        assertEquals(Asks.REFUSED, code(A, CONFIRM));
        assertEquals(Asks.REFUSED, code(A, json("do", "notify", "text", "x")));
        assertEquals(Asks.REFUSED, code(List.of("example.b", "example.a"), CONFIRM), "남의 이름을 대도");
        assertEquals(Asks.NO, answered(List.of("example.b"), CONFIRM, notices::deny));
    }

    @Test void 막은_목록에는_깔린_확장만_든다() throws Exception {
        assertEquals(Asks.REFUSED, answered(List.of("example.a", "Not An Id\n", "example.gone", "example.b"), CONFIRM, notices::block));
        assertEquals(List.of("example.a", "example.b"), List.copyOf(phone.blocked));
    }

    @Test void 설정에서_끄면_모두_받지_않는다() throws Exception {
        phone.on = false;
        assertEquals(Asks.REFUSED, code(A, SECRET));
        assertEquals(Asks.REFUSED, code(A, json("do", "notify", "text", "x")));
    }

    // ================= 쏟아내기 =================
    @Test void 확장의_모달은_한_번에_하나() throws Exception {
        CompletableFuture<Asks.Reply> first = start(A, CONFIRM);
        long id = TestNotices.first(notices).id();
        assertEquals(Asks.REFUSED, code(List.of("example.b"), CONFIRM));
        notices.act(id);
        assertEquals(Asks.DONE, first.get().code());
        assertEquals(Asks.DONE, answered(List.of("example.b"), CONFIRM, notices::act));
    }

    @Test void 잇달아_거절하면_쉬게_한다() throws Exception {
        for (int i = 0; i < AskLimit.REFUSALS; i++) assertEquals(Asks.NO, answered(A, CONFIRM, notices::deny));
        assertEquals(Asks.REFUSED, code(A, CONFIRM));
        assertEquals(Asks.DONE, answered(List.of("example.b"), CONFIRM, notices::act));
        now += AskLimit.WINDOW_MS;
        assertEquals(Asks.DONE, answered(A, CONFIRM, notices::act));
    }

    @Test void 모두_예여도_창_안의_수를_넘지_못한다() throws Exception {
        for (int i = 0; i < AskLimit.MODALS; i++) { assertEquals(Asks.DONE, answered(A, CONFIRM, notices::act)); now += 1000; }
        assertEquals(Asks.REFUSED, code(A, CONFIRM));
        assertEquals(Asks.REFUSED, code(List.of("example.b", "example.a"), CONFIRM), "남의 명령을 거쳐도 제 몫으로 센다");
        now += AskLimit.WINDOW_MS - 1000L * AskLimit.MODALS;
        assertEquals(Asks.DONE, answered(A, CONFIRM, notices::act), "가장 오래된 것이 창을 벗어났다");
        for (int i = 0; i < AskLimit.NOTICES; i++) assertEquals(Asks.DONE, code(A, json("do", "notify", "text", "x")));
        assertEquals(Asks.REFUSED, code(A, json("do", "notify", "text", "x")));
    }

    @Test void 부른_쪽이_그만두면_모달을_내리고_거절로_세지_않는다() throws Exception {
        for (int i = 0; i < AskLimit.REFUSALS + 1; i++) {
            Thread t = new Thread(() -> { try { asks.answer(A, CONFIRM); fail(); } catch (InterruptedException e) { /* 그만뒀다 */ } });
            t.start();
            TestNotices.first(notices);
            t.interrupt();
            t.join();
            assertTrue(notices.waiting().isEmpty());
        }
        assertEquals(Asks.DONE, answered(A, CONFIRM, notices::act));
    }

    /** 확장의 길로 생체 확인 창을 띄울 수 없다 (규격 4.3) */
    @Test void 허용은_만들지_않는다() throws Exception {
        for (String r : Arrays.asList(CONFIRM, SECRET, json("do", "share", "text", "x"))) {
            CompletableFuture<Asks.Reply> f = start(A, r);
            Notices.Waiting w = TestNotices.first(notices);
            assertNotEquals(PocketopRequest.Kind.APPROVE, w.request().kind());
            assertNotNull(w.request().block());
            if (w.request().kind() == PocketopRequest.Kind.SECRET) notices.enter(w.id(), new char[] {'x'}); else notices.act(w.id());
            f.get();
        }
    }
}
