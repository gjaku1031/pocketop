package io.github.gjaku1031.pocketop.notice;

import static org.junit.jupiter.api.Assertions.*;

import io.github.gjaku1031.pocketop.notice.MonitorModalRule.Key;
import io.github.gjaku1031.pocketop.notice.MonitorModalRule.Side;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 모니터 모달이 창을 여닫고 키와 마우스를 쥐고 놓는 일. 어느 길로 가도 "창은 없는데 입력은 막힘" 과 "창은 있는데 안 들음" 이 없어야 한다:
 * 화면에 시킨 일을 그대로 옮긴 가짜 모니터를, 한 일마다 맞춰 본다 ({@link #check})
 */
class MonitorModalFlowTest {
    private static final long GUARD = ModalRule.GUARD_MS;

    private long now = 10_000;
    private final Notices notices = new Notices(() -> now, new PastNotices.Store() {
        @Override public String load() { return null; }
        @Override public void save(String text) { }
    });
    private final List<Notices.Answer> answers = new ArrayList<>();

    /** 모니터 화면 하나: 그려진 창과 쥔 입력 */
    private final class Monitor implements MonitorModalFlow.Screen {
        boolean on = true, held;
        MonitorModalRule.Card drawn;
        String count;
        final MonitorModalFlow flow = new MonitorModalFlow(notices, this);
        private final Runnable observer = () -> flow.refresh(now);

        void attach() { notices.addObserver(observer); flow.start(now); }
        void detach() { notices.removeObserver(observer); flow.stop(); }

        @Override public boolean enabled() { return on; }
        @Override public void open(MonitorModalRule.Card c) { assertNull(drawn, "창 위에 창"); drawn = c; count = c.count(); }
        @Override public void count(String c) { assertNotNull(drawn); count = c; }
        @Override public void close() { drawn = null; }
        @Override public void hold(boolean h) { assertNotEquals(held, h); held = h; }
    }

    private Monitor m = new Monitor();

    private void check() {
        assertEquals(m.drawn != null, m.held, "창이 떠 있는 동안에만 입력을 쥔다");
        assertEquals(m.held, m.flow.up());
        MonitorModalRule.Card c = m.flow.rule.card();
        assertEquals(c == null ? null : c.id(), m.drawn == null ? null : m.drawn.id(), "그려진 창이 답을 듣는 창이다");
        if (c != null) assertEquals(c.count(), m.count);
    }

    private long post(PocketopRequest r) { long id = notices.post(r, answers::add); check(); return id; }
    private void key(Key k) { now += GUARD; m.flow.key(k, true, now, now); check(); }
    private void click(Side s) { now += GUARD; m.flow.rule.press(s, now); m.flow.release(s, now); check(); }

    private static PocketopRequest install() { return PocketopRequest.approve("확장 설치", "my.ext 1.0.0"); }
    private static PocketopRequest act() { return PocketopRequest.act("key", "새 판 설치", "설치 창을 엽니다", "설치"); }

    @Test void 확인을_누르면_창이_닫히고_입력이_풀리고_요청은_폰에서_기다린다() {
        for (Runnable ok : List.<Runnable>of(() -> key(Key.YES), () -> click(Side.YES))) {
            m = new Monitor();
            m.attach();
            long id = post(install());
            assertTrue(m.held);
            ok.run();
            assertNull(m.drawn);
            assertFalse(m.held, "키와 마우스는 모니터 앱으로 돌아간다");
            assertTrue(answers.isEmpty(), "허락한 것이 아니다");
            assertEquals(id, notices.waiting().get(0).id());
            now += GUARD;
            m.flow.refresh(now);
            check();
            assertNull(m.drawn, "다시 뜨지 않는다");
            m.detach();
            notices.deny(id);
            answers.clear();
        }
    }

    @Test void 확인_뒤에_기다리는_다른_요청이_이어서_뜬다() {
        m.attach();
        post(install());
        long second = post(act());
        key(Key.YES);
        assertEquals(second, m.drawn.id());
        assertTrue(m.held);
        key(Key.NO);
        assertFalse(m.held);
        assertEquals(1, notices.waiting().size());
    }

    @Test void 확인_뒤에_새로_온_요청도_뜬다() {
        m.attach();
        post(install());
        key(Key.YES);
        long next = post(act());
        assertEquals(next, m.drawn.id());
        key(Key.YES);
        assertEquals(Outcome.ALLOWED, answers.get(0).outcome());
        assertFalse(m.held);
    }

    @Test void 거절하면_창이_닫히고_입력이_풀린다() {
        m.attach();
        post(install());
        key(Key.NO);
        assertFalse(m.held);
        assertEquals(Outcome.DENIED, answers.get(0).outcome());
    }

    @Test void 시간이_넘거나_부른_쪽이_그만두면_닫힌다() throws Exception {
        m.attach();
        assertEquals(Outcome.EXPIRED, notices.ask(install(), 1).outcome());
        check();
        assertFalse(m.held);
        post(act());
        notices.withdraw("key");
        check();
        assertFalse(m.held);
    }

    @Test void 확인으로_닫은_뒤에_시간이_넘어도_그대로다() {
        m.attach();
        long id = post(install());
        key(Key.YES);
        notices.deny(id);
        check();
        assertFalse(m.held);
    }

    @Test void 모니터가_빠지면_놓고_다시_붙으면_기다리는_것이_뜨고_듣는다() {
        m.attach();
        post(install());
        m.detach();
        check();
        assertFalse(m.held);
        notices.post(act(), answers::add);   // 모니터가 없는 동안 온 것
        m.flow.refresh(now);                 // 떼기 전에 보낸 늦은 알림
        check();
        assertFalse(m.held);
        m = new Monitor();
        m.attach();
        check();
        assertTrue(m.held);
        key(Key.NO);
        assertEquals(1, answers.size());
    }

    @Test void 설정을_끄면_닫히고_켜면_다시_뜬다() {
        m.attach();
        post(install());
        m.on = false;
        m.flow.refresh(now);
        check();
        assertFalse(m.held);
        m.on = true;
        m.flow.refresh(now);
        check();
        assertTrue(m.held);
    }

    /** 사람과 앱이 할 수 있는 일을 아무 차례로나 이어도 어긋나지 않는다 */
    @Test void 어떤_차례로도_창과_쥔_입력이_어긋나지_않는다() {
        for (int seed = 0; seed < 300; seed++) {
            Random r = new Random(seed);
            m = new Monitor();
            m.attach();
            StringBuilder did = new StringBuilder("씨앗 " + seed + ":");
            for (int i = 0; i < 40; i++) {
                int what = r.nextInt(10);
                did.append(' ').append(what);
                now += r.nextBoolean() ? GUARD : 50;
                List<Notices.Waiting> w = notices.waiting();
                switch (what) {
                    case 0: notices.post(install(), answers::add); break;
                    case 1: notices.post(act(), answers::add); break;
                    case 2: notices.post(PocketopRequest.secret("비밀번호", "", "비밀번호"), answers::add); break;
                    case 3: m.flow.key(Key.YES, true, now, now); break;
                    case 4: m.flow.key(Key.NO, true, now, now); break;
                    case 5: m.flow.rule.press(Side.YES, now); m.flow.release(Side.YES, now); break;
                    case 6: if (!w.isEmpty()) notices.deny(w.get(r.nextInt(w.size())).id()); break;
                    case 7: m.on = !m.on; m.flow.refresh(now); break;
                    case 8: m.detach(); check(); m = new Monitor(); m.attach(); break;
                    default: m.flow.key(Key.OTHER, true, now, now); break;
                }
                try { check(); } catch (AssertionError e) { throw new AssertionError(did.toString(), e); }
            }
            m.detach();
            for (Notices.Waiting w : notices.waiting()) notices.deny(w.id());
        }
    }
}
