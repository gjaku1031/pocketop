package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.pacesetter.WirelessOffCheck.Seen;
import io.github.gjaku1031.pocketop.shellworker.WorkerDoor;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

/** 무선 디버깅을 스스로 끈 뒤의 확인: 상주가 죽었을 때만 되돌리고, 사람이 끈 것은 다시 켜지 않는다 */
class WirelessOffCheckTest {
    private static WorkerDoor.Reply unreached(String why) { return new WorkerDoor.Reply(false, 0, "", why); }
    private static final WorkerDoor.Reply ANSWERED = new WorkerDoor.Reply(true, 0, "/a.apk", null);
    private static final WorkerDoor.Reply REFUSED = unreached(WorkerDoor.GONE);
    /** 살아 있어도 난다: 앱의 서명이 상주의 인증 시한을 넘겨 상주가 끊었다 */
    private static final WorkerDoor.Reply CUT = unreached("닿지 못함 (IOException)");
    private static final WorkerDoor.Reply WITHHELD = unreached("맡기지 않음 (무선 디버깅 쓰지 않음)");

    /** 시계를 손으로 돌리는 폰 */
    private static final class Fake implements WirelessOffCheck.Phone {
        private record Due(long at, Runnable r) { }

        final List<Due> due = new ArrayList<>();
        final List<Boolean> restored = new ArrayList<>();
        /** 차례대로 돌려줄 답. 하나 남으면 그것을 되풀이한다 */
        final List<WorkerDoor.Reply> replies = new ArrayList<>();
        long now;
        int asked;
        boolean use = true;
        Known usb = Known.ON;
        /** 물은 뒤 답이 메인 스레드에 오기 전에 일어나는 일 */
        Runnable whileAsking = () -> { };

        @Override public void ask(Consumer<Seen> then) {
            asked++;
            Seen s = WirelessOffCheck.seen(replies.size() > 1 ? replies.remove(0) : replies.get(0));
            whileAsking.run();
            then.accept(s);
        }
        @Override public void later(long ms, Runnable r) { due.add(new Due(now + ms, r)); }
        @Override public boolean mayTurnOn() { return use; }
        @Override public Known usb() { return usb; }
        @Override public void restore(boolean kills) { restored.add(kills); }
        @Override public void log(String line) { }

        void pass(long ms) {
            long end = now + ms;
            while (true) {
                Due next = due.stream().min(Comparator.comparingLong(Due::at)).orElse(null);
                if (next == null || next.at() > end) break;
                due.remove(next);
                now = next.at();
                next.r().run();
            }
            now = end;
        }
    }

    private final Fake phone = new Fake();
    private final WirelessOffCheck check = new WirelessOffCheck(phone);

    private void turnedOff(WorkerDoor.Reply... replies) {
        phone.replies.clear();
        phone.replies.addAll(List.of(replies));
        check.begin();
    }

    @Test void 상주가_살아_있으면_두_번_보고_그대로_둔다() {
        turnedOff(ANSWERED);
        phone.pass(10_000);
        assertTrue(check.running());
        phone.pass(60_000);
        assertFalse(check.running());
        assertEquals(2, phone.asked);
        assertEquals(List.of(), phone.restored);
    }

    @Test void 상주가_죽었으면_표시하고_되돌린다() {
        turnedOff(REFUSED);
        phone.pass(WirelessOffCheck.CHECK1_MS + WirelessOffCheck.AGAIN_MS);
        assertEquals(List.of(true), phone.restored, "첫 확인에서 바로: 상주 없이 30초를 두지 않는다");
        assertFalse(check.running());
        assertEquals(2, phone.asked);
        phone.pass(60_000);
        assertEquals(1, phone.restored.size());
    }

    @Test void 한_번_닿지_않은_것으로는_표시하지_않는다() {
        turnedOff(REFUSED, ANSWERED);
        phone.pass(60_000);
        assertEquals(List.of(), phone.restored);
        assertFalse(check.running());
        turnedOff(ANSWERED, REFUSED, ANSWERED);   // 마지막 확인에서도 같다
        phone.pass(60_000);
        assertEquals(List.of(), phone.restored);
        assertFalse(check.running());
    }

    @Test void 답이_끊긴_것은_죽음이_아니다() {
        turnedOff(CUT, ANSWERED);
        phone.pass(60_000);
        assertEquals(List.of(), phone.restored);
        turnedOff(CUT);
        phone.pass(60_000);
        assertEquals(List.of(false), phone.restored, "끝까지 모르면 되돌리되 표시하지 않는다");
        assertFalse(check.running());
    }

