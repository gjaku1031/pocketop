package io.github.gjaku1031.pocketop.notice;

import static org.junit.jupiter.api.Assertions.*;

import io.github.gjaku1031.pocketop.mcp.Call;
import io.github.gjaku1031.pocketop.mcp.Command;
import io.github.gjaku1031.pocketop.mcp.Commands;
import io.github.gjaku1031.pocketop.mcp.Reply;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Deck 알림의 코어 (#16): 요청의 줄, 생체 확인을 지나는 허용, 지난 알림 */
@Timeout(20)
class NoticesTest {
    private static final class Disk implements PastNotices.Store {
        String text;
        @Override public String load() { return text; }
        @Override public void save(String t) { text = t; }
    }

    /** 가짜 폰 주인 확인 */
    private static final class FakeGate implements Notices.Gate {
        final UnlockSkip skip;
        boolean secure = true;
        int asked;
        Runnable ok;

        FakeGate(UnlockSkip skip) { this.skip = skip; }
        FakeGate() { this(new UnlockSkip(false)); }
        @Override public boolean skip() { return skip.on(); }
        @Override public boolean secure() { return secure; }
        @Override public void unlock(String title, Runnable ok) { asked++; this.ok = ok; }
    }

    private final Disk disk = new Disk();
    private long now = 1_000;
    private Notices notices = new Notices(() -> now, disk);

    private long waitForOne() throws InterruptedException {
        while (notices.waiting().isEmpty()) Thread.sleep(2);
        return notices.waiting().get(0).id();
    }

    private Outcome last() { return notices.past().get(0).outcome(); }

    // ================= MCP 의 위험한 명령이 사람의 답까지 =================
    private int ran;
    private final Commands commands = new Commands().add(Command.of("wipe", "다 지우기").dangerous().body(c -> { ran++; return Reply.ok("지웠어요"); }));

    private CompletableFuture<Reply> callWipe() {
        return CompletableFuture.supplyAsync(() -> commands.run(new Call(commands.find("wipe"), new JSONObject(),
                Commands.phoneIo(new NoticePhone(notices), t -> { }))));
    }

    @Test void 위험한_명령은_허용하고_생체_확인을_지나야_돈다() throws Exception {
        CompletableFuture<Reply> r = callWipe();
        long id = waitForOne();
        FakeGate gate = new FakeGate();
        assertEquals(Notices.Allow.UNLOCKING, notices.allow(id, gate));
        assertEquals(0, ran, "허용을 눌렀어도 확인 전에는 돌지 않는다");
        assertEquals(1, notices.waiting().size(), "확인을 그만두면 요청은 그대로 기다린다");
        gate.ok.run();
        assertFalse(r.get().error);
        assertEquals(1, ran);
        assertEquals(Outcome.ALLOWED, last());
    }

    @Test void 개발판의_건너뛰기가_켜졌으면_확인_없이_허용된다() throws Exception {
        CompletableFuture<Reply> r = callWipe();
        UnlockSkip skip = new UnlockSkip(true);
        assertTrue(skip.set(true));
        FakeGate gate = new FakeGate(skip);
        assertEquals(Notices.Allow.DONE, notices.allow(waitForOne(), gate));
        assertFalse(r.get().error);
        assertEquals(0, gate.asked);
    }

    @Test void 정식판에서는_건너뛰기를_켤_수_없다() throws Exception {
        UnlockSkip skip = new UnlockSkip(false);
        assertFalse(skip.set(true));
        assertFalse(skip.on());
        FakeGate gate = new FakeGate(skip);
        CompletableFuture<Reply> r = callWipe();
        long id = waitForOne();
        assertEquals(Notices.Allow.UNLOCKING, notices.allow(id, gate));
        notices.deny(id);
        assertTrue(r.get().error);
    }

    @Test void 거절하면_돌지_않고_부른_쪽에_거절을_답한다() throws Exception {
        CompletableFuture<Reply> r = callWipe();
        notices.deny(waitForOne());
        assertTrue(r.get().error);
        assertTrue(r.get().text.contains("허용하지 않아"), r.get().text);
        assertEquals(0, ran);
        assertEquals(Outcome.DENIED, last());
    }

    @Test void 화면_잠금이_없으면_거절하고_까닭을_답한다() throws Exception {
        CompletableFuture<Reply> r = callWipe();
        FakeGate gate = new FakeGate();
        gate.secure = false;
        assertEquals(Notices.Allow.NO_LOCK, notices.allow(waitForOne(), gate));
        assertTrue(r.get().error);
        assertTrue(r.get().text.contains("화면 잠금을 설정해야"), r.get().text);
        assertEquals(0, ran);
        assertEquals(0, gate.asked);
    }

    // ================= 요청의 줄 =================
    @Test void 답은_한_번만_받는다() {
        List<Outcome> got = new ArrayList<>();
        long id = notices.post(DeckRequest.approve("a", ""), a -> got.add(a.outcome()));
        FakeGate gate = new FakeGate();
        notices.allow(id, gate);
        notices.deny(id);
        gate.ok.run();   // 거절한 뒤에 늦게 온 생체 확인
        assertEquals(List.of(Outcome.DENIED), got);
        assertEquals(Notices.Allow.GONE, notices.allow(id, gate));
    }

    @Test void 시간이_넘으면_거절이고_안_읽음으로_센다() throws Exception {
        assertEquals(Outcome.EXPIRED, notices.ask(DeckRequest.approve("a", ""), 20).outcome());
        assertTrue(notices.waiting().isEmpty());
        assertEquals(1, notices.unread());
        notices.markRead();
        assertEquals(0, notices.unread());
    }

    @Test void 기다리는_스레드를_멈추면_요청도_사라진다() throws Exception {
        Thread t = new Thread(() -> { try { notices.ask(DeckRequest.approve("a", ""), 60_000); } catch (InterruptedException expected) { } });
        t.start();
        waitForOne();
        t.interrupt();
        t.join();
        assertTrue(notices.waiting().isEmpty());
        assertEquals(Outcome.WITHDRAWN, last());
    }

    @Test void 같은_열쇠의_요청은_새_것이_갈아_끼운다() {
        List<String> got = new ArrayList<>();
        notices.post(DeckRequest.act("k", "앞", "", "열기"), a -> got.add("앞 " + a.outcome()));
        notices.post(DeckRequest.act("k", "뒤", "", "열기"), a -> got.add("뒤 " + a.outcome()));
        assertEquals(1, notices.waiting().size());
        assertEquals(Notices.Allow.DONE, notices.allow(notices.waiting().get(0).id(), new FakeGate()), "여는 것뿐인 요청에는 생체 확인이 없다");
        assertEquals(List.of("앞 WITHDRAWN", "뒤 ALLOWED"), got);
    }

    @Test void 거둔_안내는_지난_알림에_남지_않는다() {
        notices.post(DeckRequest.show("pin", "페어링", "", "4321"), a -> { });
        notices.withdraw("pin");
        assertTrue(notices.waiting().isEmpty());
        assertTrue(notices.past().isEmpty());
    }

    @Test void 비밀값_요청은_허용으로_끝낼_수_없고_허용_요청은_값으로_끝낼_수_없다() {
        long s = notices.post(DeckRequest.secret("비밀번호", "", "칸"), a -> { });
        assertThrows(IllegalArgumentException.class, () -> notices.allow(s, new FakeGate()));
        long a = notices.post(DeckRequest.approve("위험", ""), x -> { });
        assertThrows(IllegalArgumentException.class, () -> notices.enter(a, "x".toCharArray()));
        assertEquals(2, notices.waiting().size());
    }

    // ================= 비밀값 =================
    @Test void 비밀값은_묻는_쪽에만_가고_저장한_것에_없다() throws Exception {
        CompletableFuture<char[]> got = CompletableFuture.supplyAsync(() -> {
            try { return new NoticePhone(notices).secret("백업 비밀번호", "칸"); } catch (InterruptedException e) { return null; }
        });
        assertTrue(notices.enter(waitForOne(), "hunter2-secret".toCharArray()));
        assertEquals("hunter2-secret", new String(got.get()));
        assertEquals(Outcome.ENTERED, last());
        assertFalse(disk.text.contains("hunter2"), disk.text);
        assertFalse(new Notices.Answer(Outcome.ENTERED, "hunter2".toCharArray()).toString().contains("hunter2"));
    }

    @Test void 끝난_요청에_넣은_비밀값은_지운다() {
        long id = notices.post(DeckRequest.secret("비밀번호", "", "칸"), a -> { });
        notices.deny(id);
        char[] c = "hunter2".toCharArray();
        assertFalse(notices.enter(id, c));
        assertArrayEquals(new char[7], c);
    }

    @Test void 본문과_코드는_지난_알림에_저장하지_않는다() {
        long a = notices.post(DeckRequest.approve("내보내기", "path = example.deckbak"), x -> { });
        long p = notices.post(DeckRequest.show("pin", "페어링", "본문", "4321"), x -> { });
        notices.deny(a);
        notices.deny(p);
        assertEquals(2, notices.past().size());
        assertFalse(disk.text.contains("example") || disk.text.contains("4321") || disk.text.contains("본문"), disk.text);
    }

    // ================= 지난 알림 =================
    @Test void 기다리는_동안_앱이_죽으면_거절로_남는다() {
        notices.post(DeckRequest.approve("토큰 지우기", ""), a -> { });
        notices.post(DeckRequest.act("i", "설치", "", "설치"), a -> { });
        assertTrue(notices.past().isEmpty(), "기다리는 것은 아직 지난 알림이 아니다");
        notices = new Notices(() -> now, disk);   // 다시 뜬 프로세스
        assertTrue(notices.waiting().isEmpty());
        assertEquals(List.of(new Notices.Past(1_000, "토큰 지우기", Outcome.LOST)), notices.past());
        assertEquals(1, notices.unread());
        notices.markRead();
        assertEquals(0, new Notices(() -> now, disk).unread(), "읽음도 남는다");
    }

    @Test void 지난_알림은_새_것부터_정한_수까지만() {
        for (int i = 0; i < PastNotices.MAX + 5; i++) { now = i; notices.deny(notices.post(DeckRequest.approve("t" + i, ""), a -> { })); }
        assertEquals(PastNotices.MAX, notices.past().size());
        assertEquals("t" + (PastNotices.MAX + 4), notices.past().get(0).title());
    }

    @Test void 깨진_파일이면_빈_목록으로_시작한다() {
        disk.text = "{깨짐";
        assertTrue(new Notices(() -> now, disk).past().isEmpty());
        disk.text = "[{\"at\":1,\"title\":\"t\",\"outcome\":\"모름\"}]";
        assertTrue(new Notices(() -> now, disk).past().isEmpty());
    }

    // ================= 모달에 보일 것 =================
    @Test void 모달은_온_차례로_하나씩_미룬_것은_다시_누를_때까지_뜨지_않는다() {
        ModalRule rule = new ModalRule();
        assertNull(rule.pick(notices.waiting()));
        long a = notices.post(DeckRequest.approve("a", ""), x -> { });
        long b = notices.post(DeckRequest.approve("b", ""), x -> { });
        ModalRule.Shown s = rule.pick(notices.waiting());
        assertEquals(a, s.waiting().id());
        assertEquals(1, s.at());
        assertEquals(2, s.total());
        rule.later(notices.waiting());
        assertNull(rule.pick(notices.waiting()));
        long c = notices.post(DeckRequest.approve("c", ""), x -> { });
        assertEquals(c, rule.pick(notices.waiting()).waiting().id(), "새로 온 것은 뜬다");
        rule.again();
        notices.deny(a);
        assertEquals(b, rule.pick(notices.waiting()).waiting().id());
    }
}
