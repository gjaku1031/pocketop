package io.github.gjaku1031.pocketop.notice;

import android.util.Log;

/**
 * 모니터 모달이 무엇을 그리고 언제 모니터의 키와 마우스를 쥐는지 (ADR-0038). 요청의 줄({@link Notices})과 규칙({@link MonitorModalRule})을
 * 화면({@link Screen})에 잇는다. 그려 둔 창과 쥔 입력은 늘 규칙이 지금 보이는 요청에서 나온다 ({@link #show}): 무엇이 그것을 바꿨는지는 가리지 않는다.
 * 안드로이드 API 를 쓰지 않는다 (로그만, 단위 시험). 메인 스레드 전용.
 */
public final class MonitorModalFlow {
    /** 모니터 화면 쪽 */
    public interface Screen {
        /**
         * 설정 '모니터에서도 알림 받기' 가 켜져 있다
         *
         * @return 켜져 있으면 참
         */
        boolean enabled();
        /**
         * 창을 그린다 (떠 있던 창은 갈아 끼운다).
         *
         * @param c 그릴 창
         */
        void open(MonitorModalRule.Card c);
        /**
         * 떠 있는 창의 차례만 고친다
         *
         * @param count "2/3" 같은 차례 글, 하나뿐이면 빈 글
         */
        void count(String count);
        /** 떠 있는 창을 닫는다. */
        void close();
        /**
         * 모니터 앱으로 가던 키와 마우스를 쥐거나 놓는다 (바뀔 때만)
         *
         * @param on 쥐면 참, 놓으면 거짓
         */
        void hold(boolean on);
    }

    public final MonitorModalRule rule = new MonitorModalRule();
    private final Notices notices;
    private final Screen screen;
    private boolean started, up;
    /** 화면에 그려 둔 창. 없으면 null */
    private MonitorModalRule.Card drawn;

    /**
     * 모니터 모달의 흐름을 만든다. 그리기는 {@link #start} 부터다.
     *
     * @param notices 요청의 줄 (답도 여기에 낸다)
     * @param screen  모니터 화면 쪽
     */
    public MonitorModalFlow(Notices notices, Screen screen) {
        this.notices = notices;
        this.screen = screen;
    }

    /**
     * 모니터 화면이 떴다: 지금 기다리는 요청을 보고 창을 그린다.
     *
     * @param now 지금 (ms)
     */
    public void start(long now) {
        started = true;
        refresh(now);
    }

    /** 모니터 화면이 닫혔다 */
    public void stop() {
        started = false;
        rule.reset();
        show(null);
    }

    /**
     * 창이 떠 있다 = 키와 마우스를 쥐고 있다
     *
     * @return 떠 있으면 참
     */
    public boolean up() { return up; }

    /**
     * 창이 떠 있는 동안의 키 누름 하나 ({@link MonitorModalRule#key})
     *
     * @param k     누른 키의 뜻 ({@link MonitorModalRule#keyOf})
     * @param first 반복이 아닌 첫 누름
     * @param at    누른 때 (ms)
     * @param now   지금 (ms)
     */
    public void key(MonitorModalRule.Key k, boolean first, long at, long now) { reply(rule.key(k, first, at), now); }

    /**
     * 마우스 왼쪽 버튼을 뗐다 ({@link MonitorModalRule#release})
     *
     * @param on  커서 아래의 버튼, 없으면 null
     * @param now 지금 (ms)
     */
    public void release(MonitorModalRule.Side on, long now) { reply(rule.release(on), now); }

    private void reply(MonitorModalRule.Reply r, long now) {
        MonitorModalRule.Card c = rule.card();
        if (c == null || r == MonitorModalRule.Reply.NONE) return;
        Log.i("PocketopNotice", "모니터 모달의 답 " + r + ": " + c.title());
        switch (r) {
            case ACT: notices.act(c.id()); break;
            case DENY: notices.deny(c.id()); break;
            case SEEN: rule.seen(); break;
            default: break;
        }
        // 줄이 바뀐 알림은 뒤에 온다 (화면은 그것을 post 한다): 바로 이어 오는 키가 닫힌 창의 것으로 가지 않게 여기서 맞춘다
        refresh(now);
    }

    /**
     * 기다리는 줄이나 설정이 바뀌었다
     *
     * @param now 지금 (ms)
     */
    public void refresh(long now) {
        if (!started) return;
        rule.update(notices.waiting(), screen.enabled(), now);
        show(rule.card());
    }

    /** 화면을 그 창에 맞춘다. 입력은 창이 있는 동안에만 쥔다 */
    private void show(MonitorModalRule.Card next) {
        MonitorModalRule.Card was = drawn;
        drawn = next;
        if (was != null && next != null && was.id() == next.id()) {
            if (!was.count().equals(next.count())) screen.count(next.count());
            return;
        }
        if (was != null) screen.close();
        if (next != null) screen.open(next);
        if (up == (next != null)) return;
        up = next != null;
        screen.hold(up);
    }
}
