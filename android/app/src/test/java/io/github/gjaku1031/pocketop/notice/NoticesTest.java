package io.github.gjaku1031.pocketop.notice;

import static org.junit.jupiter.api.Assertions.*;

import io.github.gjaku1031.pocketop.command.NoticePhone;
import io.github.gjaku1031.pocketop.command.Call;
import io.github.gjaku1031.pocketop.command.Command;
import io.github.gjaku1031.pocketop.command.Commands;
import io.github.gjaku1031.pocketop.command.Reply;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Pocketop 알림의 코어 (#16): 요청의 줄, 생체 확인을 지나는 허용, 지난 알림 */
@Timeout(20)
class NoticesTest {
    private static final class Disk implements PastNotices.Store {
        String text;
        Disk() { }
        Disk(String text) { this.text = text; }
        @Override public String load() { return text; }
        @Override public void save(String t) { text = t; }
    }

    /** 가짜 폰 주인 확인 */
    private static final class FakeGate implements Notices.Gate {
        final UnlockSkip skip;
        boolean secure = true;
        int asked;
        Runnable ok;
        PocketopRequest shown;

        FakeGate(UnlockSkip skip) { this.skip = skip; }
        FakeGate() { this(new UnlockSkip(false)); }
        @Override public boolean skip() { return skip.on(); }
        @Override public boolean secure() { return secure; }
        @Override public void unlock(PocketopRequest r, Runnable ok) { asked++; shown = r; this.ok = ok; }
    }

    private final Disk disk = new Disk();
    private long now = 1_000;
    private Notices notices = new Notices(() -> now, disk);

    private long waitForOne() throws InterruptedException {
        while (notices.waiting().isEmpty()) Thread.sleep(2);
        return notices.waiting().get(0).id();
    }

    private Outcome last() { return notices.past().get(0).outcome(); }

    /** 누른 때에 고른 것이 잠금 확인 뒤까지 간다. 묻지 않은 것은 골랐다고 하지 않는다 */
    @Test void 허용과_함께_고른_것이_묻는_쪽에_간다() {
        List<Notices.Answer> got = new ArrayList<>();
        FakeGate gate = new FakeGate();
        for (String option : new String[]{"그대로 두기", null}) for (boolean chosen : new boolean[]{true, false}) {
            notices.allow(notices.post(PocketopRequest.approve("제목", "글", null, option), got::add), gate, chosen);
            gate.ok.run();
        }
        assertEquals(List.of(true, false, false, false), got.stream().map(Notices.Answer::option).toList());
        assertTrue(got.stream().allMatch(a -> a.outcome() == Outcome.ALLOWED));
    }

    // ================= 위험한 명령이 사람의 답까지 =================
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

    @Test void 화면_잠금이_없으면_건너뛰기가_켜져도_거절한다() throws Exception {
        CompletableFuture<Reply> r = callWipe();
        UnlockSkip skip = new UnlockSkip(true);
        skip.set(true);
        FakeGate gate = new FakeGate(skip);
        gate.secure = false;
        assertEquals(Notices.Allow.NO_LOCK, notices.allow(waitForOne(), gate));
        assertTrue(r.get().error);
        assertEquals(0, ran);
    }

    @Test void 건너뛰기가_바뀌면_떠_있는_모달이_안다() {
        UnlockSkip skip = new UnlockSkip(true);
        List<Boolean> seen = new ArrayList<>();
        skip.addObserver(() -> seen.add(skip.on()));
        skip.set(true);
        skip.set(false);
        assertEquals(List.of(true, false), seen);
    }

    @Test void 생체_확인_창은_본문까지_받는다() {
        long id = notices.post(PocketopRequest.approve("우분투 교체", "keep_home = false"), a -> { });
        FakeGate gate = new FakeGate();
        notices.allow(id, gate);
        assertEquals("keep_home = false", gate.shown.body(), "제목이 같은 두 요청을 확인 창에서 가를 수 있어야 한다");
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
        assertTrue(r.get().text.contains("화면 잠금이 있어야"), r.get().text);
        assertEquals(0, ran);
        assertEquals(0, gate.asked);
    }

    // ================= 요청의 줄 =================
    @Test void 답은_한_번만_받는다() {
        List<Outcome> got = new ArrayList<>();
        long id = notices.post(PocketopRequest.approve("a", ""), a -> got.add(a.outcome()));
        FakeGate gate = new FakeGate();
        notices.allow(id, gate);
        notices.deny(id);
        gate.ok.run();   // 거절한 뒤에 늦게 온 생체 확인
        assertEquals(List.of(Outcome.DENIED), got);
        assertEquals(Notices.Allow.GONE, notices.allow(id, gate));
    }

    @Test void 시간이_넘으면_거절이고_안_읽음으로_센다() throws Exception {
        assertEquals(Outcome.EXPIRED, notices.ask(PocketopRequest.approve("a", ""), 20).outcome());
        assertTrue(notices.waiting().isEmpty());
        assertEquals(1, notices.unread());
        notices.markRead();
        assertEquals(0, notices.unread());
    }

    @Test void 기다리는_스레드를_멈추면_요청도_사라진다() throws Exception {
        Thread t = new Thread(() -> { try { notices.ask(PocketopRequest.approve("a", ""), 60_000); } catch (InterruptedException expected) { } });
        t.start();
        waitForOne();
        t.interrupt();
        t.join();
        assertTrue(notices.waiting().isEmpty());
        assertEquals(Outcome.WITHDRAWN, last());
    }

    @Test void 같은_열쇠의_요청은_새_것이_갈아_끼운다() {
        List<String> got = new ArrayList<>();
        notices.post(PocketopRequest.act("k", "앞", "", "열기"), a -> got.add("앞 " + a.outcome()));
        notices.post(PocketopRequest.act("k", "뒤", "", "열기"), a -> got.add("뒤 " + a.outcome()));
        assertEquals(1, notices.waiting().size());
        assertEquals(Notices.Allow.DONE, notices.allow(notices.waiting().get(0).id(), new FakeGate()), "여는 것뿐인 요청에는 생체 확인이 없다");
        assertEquals(List.of("앞 WITHDRAWN", "뒤 ALLOWED"), got);
    }

    @Test void 거둔_안내는_지난_알림에_남지_않는다() {
        notices.post(PocketopRequest.show("pin", "페어링", "", "4321"), a -> { });
        notices.withdraw("pin");
        assertTrue(notices.waiting().isEmpty());
        assertTrue(notices.past().isEmpty());
    }

    @Test void 비밀값_요청은_허용으로_끝낼_수_없고_허용_요청은_값으로_끝낼_수_없다() {
        long s = notices.post(PocketopRequest.secret("비밀번호", "", "칸"), a -> { });
        assertThrows(IllegalArgumentException.class, () -> notices.allow(s, new FakeGate()));
        long a = notices.post(PocketopRequest.approve("위험", ""), x -> { });
        assertThrows(IllegalArgumentException.class, () -> notices.enter(a, "x".toCharArray()));
        assertEquals(2, notices.waiting().size());
    }

    @Test void 모니터의_하기_길은_하기_요청만_끝낸다() {
        // 모니터의 키와 마우스는 게스트나 adb input 이 흉내 낼 수 있다: 생체 확인이 있어야 하는 허용이 이 길로 끝나면 안 된다 (#19, ADR-0038)
        List<Notices.Answer> got = new ArrayList<>();
        long approve = notices.post(PocketopRequest.approve("위험", ""), got::add);
        long secret = notices.post(PocketopRequest.secret("비밀번호", "", "칸"), got::add);
        long show = notices.post(PocketopRequest.show("pin", "번호", "", "1234"), got::add);
        long allow = notices.post(PocketopRequest.allow("고친 확장", "바뀌는 파일", new PocketopRequest.Checklist("", null, "", List.of())), got::add);
        assertFalse(notices.act(approve));
        assertFalse(notices.act(allow), "본인 확인이 없어도 폰에서만 (ADR-0064)");
        assertFalse(notices.act(secret));
        assertFalse(notices.act(show));
        assertTrue(got.isEmpty());
        assertEquals(4, notices.waiting().size());
        long act = notices.post(PocketopRequest.act("install", "새 판", "", "설치"), got::add);
        assertTrue(notices.act(act));
        assertEquals(Outcome.ALLOWED, got.get(0).outcome());
        assertFalse(notices.act(act), "끝난 요청");
    }

    /** 화면 잠금이 있어도 본인 확인 창을 띄우지 않고 끝난다 (ADR-0064) */
    @Test void 허용만_받는_요청은_폰에서_한_번에_끝난다() {
        List<Notices.Answer> got = new ArrayList<>();
        long id = notices.post(PocketopRequest.allow("고친 확장", "바뀌는 파일", new PocketopRequest.Checklist("", null, "", List.of())), got::add);
        assertEquals(Notices.Allow.DONE, notices.allow(id, TestNotices.locked(new UnlockSkip(false))));
        assertEquals(Outcome.ALLOWED, got.get(0).outcome());
        assertTrue(notices.waiting().isEmpty());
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
        assertFalse(new Notices.Answer(Outcome.ENTERED, "hunter2".toCharArray(), false).toString().contains("hunter2"));
    }

    @Test void 끝난_요청에_넣은_비밀값은_지운다() {
        long id = notices.post(PocketopRequest.secret("비밀번호", "", "칸"), a -> { });
        notices.deny(id);
        char[] c = "hunter2".toCharArray();
        assertFalse(notices.enter(id, c));
        assertArrayEquals(new char[7], c);
    }

    @Test void 본문과_코드는_지난_알림에_저장하지_않는다() {
        long a = notices.post(PocketopRequest.approve("내보내기", "path = example.pocketopbak"), x -> { });
        long p = notices.post(PocketopRequest.show("pin", "페어링", "본문", "4321"), x -> { });
        notices.deny(a);
        notices.deny(p);
        assertEquals(2, notices.past().size());
        assertFalse(disk.text.contains("example") || disk.text.contains("4321") || disk.text.contains("본문"), disk.text);
    }

    // ================= 지난 알림 =================
    @Test void 기다리는_동안_앱이_죽으면_거절로_남는다() {
        notices.post(PocketopRequest.approve("토큰 지우기", ""), a -> { });
        notices.post(PocketopRequest.act("i", "설치", "", "설치"), a -> { });
        assertTrue(notices.past().isEmpty(), "기다리는 것은 아직 지난 알림이 아니다");
        notices = new Notices(() -> now, disk);   // 다시 뜬 프로세스
        assertTrue(notices.waiting().isEmpty());
        assertEquals(List.of(new Notices.Past(1_000, "토큰 지우기", Outcome.LOST)), notices.past());
        assertEquals(1, notices.unread());
        notices.markRead();
        assertEquals(0, new Notices(() -> now, disk).unread(), "읽음도 남는다");
    }

    @Test void 지난_알림은_새_것부터_정한_수까지만() {
        for (int i = 0; i < PastNotices.MAX + 5; i++) { now = i; notices.deny(notices.post(PocketopRequest.approve("t" + i, ""), a -> { })); }
        assertEquals(PastNotices.MAX, notices.past().size());
        assertEquals("t" + (PastNotices.MAX + 4), notices.past().get(0).title());
    }

    @Test void 비워도_기다리는_요청은_남고_답도_그대로_받는다() {
        List<Outcome> got = new ArrayList<>();
        long approve = notices.post(PocketopRequest.approve("허용할 일", ""), a -> got.add(a.outcome()));
        notices.post(PocketopRequest.act("i", "설치", "", "설치"), a -> got.add(a.outcome()));
        notices.tell("확장의 알림");
        notices.deny(notices.post(PocketopRequest.approve("끝난 일", ""), a -> { }));
        int[] changes = {0};
        notices.addObserver(() -> changes[0]++);
        notices.clearPast();
        assertEquals(1, changes[0]);
        assertTrue(notices.past().isEmpty());
        assertEquals(0, notices.unread());
        assertEquals(2, notices.waiting().size());
        assertEquals(List.of(), got, "비우기가 허용이나 거절이 되지 않는다");
        // 기다리던 채로 앱이 꺼지면 그것만 거절로 남는다
        assertEquals(List.of("허용할 일"), new Notices(() -> now, new Disk(disk.text)).past().stream().map(Notices.Past::title).toList());
        notices.clearPast();
        assertEquals(1, changes[0], "지울 것이 없으면 바뀜도 없다");
        notices.deny(approve);
        assertEquals(List.of(Outcome.DENIED), got);
        assertEquals("허용할 일", notices.past().get(0).title());
        notices.clearPast();
        assertTrue(new Notices(() -> now, disk).past().isEmpty(), "다시 떠도 돌아오지 않는다");
    }

    @Test void 하나만_지우면_나머지와_안_읽은_수가_맞고_다시_떠도_그대로다() {
        for (String t : List.of("a", "b", "c")) notices.tell(t);
        notices = new Notices(() -> now, disk);   // 저장에서 읽은 줄에는 번호가 없다
        Notices.Past b = notices.past().get(1);
        notices.removePast(b);
        notices.removePast(b);   // 빠르게 두 번 눌렀다
        assertEquals(List.of("c", "a"), notices.past().stream().map(Notices.Past::title).toList());
        assertEquals(2, notices.unread());
        assertEquals(2, new Notices(() -> now, disk).past().size());
    }

    @Test void 답이_필요_없는_알림은_지난_알림에만_남는다() {
        notices.tell("앱의 알림");
        assertTrue(notices.waiting().isEmpty(), "모달과 시스템 알림은 기다리는 요청만 보인다");
        assertEquals(List.of("앱의 알림"), new Notices(() -> now, disk).past().stream().map(Notices.Past::title).toList());
    }

    /** 옛 판은 누르면 여는 자리("opens", 크래시 자동 보고 동의)를 줄에 적었다: 그런 파일도 줄을 잃지 않고 읽는다 */
    @Test void 옛_판의_여는_자리가_든_파일도_읽는다() {
        disk.save("[{\"at\":1,\"title\":\"크래시 보고\",\"outcome\":\"TOLD\",\"unread\":true,\"opens\":\"CRASH_REPORTS\"}]");
        assertEquals(List.of("크래시 보고"), new Notices(() -> now, disk).past().stream().map(Notices.Past::title).toList());
    }

    @Test void 깨진_파일이면_빈_목록으로_시작한다() {
        disk.text = "{깨짐";
        assertTrue(new Notices(() -> now, disk).past().isEmpty());
        disk.text = "[{\"at\":1,\"title\":\"t\",\"outcome\":\"모름\"}]";
        assertTrue(new Notices(() -> now, disk).past().isEmpty());
    }

    // ================= 비밀값을 치는 동안 =================
    @Test void 치는_동안은_시한을_넘겨_기다리되_상한이_있다() {
        long until = 100_000, idle = Notices.TYPING_MS, most = Notices.STRETCH_MS;
        assertEquals(idle - 1_000, Notices.stretch(until, until, until - 1_000), "마지막 글자부터 센다");
        assertTrue(Notices.stretch(until, until, until - idle) <= 0, "손을 멈춘 지 오래면 그대로 끝난다");
        assertEquals(1, Notices.stretch(until + most - 1, until, until + most - 1), "계속 쳐도 상한까지만");
        assertTrue(Notices.stretch(until + most, until, until + most) <= 0);
    }

    @Test void 치던_비밀값은_시한이_지나도_받는다() throws Exception {
        java.util.concurrent.FutureTask<Notices.Answer> asking = new java.util.concurrent.FutureTask<>(() -> notices.ask(PocketopRequest.secret("암호", "", ""), 300));
        new Thread(asking).start();
        while (notices.waiting().isEmpty()) Thread.sleep(1);
        long id = notices.waiting().get(0).id();
        notices.typed(id);
        Thread.sleep(600);
        assertNull(notices.outcome(id), "아직 기다린다");
        assertTrue(notices.enter(id, "abc".toCharArray()));
        assertEquals("abc", new String(asking.get().secret()));
        assertEquals(Outcome.ENTERED, notices.outcome(id));
    }

    @Test void 치지_않은_비밀값_요청은_시한에_끝난다() throws Exception {
        long other = notices.post(PocketopRequest.secret("다른 것", "", ""), a -> { });
        notices.typed(other);
        assertEquals(Outcome.EXPIRED, notices.ask(PocketopRequest.secret("암호", "", ""), 20).outcome());
    }

    // ================= 모달에 보일 것 =================
    private final ModalRule rule = new ModalRule();

    private ModalRule.Act update(long at) { return rule.update(notices.waiting(), at); }

    @Test void 모달은_온_차례로_하나씩_미룬_것은_다시_누를_때까지_뜨지_않는다() {
        assertEquals(ModalRule.Act.KEEP, update(0));
        long a = notices.post(PocketopRequest.approve("a", ""), x -> { });
        assertEquals(ModalRule.Act.SWAP, update(0));
        long b = notices.post(PocketopRequest.approve("b", ""), x -> { });
        assertEquals(ModalRule.Act.COUNT, update(0), "보이는 요청은 그대로, 수만 바뀐다");
        assertEquals(a, rule.shown().waiting().id());
        assertEquals(1, rule.shown().at());
        assertEquals(2, rule.shown().total());
        rule.later(notices.waiting());
        update(0);
        assertNull(rule.shown());
        long c = notices.post(PocketopRequest.approve("c", ""), x -> { });
        update(0);
        assertEquals(c, rule.shown().waiting().id(), "새로 온 것은 뜬다");
        rule.again(notices.waiting());
        notices.deny(a);
        update(0);
        assertEquals(b, rule.shown().waiting().id());
    }

    private static PocketopRequest offer() { return PocketopRequest.offer("offer", "옮길까요?", "", "옮기기", null); }

    @Test void 조용한_권유는_사람이_알림을_눌러야_뜬다() {
        long quiet = notices.post(offer(), x -> { });
        assertEquals(ModalRule.Act.KEEP, update(0));
        assertNull(rule.shown());
        assertEquals(1, notices.waiting().size(), "알림 타일과 시스템 알림에서는 기다린다");
        long b = notices.post(PocketopRequest.approve("b", ""), x -> { });
        update(0);
        assertEquals(b, rule.shown().waiting().id(), "뒤에 온 허용은 그대로 뜬다");
        notices.deny(b);
        update(0);
        assertNull(rule.shown(), "다른 창을 닫았다고 따라 뜨지 않는다");
        rule.again(notices.waiting());
        update(0);
        assertEquals(quiet, rule.shown().waiting().id());
        rule.reset();
        update(0);
        assertEquals(quiet, rule.shown().waiting().id(), "연 뒤에는 여느 요청과 같다");
        rule.later(notices.waiting());
        update(0);
        assertNull(rule.shown());
    }

    @Test void 시스템_알림을_눌러_앱이_처음_떠도_조용한_권유가_뜬다() {
        long quiet = notices.post(offer(), x -> { });
        rule.again(notices.waiting());   // 화면이 보이기 전, 첫 update 보다 먼저
        assertEquals(ModalRule.Act.SWAP, update(0));
        assertEquals(quiet, rule.shown().waiting().id());
    }

    @Test void 같은_일을_창으로_다시_물으면_바로_뜬다() {
        notices.post(offer(), x -> { });
        update(0);
        long loud = notices.post(PocketopRequest.act("offer", "옮길까요?", "", "옮기기"), x -> { });
        update(0);
        assertEquals(loud, rule.shown().waiting().id());
        assertEquals(1, notices.waiting().size());
    }

    @Test void 창이_바뀐_직후에_댄_손가락은_새_요청에_닿지_않는다() {
        // 사용자가 A 를 읽고 누르려는 순간 부른 쪽이 A 를 그만두면 같은 자리에 B 가 뜬다
        long a = notices.post(PocketopRequest.approve("우분투 교체", "keep_home = true"), x -> { });
        notices.post(PocketopRequest.approve("우분투 교체", "keep_home = false"), x -> { });
        update(1_000);
        assertTrue(rule.takes(5_000));
        notices.deny(a);
        assertEquals(ModalRule.Act.SWAP, update(5_000));
        assertFalse(rule.takes(4_990), "바뀌기 전에 댄 손가락은 늦게 떼도 받지 않는다");
        assertFalse(rule.takes(5_000 + ModalRule.GUARD_MS - 1));
        assertTrue(rule.takes(5_000 + ModalRule.GUARD_MS));
    }

    @Test void 뒤에_새_요청이_와도_보던_창의_누름은_그대로_받는다() {
        notices.post(PocketopRequest.approve("a", ""), x -> { });
        update(0);
        notices.post(PocketopRequest.approve("b", ""), x -> { });
        assertEquals(ModalRule.Act.COUNT, update(5_000));
        assertTrue(rule.takes(5_000), "요청을 잇달아 보내 거절을 막지 못한다");
    }

    private static PocketopRequest listed(String title) {
        return PocketopRequest.approve(title, "", new PocketopRequest.Checklist("무엇", null, "늘", List.of(new PocketopRequest.Group("명령", List.of("a", "b"), true))));
    }

    @Test void 긴_목록은_끝을_본_뒤에만_허용을_받는다() {
        notices.post(listed("확장"), x -> { });
        update(0);
        assertTrue(rule.unread());
        assertFalse(rule.saw(300, 301, 300, 1_000), "한 줄이라도 가려졌으면 아직이다");
        assertFalse(rule.saw(0, 0, 0, 1_000), "아직 그리지 않았다");
        assertFalse(rule.saw(400, 400, 0, 1_000), "목록의 자리가 없으면 본 것이 아니다");
        assertTrue(rule.unread());
        assertTrue(rule.saw(400, 400, 300, 5_000));
        assertFalse(rule.unread());
        assertFalse(rule.takes(5_000 + ModalRule.GUARD_MS - 1), "'더 보기' 를 이어 누르던 손가락이 '허용' 에 닿지 않는다");
        assertTrue(rule.takes(5_000 + ModalRule.GUARD_MS));
        assertFalse(rule.saw(400, 400, 300, 9_000), "다시 넘겨도 누름을 또 막지 않는다");
        assertTrue(rule.takes(9_000));
    }

    @Test void 목록을_본_것은_그_창에만_친다() {
        long a = notices.post(listed("a"), x -> { });
        notices.post(listed("b"), x -> { });
        update(0);
        assertTrue(rule.saw(10, 10, 10, 1_000));
        notices.deny(a);
        assertEquals(ModalRule.Act.SWAP, update(5_000));
        assertTrue(rule.unread(), "다음 확장의 목록은 다시 보아야 한다");
        assertTrue(rule.saw(10, 10, 10, 6_000));
        rule.later(notices.waiting());
        rule.again(notices.waiting());
        assertEquals(ModalRule.Act.SWAP, update(8_000));
        assertTrue(rule.unread(), "닫았다 다시 연 것도");
    }

    @Test void 목록이_없는_요청은_바로_허용할_수_있다() {
        notices.post(PocketopRequest.approve("a", ""), x -> { });
        update(0);
        assertFalse(rule.unread());
        assertFalse(rule.saw(1, 1, 1, 1_000));
    }

    @Test void 화면_잠금_안내는_닫을_때까지_다음_요청에_밀리지_않는다() {
        notices.post(PocketopRequest.approve("a", ""), x -> { });
        update(0);
        rule.guide(5_000);
        assertEquals(ModalRule.Act.KEEP, update(6_000));
        assertTrue(rule.guiding());
        assertFalse(rule.takes(5_100));
        rule.guided();
        assertEquals(ModalRule.Act.SWAP, update(7_000));
    }

    @Test void 막는_버튼이_없는_요청은_막지_못한다() {
        List<Outcome> got = new ArrayList<>();
        long plain = notices.post(PocketopRequest.act(null, "앞", "", "하기"), a -> got.add(a.outcome()));
        notices.block(plain);
        assertEquals(List.of(), got);
        long theirs = notices.post(PocketopRequest.act(null, "확장", "", "예").from("아니오", "받지 않기"), a -> got.add(a.outcome()));
        notices.block(theirs);
        assertEquals(List.of(Outcome.BLOCKED), got);
    }

    @Test void 거듭_알려도_다른_지난_알림을_밀어내지_않는다() {
        notices.deny(notices.post(PocketopRequest.act(null, "남을 것", "", "하기"), a -> { }));
        for (int i = 0; i < PastNotices.MAX * 2; i++) notices.tell("확장의 알림");
        assertEquals(List.of("확장의 알림", "남을 것"), notices.past().stream().map(Notices.Past::title).toList());
        assertEquals(1, notices.unread());
        assertEquals(2, new Notices(() -> now, disk).past().size(), "다시 떠도 읽힌다");
    }
}