    @Test void USB_디버깅까지_꺼서_죽은_것은_이_폰의_탓이_아니다() {
        turnedOff(REFUSED);
        phone.usb = Known.OFF;
        check.usbChanged();
        phone.pass(60_000);
        assertEquals(List.of(), phone.restored, "사람이 둘 다 껐다: 켜지도 않는다");
        phone.usb = Known.ON;
        turnedOff(REFUSED);
        phone.usb = Known.OFF;
        check.usbChanged();
        phone.usb = Known.ON;
        check.usbChanged();
        phone.pass(60_000);
        assertEquals(List.of(false), phone.restored, "껐다 다시 켰다: 되돌리되 표시하지 않는다");
    }

    @Test void USB_디버깅을_가리는_폰에서도_표시한다() {
        // 안드로이드 17: 상주가 죽으면 들어서 안 값도 사라져 모름이다. 바뀐 적이 없으면 켜진 채다. 표시하지 않으면 끄고 켜기를 되풀이한다
        turnedOff(REFUSED);
        phone.usb = Known.UNKNOWN;
        phone.pass(60_000);
        assertEquals(List.of(true), phone.restored);
        phone.restored.clear();
        phone.usb = Known.ON;
        turnedOff(REFUSED);
        phone.usb = Known.UNKNOWN;
        check.usbChanged();
        phone.pass(60_000);
        assertEquals(List.of(), phone.restored, "그사이 바뀌었다: 껐을 수 있다");
    }

    @Test void 사람이_무선_디버깅을_끄면_확인을_거두고_다시_켜지_않는다() {
        turnedOff(REFUSED);
        phone.pass(2_000);
        phone.use = false;
        check.cancel("무선 디버깅 쓰지 않음");
        phone.pass(60_000);
        assertEquals(List.of(), phone.restored, "표시도 켜기도 하지 않는다");
        assertEquals(0, phone.asked);
    }

    @Test void 묻는_사이에_꺼도_다시_켜지_않는다() {
        turnedOff(REFUSED);
        phone.whileAsking = () -> phone.use = false;
        phone.pass(60_000);
        assertEquals(List.of(), phone.restored);
        assertFalse(check.running());
    }

    @Test void 앱이_묻지_않은_것은_죽음이_아니다() {
        turnedOff(WITHHELD);
        phone.pass(60_000);
        assertEquals(List.of(), phone.restored);
        assertFalse(check.running(), "볼 까닭이 없어졌다");
    }

    @Test void 거둔_확인이_다음_확인에_끼지_않는다() {
        turnedOff(ANSWERED);
        phone.pass(2_000);
        check.cancel("무선 디버깅 쓰지 않음");
        phone.pass(20_000);
        turnedOff(ANSWERED);   // 다시 쓰기로 하고 또 껐다: 앞 확인의 30초째는 이 확인의 8초째다
        phone.pass(10_000);
        assertTrue(check.running(), "앞 확인의 마지막 차례가 이 확인을 끝내지 않는다");
        assertEquals(1, phone.asked);
    }

    @Test void 답의_뜻() {
        // 리뷰 R4: 바쁨을 죽음으로 보아 영구 표시하지 않는다
        assertEquals(Seen.ALIVE, WirelessOffCheck.seen(ANSWERED));
        assertEquals(Seen.ALIVE, WirelessOffCheck.seen(new WorkerDoor.Reply(true, 0, "", WorkerDoor.BUSY)));
        assertEquals(Seen.ALIVE, WirelessOffCheck.seen(new WorkerDoor.Reply(true, 0, "", WorkerDoor.LIMIT)));
        assertEquals(Seen.DEAD, WirelessOffCheck.seen(REFUSED));
        assertEquals(Seen.UNKNOWN, WirelessOffCheck.seen(unreached(WorkerDoor.NO_KEY)), "앱 탓: 상주가 죽었는지 모른다");
        assertEquals(Seen.UNKNOWN, WirelessOffCheck.seen(CUT));
        assertEquals(Seen.UNKNOWN, WirelessOffCheck.seen(unreached("일꾼 상주가 잇달아 답하지 않음")), "잇단 바쁨");
        assertEquals(Seen.NOT_ASKED, WirelessOffCheck.seen(WITHHELD));
    }
}
