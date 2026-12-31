package io.github.gjaku1031.pocketop.clip;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.connectrace.ClipDoor;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 폰에서 다른 앱을 쓰는 동안 복사한 글: Pocketop 으로 돌아오지 않아도 데스크탑에 간다 (ADR-0079) */
class ClipAwayTest {
    /** 안드로이드의 클립보드: 앞에 있는 앱만 읽고 바뀜을 듣는다. 셸의 상주는 언제나 듣는다 */
    private final class Phone {
        String clip;
        /** blocked: 안드로이드가 셸에 읽히지 않는다. 예외 없이 비었다고 답한다 */
        boolean secret, blocked, pocketopInFront = true;

        void copy(String text) { copy(text, false); }
        void copy(String text, boolean secret) {
            clip = text;
            this.secret = secret;
            if (pocketopInFront) relay.phoneChanged(text);
            if (resident != null) tell(resident);
        }
        void tell(ClipAway.Events to) {
            if (blocked || locked) to.skipped(ClipDoor.Skip.NONE);
            else if (secret) to.skipped(ClipDoor.Skip.SECRET);
            else to.text(clip);
        }
        /** 다른 앱을 연다. 키보드와 마우스는 모니터에 남아 있다 */
        void openOtherApp() { pocketopInFront = false; away.want(true); }
        /** ClipboardHub.focused 와 같은 차례 */
        void backToPocketop() { pocketopInFront = true; away.want(false); if (clip != null) relay.phoneChanged(clip); }
    }

    private final List<String> desktop = new ArrayList<>(), logs = new ArrayList<>();
    private final ClipRelay relay = new ClipRelay(new ClipRelay.Out() {
        @Override public void send(ClipRelay.Side to, String text, boolean secret, Runnable delivered) {
            if (to != ClipRelay.Side.DESKTOP) return;
            desktop.add(text);
            delivered.run();
        }
        @Override public void toPhone(String text, boolean secret) { }
        @Override public void log(String line) { logs.add(line); }
    });
    /** 상주가 살아 있나, 지금 붙은 연결, 끊은 뒤에도 쥐고 있는 마지막 연결 */
    private boolean alive = true;
    /** 폰이 잠겼다: 안드로이드가 누구에게도 클립보드가 비었다고 답한다 */
    private boolean locked;
    private ClipAway.Events resident, last;
    private int opened;
    private Runnable retry;
    private long retryMs;
    private final Phone phone = new Phone();
    private final ClipAway away = new ClipAway(events -> {
        opened++;
        last = events;
        if (alive) {
            resident = events;
            events.ready();
            if (phone.clip != null) phone.tell(events);
        } else events.ended(new ClipDoor.WatchEnd(false, "상주에 닿지 못함 (ConnectException)"));
        return () -> resident = null;
    }, new ClipAway.Out() {
        @Override public void text(String text) { relay.phoneChanged(text); }
        @Override public boolean expectsText() { return relay.phone() != null && !locked; }
        @Override public void log(String line) { logs.add(line); }
    }, new ClipAway.Timer() {
        @Override public void set(long delayMs, Runnable r) { retry = r; retryMs = delayMs; }
        @Override public void cancel() { retry = null; }
    });

    @Test void 다른_앱에서_복사한_글이_돌아오기_전에_데스크탑에_간다() {
        phone.copy("먼저 있던 글");
        phone.openOtherApp();
        phone.copy("다른 앱에서 복사");
        phone.copy("하나 더");
        assertEquals(List.of("먼저 있던 글", "다른 앱에서 복사", "하나 더"), desktop);
        phone.backToPocketop();
        assertEquals(3, desktop.size(), "돌아와서 같은 글을 또 보내지 않는다");
        assertEquals(ClipAway.State.OK, away.state());
    }

    @Test void 앞에_있는_동안에는_상주에게서_듣지_않는다() {
        phone.copy("글");
        assertEquals(0, opened);
        phone.openOtherApp();
        away.want(true);   // 같은 말
        assertEquals(1, opened);
        phone.backToPocketop();
        assertNull(resident);
    }

    @Test void 비밀로_표시된_글은_돌아온_뒤에_전처럼_간다() {
        phone.openOtherApp();
        phone.copy("암호", true);
        assertEquals(List.of(), desktop);
        phone.backToPocketop();
        assertEquals(List.of("암호"), desktop);
        assertTrue(logs.stream().noneMatch(l -> l.contains("암호")));
    }

    @Test void 상주가_없으면_까닭이_남고_다시_뜨면_이어진다() {
        alive = false;
        phone.openOtherApp();
        phone.copy("놓친 글");
        assertEquals(List.of(), desktop);
        assertEquals(ClipAway.State.NO_HELPER, away.state());
        assertTrue(away.state().why(120) != null);
        assertTrue(!away.state().why(60).equals(away.state().why(120)), "60Hz 면 상주를 띄우지 않는다고 말한다");
        Runnable r = retry;
        r.run();
        assertEquals(ClipAway.RETRY_MS * 2, retryMs);
        assertEquals(1, logs.stream().filter(l -> l.contains("듣지 못함")).count(), "같은 까닭은 한 줄");
        alive = true;
        retry.run();
        assertEquals(List.of("놓친 글"), desktop);
        assertNull(away.state().why(120));
    }

    @Test void 돌아오면_다시_붙지_않고_늦게_온_것도_버린다() {
        phone.openOtherApp();
        ClipAway.Events old = last;
        phone.backToPocketop();
        old.text("늦은 글");
        old.ended(new ClipDoor.WatchEnd(false, "끊김"));
        assertEquals(List.of(), desktop);
        assertNull(retry);
        assertEquals(ClipAway.State.OK, away.state());
    }

    @Test void 폰을_잠가_비어_보이는_것은_막힌_것이_아니다() {
        phone.copy("글");
        locked = true;
        phone.openOtherApp();
        assertEquals(ClipAway.State.OK, away.state());
        assertNull(away.state().why(120));
    }

    @Test void 글이_있는데_상주에게_비어_보이면_읽히지_않는_것으로_본다() {
        phone.openOtherApp();
        last.skipped(ClipDoor.Skip.NONE);
        assertEquals(ClipAway.State.OK, away.state(), "앱도 본 글이 없으면 정말 빈 것이다");
        phone.backToPocketop();
        phone.copy("글");
        phone.blocked = true;
        phone.openOtherApp();
        assertEquals(ClipAway.State.REFUSED, away.state());
        phone.blocked = false;
        phone.copy("새 글");
        assertEquals(ClipAway.State.OK, away.state());
        last.skipped(ClipDoor.Skip.NONE);
        assertEquals(ClipAway.State.OK, away.state(), "한 번 읽힌 뒤에 비면 안드로이드가 오래된 글을 지운 것이다");
    }
}
