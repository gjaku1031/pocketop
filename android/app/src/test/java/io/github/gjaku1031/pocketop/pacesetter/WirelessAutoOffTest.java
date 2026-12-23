package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.settings.CommandLocked;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.ServerLocked;
import io.github.gjaku1031.pocketop.shellworker.WorkerDoor;
import io.github.gjaku1031.pocketop.text.TestTexts;

import org.junit.jupiter.api.Test;

/** 셸 상주가 다 살면 무선 디버깅 스스로 끄기 (결정 131) (door-narrow 3): 조건이 모두 맞을 때만, 끈 뒤 상주가 답하지 않으면 되돌린다 */
class WirelessAutoOffTest {
    /** blocker(설정, 표시, USB, 무선, 페어링 중, 손으로 켬, 답하지 않는 상주, 권한) */
    @Test void 조건표_모두_맞을_때만_끈다() {
        assertNull(WirelessAutoOff.blocker(true, false, Known.ON, Known.ON, false, false, null, true));
        assertEquals("설정 꺼짐", WirelessAutoOff.blocker(false, false, Known.ON, Known.ON, false, false, null, true), "명령으로 끈 개발자");
        assertTrue(WirelessAutoOff.blocker(true, true, Known.ON, Known.ON, false, false, null, true).contains("표시"), "끄니 상주가 죽은 폰은 다시 끄지 않는다");
        assertTrue(WirelessAutoOff.blocker(true, false, Known.OFF, Known.ON, false, false, null, true).contains("USB"), "USB 디버깅이 꺼져 있으면 adbd 가 내려갈 수 있다");
        assertTrue(WirelessAutoOff.blocker(true, false, Known.ON, Known.OFF, false, false, null, true).contains("이미 꺼짐"));
        assertTrue(WirelessAutoOff.blocker(true, false, Known.ON, Known.ON, true, false, null, true).contains("페어링"), "페어링하는 동안은 무선 디버깅이 필요하다");
        assertTrue(WirelessAutoOff.blocker(true, false, Known.ON, Known.ON, false, true, null, true).contains("사람이"), "다시 페어링·가이드로 방금 켠 것은 둔다");
        assertTrue(WirelessAutoOff.blocker(true, false, Known.ON, Known.ON, false, false, "경주 상주", true).contains("경주 상주"), "상주가 하나라도 답하지 않으면(띄우는 중 포함) 끄지 않는다");
        assertTrue(WirelessAutoOff.blocker(true, false, Known.ON, Known.ON, false, false, null, false).contains("권한"));
    }

    @Test void 모르면_끄지_않고_꺼짐이라고_적지도_않는다() {
        String usb = WirelessAutoOff.blocker(true, false, Known.UNKNOWN, Known.ON, false, false, null, true);
        assertTrue(usb.contains("USB") && usb.contains("모름"), usb);
        String wireless = WirelessAutoOff.blocker(true, false, Known.ON, Known.UNKNOWN, false, false, null, true);
        assertTrue(wireless.contains("무선 디버깅이 켜졌는지 모름"), wireless);
        for (Known u : Known.values()) for (Known w : Known.values())
            assertEquals(u == Known.ON && w == Known.ON, WirelessAutoOff.blocker(true, false, u, w, false, false, null, true) == null, u + " " + w + ": 둘 다 확실히 켜졌을 때만 끈다");
    }

    @Test void 바뀐_소식을_사람이_켠_것으로_볼지() {
        assertTrue(WirelessAutoOff.turnedOnByHand(Known.OFF, Known.ON, false));
        assertTrue(WirelessAutoOff.turnedOnByHand(Known.OFF, Known.UNKNOWN, false), "모르면 방금 켠 것을 끄지 않는 쪽으로");
        assertTrue(WirelessAutoOff.turnedOnByHand(Known.UNKNOWN, Known.ON, false));
        assertFalse(WirelessAutoOff.turnedOnByHand(Known.OFF, Known.ON, true), "앱이 켰다");
        assertFalse(WirelessAutoOff.turnedOnByHand(Known.ON, Known.ON, false));
        for (Known was : Known.values()) assertFalse(WirelessAutoOff.turnedOnByHand(was, Known.OFF, false), "꺼짐은 켠 것이 아니다");
    }

    @Test void 설정은_기본_켬이고_화면이_없다() {
        PocketopSettings.Choice c = (PocketopSettings.Choice) PocketopSettings.item(PocketopSettings.WIRELESS_AUTO_OFF);
        assertEquals("on", c.def, "결정 131: 저장한 적 없는 폰은 켬");
    }

    @Test void 사람이_켠_뒤_한동안은_끄지_않는다() {
        assertFalse(WirelessAutoOff.byHand(1_000, -1), "켠 적 없음");
        assertTrue(WirelessAutoOff.byHand(5_000, 1_000));
        assertTrue(WirelessAutoOff.byHand(1_000 + WirelessAutoOff.HAND_MS - 1, 1_000));
        assertFalse(WirelessAutoOff.byHand(1_000 + WirelessAutoOff.HAND_MS, 1_000), "지나면 다음 계기에 끈다");
    }

