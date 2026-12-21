package io.github.gjaku1031.pocketop.screen.phone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.screen.phone.PhoneScreenTiles.Page;
import io.github.gjaku1031.pocketop.screen.monitor.MonitorShow;
import io.github.gjaku1031.pocketop.text.TestTexts;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 케이블 안내 (#143) */
class CableHelpTest {
    private final List<Runnable> pending = new ArrayList<>();
    private final List<Long> delays = new ArrayList<>();
    private int changes;
    private final CableHelp help = new CableHelp(new MonitorShow.Timer() {
        @Override public void post(Runnable r, long ms) { pending.add(r); delays.add(ms); }
        @Override public void remove(Runnable r) { pending.removeIf(p -> p == r); }
    }, () -> changes++);

    private void wait5s() {
        List<Runnable> now = new ArrayList<>(pending);
        pending.clear();
        now.forEach(Runnable::run);
    }

    private static MonitorSummary none(boolean plugged) { return new MonitorSummary(null, 0, 0, 0, List.of(), 120, "외부 모니터 없음", 0, plugged); }

    private static final MonitorSummary DELL = new MonitorSummary("DELL", 2560, 1440, 120, List.of(60, 120), 120, null);

    @Test void 아무것도_안_꽂았으면_세지_않는다() {
        help.seen(false, false);
        assertTrue(pending.isEmpty());
        assertFalse(help.late());
        assertEquals("모니터가 보이지 않음  ›", CableHelp.bar(Page.DESKTOP, none(help.late())));
        assertEquals("모니터가 보이지 않음  ›", CableHelp.bar(Page.MOONLIGHT, none(help.late())));
    }

    @Test void 꽂힌_것이_보이는데_5초_넘게_모니터가_없으면_글이_바뀐다() {
        help.seen(false, true);
        assertFalse(help.late(), "모니터가 잡히는 중일 수 있다");
        assertEquals(List.of(5_000L), delays);
        help.seen(false, true);   // 배터리 방송은 자주 온다
        assertEquals(1, delays.size(), "처음부터 다시 세지 않는다");
        wait5s();
        assertTrue(help.late());
        assertEquals(1, changes);
        assertEquals("연결은 보이지만 모니터가 보이지 않음  ›", CableHelp.bar(Page.DESKTOP, none(help.late())));
        help.seen(false, false);
        assertFalse(help.late(), "뽑으면 바로 거둔다");
        assertEquals(2, changes);
    }

    @Test void 모니터가_잡히면_안내가_없다() {
        help.seen(false, true);
        help.seen(true, true);
        wait5s();
        assertFalse(help.late(), "5초 안에 잡혔다");
        assertEquals(0, changes);
        for (Page p : Page.values()) assertNull(CableHelp.bar(p, DELL), p.name());

        help.seen(false, true);
        wait5s();
        help.seen(true, true);
        assertFalse(help.late(), "늦게라도 잡히면 거둔다");
    }

    @Test void 모니터만_빠지면_그때부터_다시_센다() {
        help.seen(true, true);
        assertTrue(pending.isEmpty());
        help.seen(false, true);
        assertFalse(help.late());
        wait5s();
        assertTrue(help.late());
    }

    @Test void 폰_화면이_안_보이면_세던_것을_그만둔다() {
        help.seen(false, true);
        help.stop();
        wait5s();
        assertEquals(0, changes);
    }

    @Test void 읽어_주는_글에는_화살표가_없다() {
        assertEquals("모니터가 보이지 않음", CableHelp.spoken(none(false)));
        assertEquals("연결은 보이지만 모니터가 보이지 않음", CableHelp.spoken(none(true)));
    }

    @Test void 충전만_할_때_홈에는_아무것도_없다() {
        assertNull(CableHelp.bar(Page.HOME, none(true)));
        for (Page p : Page.values()) if (p != Page.DESKTOP && p != Page.MOONLIGHT) assertNull(CableHelp.bar(p, none(true)), p.name());
    }

    @Test void 모니터_상태_창의_단추는_모니터가_없을_때만_있다() {
        assertEquals("모니터가 보이지 않음  ›", CableHelp.link(none(false)));
        assertEquals("모니터가 보이지 않음  ›", CableHelp.link(none(true)));
        assertNull(CableHelp.link(new MonitorSummary("DELL", 2560, 1440, 0, List.of(60), 120, "모니터 깨어나는 중")), "잡혔는데 케이블을 보라고 하지 않는다");
    }

    @Test void 무선_충전은_꽂은_것이_아니다() {
        assertFalse(UsbPlug.seen(0, false, false));
        assertFalse(UsbPlug.seen(4, false, false), "BATTERY_PLUGGED_WIRELESS");
        assertTrue(UsbPlug.seen(1, false, false), "BATTERY_PLUGGED_AC");
        assertTrue(UsbPlug.seen(2, false, false), "BATTERY_PLUGGED_USB");
        assertTrue(UsbPlug.seen(0, true, false), "충전하지 않는 어댑터");
        assertTrue(UsbPlug.seen(0, false, true));
    }

    @Test void 확인할_차례는_케이블_입력_다시_꽂기_다른_것() {
        List<CableHelp.Step> ko = CableHelp.steps();
        assertEquals(List.of("영상 지원 케이블인지 확인", "모니터 전원과 입력 확인", "다시 연결", "다른 케이블이나 모니터로 확인"),
                ko.stream().map(CableHelp.Step::title).toList());
        TestTexts.use("en");
        List<CableHelp.Step> en = CableHelp.steps();
        for (int i = 0; i < ko.size(); i++) {
            assertFalse((en.get(i).title() + en.get(i).text()).matches("(?s).*[ㄱ-ㅎㅏ-ㅣ가-힣].*"), en.get(i).toString());
            // 영상이 되는지는 USB 속도 표시와 따로다: '3.2 이상' 같은 숫자로 안내하지 않는다
            for (CableHelp.Step s : List.of(ko.get(i), en.get(i))) assertFalse(s.text().contains("USB 3"), s.text());
        }
    }
}
