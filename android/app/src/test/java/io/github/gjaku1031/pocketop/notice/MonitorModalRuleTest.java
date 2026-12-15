package io.github.gjaku1031.pocketop.notice;

import static org.junit.jupiter.api.Assertions.*;

import android.view.KeyEvent;

import io.github.gjaku1031.pocketop.notice.MonitorModalRule.Key;
import io.github.gjaku1031.pocketop.notice.MonitorModalRule.Reply;
import io.github.gjaku1031.pocketop.notice.MonitorModalRule.Side;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 모니터 모달의 규칙 (#19): 무엇이 뜨고, 모니터의 키와 마우스가 무엇을 끝낼 수 있는지 */
class MonitorModalRuleTest {
    private static final long GUARD = ModalRule.GUARD_MS;

    private long now = 10_000;
    private final Notices notices = new Notices(() -> now, new PastNotices.Store() {
        @Override public String load() { return null; }
        @Override public void save(String text) { }
    });
    private final MonitorModalRule rule = new MonitorModalRule();
    private final List<Notices.Answer> answers = new ArrayList<>();

    private long post(PocketopRequest r) {
        long id = notices.post(r, answers::add);
        rule.update(notices.waiting(), true, now);
        return id;
    }

    private static PocketopRequest act() { return PocketopRequest.act(null, "새 판 설치", "설치 창을 엽니다", "설치"); }

    /** 창이 뜬 뒤 손을 멈추고 읽을 만큼 지났다 */
    private void read() { now += GUARD; }

    /** 모달이 한 답을 코어에 옮긴다 ({@code MonitorModal} 이 하는 일 그대로) */
    private void apply(Reply r) {
        long id = rule.card().id();
        switch (r) {
            case ACT: assertTrue(notices.act(id)); break;
            case DENY: notices.deny(id); break;
            case SEEN: rule.seen(); break;
            default: break;
        }
        rule.update(notices.waiting(), true, now);
    }

    // ================= 모니터에서 끝낼 수 있는 것 =================
    @Test void 하기는_Enter_로_끝난다() {
        post(act());
        assertEquals("설치", rule.card().yes().text());
        read();
        apply(rule.key(Key.YES, true, now));
        assertEquals(Outcome.ALLOWED, answers.get(0).outcome());
        assertNull(rule.card(), "끝난 요청의 창은 닫힌다");
    }

    @Test void 조용한_권유는_모니터에_뜨지_않는다() {
        post(PocketopRequest.offer("offer", "옮길까요?", "", "옮기기", null));
        assertNull(rule.card(), "치던 키를 가져가지 않는다");
        assertEquals(1, notices.waiting().size(), "폰에서는 기다린다");
        post(act());
        assertEquals("", rule.card().count(), "모니터에 없는 것은 세지 않는다");
    }

    @Test void 요청이_정한_거절의_글을_그대로_보인다() {
        post(PocketopRequest.act(null, "새 판 설치", "설치 창을 엽니다", "설치", "나중에(종료 때)"));
        assertEquals("나중에(종료 때)", rule.card().no().text());
    }

    @Test void Esc_는_어느_종류든_거절이다() {
        for (PocketopRequest r : List.of(act(), PocketopRequest.approve("다 지우기", "홈까지"), PocketopRequest.secret("백업 비밀번호", "값은 밖으로 안 나갑니다", "비밀번호"))) {
            answers.clear();
            post(r);
            read();
            apply(rule.key(Key.NO, true, now));
            assertEquals(Outcome.DENIED, answers.get(0).outcome(), r.kind().name());
        }
    }

    @Test void 허용과_비밀값은_모니터의_키로_끝나지_않는다() {
        for (PocketopRequest r : List.of(PocketopRequest.approve("다 지우기", "홈까지"), PocketopRequest.allow("고친 확장", "바뀌는 파일", new PocketopRequest.Checklist("", null, "", List.of())), PocketopRequest.secret("백업 비밀번호", "값은 밖으로 안 나갑니다", "비밀번호"))) {
            long id = post(r);
            assertNotEquals(0, rule.card().phone(), "폰에서 하라는 글이 있다");
            read();
            Reply reply = rule.key(Key.YES, true, now);
            assertEquals(Reply.SEEN, reply, r.kind().name());
            apply(reply);
            assertTrue(answers.isEmpty(), "요청은 폰에서 계속 기다린다");
            assertNull(rule.card(), "모니터의 창만 닫혔다");
            assertFalse(notices.act(id), "모니터의 '하기' 길로도 끝나지 않는다");
            assertEquals(1, notices.waiting().size());
            notices.deny(id);
            answers.clear();
        }
    }

    @Test void 비밀값을_폰에서_받는_동안에는_버튼을_그리지_않는다() {
        assertFalse(rule.buttons(true), "창이 없다");
        long id = post(PocketopRequest.secret("백업 비밀번호", "값은 밖으로 안 나갑니다", "비밀번호"));
        assertFalse(rule.buttons(false), "키는 폰의 입력칸으로 간다");
        assertTrue(rule.buttons(true), "폰의 창만 닫았다: 모니터에서 닫을 길이 보여야 한다");
        notices.deny(id);
        for (PocketopRequest r : List.of(act(), PocketopRequest.approve("다 지우기", "홈까지"))) {
            id = post(r);
            assertTrue(rule.buttons(false) && rule.buttons(true), r.kind().name());
            notices.deny(id);
        }
    }

    @Test void 답에는_허용도_넣기도_없다() {
        // 모니터의 키와 마우스가 낼 수 있는 답의 전부. 여기에 허용이 생기면 생체 확인을 돌아가는 길이 된다 (ADR-0038)
        assertArrayEquals(new Reply[]{Reply.NONE, Reply.ACT, Reply.DENY, Reply.SEEN}, Reply.values());
    }

    // ================= 치던 글이 답이 되지 않게 =================
    @Test void 창이_바뀐_직후의_키는_받지_않는다() {
        post(act());
        now += GUARD - 1;
        assertEquals(Reply.NONE, rule.key(Key.YES, true, now));
        assertTrue(answers.isEmpty());
    }

    @Test void 치던_글에_이어_친_Enter_는_답이_아니다() {
        post(act());
        read();
        // "ls" 를 치고 바로 Enter
        assertEquals(Reply.NONE, rule.key(Key.OTHER, true, now));
        now += 150;
        assertEquals(Reply.NONE, rule.key(Key.OTHER, true, now));
        now += 150;
        assertEquals(Reply.NONE, rule.key(Key.YES, true, now), "마지막 글자에서 0.15초 뒤의 Enter");
        // 빈 줄을 내려고 이어 친 Enter 도, 몇 번을 쳐도
        for (int i = 0; i < 10; i++) {
            now += 200;
            assertEquals(Reply.NONE, rule.key(Key.YES, true, now), i + "번째 이어 친 Enter");
        }
        // 손을 멈추고 창을 읽은 뒤의 Enter 만 답이다
        read();
        assertEquals(Reply.ACT, rule.key(Key.YES, true, now));
    }

    @Test void 누르고_있던_키의_반복은_답이_아니고_글을_치는_중으로_센다() {
        post(act());
        read();
        assertEquals(Reply.NONE, rule.key(Key.YES, false, now), "창이 뜨기 전부터 누르고 있던 Enter 의 반복");
        now += GUARD - 1;
        assertEquals(Reply.NONE, rule.key(Key.YES, true, now), "반복이 멎고 바로 친 Enter");
    }

    @Test void 수식키와_같이_누른_Enter_와_Esc_는_답이_아니다() {
        assertEquals(Key.YES, MonitorModalRule.keyOf(KeyEvent.KEYCODE_ENTER, true));
        assertEquals(Key.YES, MonitorModalRule.keyOf(KeyEvent.KEYCODE_NUMPAD_ENTER, true));
        assertEquals(Key.NO, MonitorModalRule.keyOf(KeyEvent.KEYCODE_ESCAPE, true));
        assertEquals(Key.OTHER, MonitorModalRule.keyOf(KeyEvent.KEYCODE_ENTER, false));
        assertEquals(Key.OTHER, MonitorModalRule.keyOf(KeyEvent.KEYCODE_ESCAPE, false));
        assertEquals(Key.OTHER, MonitorModalRule.keyOf(KeyEvent.KEYCODE_SPACE, true));
        assertEquals(Key.OTHER, MonitorModalRule.keyOf(KeyEvent.KEYCODE_Y, true));
    }

    @Test void 창이_없으면_키는_아무_일도_하지_않는다() {
        assertEquals(Reply.NONE, rule.key(Key.YES, true, now));
    }

    // ================= 무엇이 뜨는가 =================
    @Test void 코드_보이기는_모니터에_뜨지_않고_수에도_들지_않는다() {
        post(PocketopRequest.show("pin", "PC 페어링", "이 번호를 넣으세요", "1234"));
        assertNull(rule.card());
        post(act());
        assertEquals("", rule.card().count());
        post(PocketopRequest.approve("다 지우기", "홈까지"));
        assertEquals("1/2", rule.card().count());
    }

    @Test void 설정이_꺼져_있으면_뜨지_않고_켜면_뜬다() {
        notices.post(act(), answers::add);
        assertEquals(ModalRule.Act.KEEP, rule.update(notices.waiting(), false, now));
        assertNull(rule.card());
        assertEquals(ModalRule.Act.SWAP, rule.update(notices.waiting(), true, now));
        assertNotNull(rule.card());
        assertEquals(ModalRule.Act.SWAP, rule.update(notices.waiting(), false, now), "떠 있던 창은 끄면 닫힌다");
        assertNull(rule.card());
    }

    @Test void 확인으로_닫은_요청은_다시_뜨지_않고_다음_요청이_뜬다() {
        long first = post(PocketopRequest.approve("다 지우기", "홈까지"));
        long second = post(act());
        assertEquals(first, rule.card().id());
        read();
        apply(rule.key(Key.YES, true, now));
        assertEquals(second, rule.card().id());
        assertEquals("2/2", rule.card().count(), "폰에서 기다리는 것까지 센다");
        // 바뀐 창도 뜬 직후에는 받지 않는다: 앞 창에 친 Enter 를 누르고 있다
        assertEquals(Reply.NONE, rule.key(Key.YES, true, now));
        read();
        apply(rule.key(Key.YES, true, now));
        assertNull(rule.card(), "확인으로 닫은 첫 요청은 다시 뜨지 않는다");
        assertEquals(first, notices.waiting().get(0).id());
    }

    @Test void 폰에서_답하면_모니터의_창이_닫힌다() {
        long id = post(PocketopRequest.approve("다 지우기", "홈까지"));
        assertNotNull(rule.card());
        notices.deny(id);   // 폰 모달의 거절
        assertEquals(ModalRule.Act.SWAP, rule.update(notices.waiting(), true, now));
        assertNull(rule.card());
    }

    // ================= 마우스 =================
    @Test void 마우스는_누른_버튼에서_떼야_답이다() {
        post(act());
        read();
        rule.press(Side.YES, now);
        assertEquals(Side.YES, rule.armed());
        assertEquals(Reply.NONE, rule.release(null), "버튼 밖으로 끌고 나가 뗐다");
        rule.press(Side.YES, now);
        assertEquals(Reply.NONE, rule.release(Side.NO), "다른 버튼에서 뗐다");
        rule.press(null, now);
        assertEquals(Reply.NONE, rule.release(Side.YES), "밖에서 눌러 버튼으로 끌고 왔다");
        rule.press(Side.NO, now);
        assertEquals(Reply.DENY, rule.release(Side.NO));
        rule.press(Side.YES, now);
        assertEquals(Reply.ACT, rule.release(Side.YES));
    }

    @Test void 창이_바뀐_직후의_마우스_누름은_받지_않는다() {
        post(act());
        now += GUARD - 1;
        rule.press(Side.YES, now);
        assertNull(rule.armed());
        assertEquals(Reply.NONE, rule.release(Side.YES));
    }

    @Test void 버튼을_누른_사이_창이_바뀌면_뗌은_새_창의_답이_아니다() {
        long first = post(act());
        post(act());
        read();
        rule.press(Side.YES, now);
        notices.deny(first);   // 부른 쪽이 그만뒀거나 폰에서 답했다: 그 자리에 다음 요청이 뜬다
        assertEquals(ModalRule.Act.SWAP, rule.update(notices.waiting(), true, now));
        assertEquals(Reply.NONE, rule.release(Side.YES));
        assertEquals(1, notices.waiting().size());
    }

    @Test void 허용_요청의_확인_버튼도_모니터의_창만_닫는다() {
        post(PocketopRequest.approve("다 지우기", "홈까지"));
        read();
        rule.press(Side.YES, now);
        assertEquals(Reply.SEEN, rule.release(Side.YES));
    }
}