    @Test void 스스로_켜기는_잇달수록_오래_물러서_고리가_돌지_않는다() {
        assertEquals(0, WirelessAutoOff.gap(0), "처음은 바로");
        assertEquals(WirelessAutoOff.GAP_MS, WirelessAutoOff.gap(1));
        assertEquals(2 * WirelessAutoOff.GAP_MS, WirelessAutoOff.gap(2));
        assertEquals(4 * WirelessAutoOff.GAP_MS, WirelessAutoOff.gap(3));
        assertEquals(WirelessAutoOff.GAP_MAX_MS, WirelessAutoOff.gap(40), "끝 값에서 멈춘다 (넘침 없음)");
        // 꺼 두면 상주가 죽고 켜면 사는 폰: 끄고 켜기를 되풀이해도 하루에 몇 번 남짓
        long t = 0;
        int streak = 0, turnOns = 0;
        long last = -1;
        while (t < 24L * 60 * 60_000) {
            streak = WirelessAutoOff.streakNow(streak, last < 0 ? Long.MAX_VALUE : t - last);
            if (last < 0 || t - last >= WirelessAutoOff.gap(streak)) { last = t; streak++; turnOns++; }
            t += 60_000;   // 1분마다 상주가 죽었다고 듣는다
        }
        assertTrue(turnOns <= 30, "하루 " + turnOns + "번");
        assertEquals(0, WirelessAutoOff.streakNow(5, WirelessAutoOff.STREAK_RESET_MS), "오래 켜지 않았으면 잊는다");
        assertEquals(5, WirelessAutoOff.streakNow(5, WirelessAutoOff.STREAK_RESET_MS - 1));
    }

    @Test void 상주가_이미_떠_있어도_시작_꽂음_설정을_켤_때_본다() {
        // rc3 S24U: 띄운 직후만 보아, 상주가 살아 있던 채로 설정을 켠 폰은 다음 부팅까지 끄지 않았다
        assertEquals(6, WirelessAutoOff.Trigger.values().length);
        for (WirelessAutoOff.Trigger t : new WirelessAutoOff.Trigger[]{WirelessAutoOff.Trigger.LAUNCHED, WirelessAutoOff.Trigger.STARTED, WirelessAutoOff.Trigger.PLUGGED})
            assertEquals(WirelessAutoOff.SETTLE_MS, t.waitMs, t + ": 다른 상주 둘이 뜰 틈");
        assertTrue(WirelessAutoOff.Trigger.SWITCHED.waitMs < WirelessAutoOff.SETTLE_MS, "켠 사람이 오래 기다리지 않게");
    }

    @Test void 계기마다_끈_것과_끄지_않은_까닭을_한_줄로_적는다() {
        String off = WirelessAutoOff.line(WirelessAutoOff.Trigger.PLUGGED, null);
        assertTrue(off.contains("모니터 꽂힘") && off.contains("끔"), off);
        String no = WirelessAutoOff.line(WirelessAutoOff.Trigger.STARTED, "설정 꺼짐");
        assertTrue(no.contains("Pocketop 시작") && no.contains("하지 않음 — 설정 꺼짐"), "설정이 꺼져 지나간 것도 남긴다: " + no);
        assertFalse(no.contains("끔."), no);
    }

    @Test void 끈_뒤_바쁨은_산_것이고_닿지_못하면_죽음_키를_못_쓰면_모름() {
        // 리뷰 R4: 바쁨을 죽음으로 보아 영구 표시하지 않는다
        assertEquals(WirelessAutoOff.Seen.ALIVE, WirelessAutoOff.seen(new WorkerDoor.Reply(true, 0, "/a.apk", null)));
        assertEquals(WirelessAutoOff.Seen.ALIVE, WirelessAutoOff.seen(new WorkerDoor.Reply(true, 0, "", WorkerDoor.BUSY)));
        assertEquals(WirelessAutoOff.Seen.ALIVE, WirelessAutoOff.seen(new WorkerDoor.Reply(true, 0, "", WorkerDoor.LIMIT)));
        assertEquals(WirelessAutoOff.Seen.DEAD, WirelessAutoOff.seen(new WorkerDoor.Reply(false, 0, "", "닿지 못함 (ConnectException)")));
        assertEquals(WirelessAutoOff.Seen.UNKNOWN, WirelessAutoOff.seen(new WorkerDoor.Reply(false, 0, "", WorkerDoor.NO_KEY)), "앱 탓: 상주가 죽었는지 모른다");
    }

    @Test void 서버는_바꾸지_못하고_이_폰의_명령으로는_바꾼다() {
        assertTrue(ServerLocked.locked(PocketopSettings.WIRELESS_AUTO_OFF), "원격 서버는 폰의 무선 디버깅을 끄고 켜게 하지 못한다");
        assertFalse(CommandLocked.locked("pocketop", PocketopSettings.WIRELESS_AUTO_OFF), "adb 로 디버깅하는 개발자가 명령으로 끈다 (settings set 은 개발자 옵션 등급)");
    }

    @Test void 상태_출력의_무선_디버깅_줄은_실제_켜짐과_USB_디버깅_때문에_쉬는지를_말한다() {
        TestTexts.use("en");
        try {
            assertEquals("Wireless debugging: On · kept on because USB debugging is off", WirelessAutoOff.statusLine(Known.ON, false, Known.OFF));
            assertEquals("Wireless debugging: Off", WirelessAutoOff.statusLine(Known.OFF, false, Known.OFF), "USB 디버깅이 꺼진 채 사람이 껐다");
            assertEquals("Wireless debugging: Off · kept off by Pocketop", WirelessAutoOff.statusLine(Known.OFF, true, Known.ON));
            assertEquals("Wireless debugging: Off", WirelessAutoOff.statusLine(Known.OFF, false, Known.ON), "사람이 껐고 스스로 끄기가 맡지 않았다");
            assertEquals("Wireless debugging: On", WirelessAutoOff.statusLine(Known.ON, false, Known.ON));
            assertEquals("Wireless debugging: Not known", WirelessAutoOff.statusLine(Known.UNKNOWN, false, Known.UNKNOWN), "모르는 것을 꺼짐이라 하지 않는다");
            assertEquals("Wireless debugging: On · kept on because it’s not known whether USB debugging is on", WirelessAutoOff.statusLine(Known.ON, false, Known.UNKNOWN));
        } finally {
            TestTexts.use("ko");
        }
    }
}
