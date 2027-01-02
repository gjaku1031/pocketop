package io.github.gjaku1031.pocketop.cpulimit;

import static io.github.gjaku1031.pocketop.cpulimit.FakeCpuPhone.CONNECTIVITY;
import static io.github.gjaku1031.pocketop.cpulimit.FakeCpuPhone.DATA;
import static io.github.gjaku1031.pocketop.cpulimit.FakeCpuPhone.NET;
import static io.github.gjaku1031.pocketop.cpulimit.FakeCpuPhone.NET_STATE;
import static io.github.gjaku1031.pocketop.cpulimit.FakeCpuPhone.PERCENT;
import static io.github.gjaku1031.pocketop.cpulimit.FakeCpuPhone.SAVER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 절전 모드를 켜고, 무슨 일이 있어도 처음 값으로 되돌리는지. 상주가 죽는 것은 같은 폰에 새 자리를 만드는 것이다 */
class CpuDeskTest {
    private final FakeCpuPhone phone = new FakeCpuPhone();
    private final Map<String, String> first = new TreeMap<>(phone.settings);
    private CpuDesk desk = new CpuDesk(phone);

    private void restored() {
        assertEquals(first, phone.settings, "처음 값 그대로이고 없던 설정은 다시 없다");
        assertEquals("", phone.disk);
    }

    @Test void 비율을_먼저_두고_절전_모드를_켠_뒤에_나머지를_끈다() {
        assertEquals(new CpuDesk.Answer(true, CpuDesk.HELD), desk.limit());
        assertEquals(List.of("settings put global restricted_device_performance 1,1", "cmd power set-mode 1", "settings put global low_power_back_data_off 0",
                "settings put global psm_network_power_saving 0,0", "settings put global psm_network_power_saving_power_mode_state 0", "settings put secure sm_connectivity_disable 0"), phone.wrote);
        assertEquals(Map.of(SAVER, "1", PERCENT, "1,1", DATA, "0", NET, "0,0", NET_STATE, "0", CONNECTIVITY, "0"), phone.settings);
        assertEquals("held\nsaver 1\nclock 0 2764800 2764800\nclock 9 3801600 2688000", desk.state().text());
    }

    @Test void 되돌리면_처음_값이고_없던_것은_지운다() {
        desk.limit();
        assertEquals(new CpuDesk.Answer(true, CpuDesk.NONE), desk.release());
        restored();
        phone.wrote.clear();
        assertTrue(desk.release().ok());
        assertEquals(List.of(), phone.wrote, "되돌릴 것이 없으면 아무것도 쓰지 않는다");
    }

    @Test void 사용자가_켜_둔_절전_모드는_켜지도_끄지도_않는다() {
        phone.saver(true);
        Map<String, String> his = new TreeMap<>(phone.settings);
        assertEquals(new CpuDesk.Answer(true, CpuDesk.YOURS), desk.limit());
        desk.release();
        assertEquals(his, phone.settings);
        assertEquals(List.of(), phone.wrote);
    }

    @Test void 적지_못하면_손대지_않는다() {
        phone.diskBroken = true;
        assertEquals(new CpuDesk.Answer(false, CpuDesk.FAILED), desk.limit());
        restored();
        assertEquals(List.of(), phone.wrote);
    }

    @Test void 절전_모드가_켜지지_않으면_바꾼_것을_되돌린다() {
        phone.stuck = true;
        assertEquals(new CpuDesk.Answer(false, CpuDesk.FAILED), desk.limit());
        restored();
    }

    @Test void 쓰는_중에_사용자가_끄면_나머지만_되돌리고_그렇게_말한다() {
        desk.limit();
        phone.wrote.clear();
        phone.saver(false);
        assertTrue(desk.state().text().startsWith("let-go\nsaver 0"));
        assertFalse(phone.wrote.contains("cmd power set-mode 0"));
        restored();
        phone.saver(true);   // 그 뒤에 사용자가 다시 켠 것은 사용자의 것이다
        desk.release();
        assertEquals("1", phone.settings.get(SAVER));
        assertTrue(desk.state().text().startsWith("let-go"), "다음에 걸 때까지 남는다");
    }

    @Test void 앱이_묻지_않아도_사용자가_끈_것을_알아챈다() {
        desk.limit();
        phone.events.put(phone.now + 40_000, () -> phone.saver(false));
        phone.pass(120_000);
        restored();
        assertTrue(desk.state().text().startsWith("let-go"));
    }

    @Test void 늦게_따라_켜진_값을_한_번_더_끈다() {
        desk.limit();
        phone.events.put(phone.now + 2_000, () -> phone.settings.put(DATA, "1"));
        phone.pass(20_000);
        assertEquals("0", phone.settings.get(DATA));
    }

    @Test void 앱이_잠깐_없으면_두고_계속_없으면_되돌린다() {
        desk.limit();
        phone.events.put(phone.now + 30_000, () -> phone.app = false);
        phone.events.put(phone.now + 40_000, () -> phone.app = true);
        phone.events.put(phone.now + 200_000, () -> phone.app = false);
        phone.events.put(phone.now + 190_000, () -> assertEquals("1", phone.settings.get(SAVER)));
        phone.pass(300_000);
        restored();
    }

    @Test void 새로_뜬_상주가_앞의_것을_되돌린다() {
        desk.limit();
        phone.back.clear();
        desk = new CpuDesk(phone);
        desk.recover();
        phone.pass(60_000);
        restored();
        assertTrue(desk.state().text().startsWith("none"), "우리가 되돌렸다: 앱이 다시 걸어도 된다");
    }

    @Test void 상주가_없는_사이에_사용자가_껐으면_새_상주도_그렇게_말한다() {
        desk.limit();
        phone.back.clear();
        phone.saver(false);
        desk = new CpuDesk(phone);
        desk.recover();
        phone.pass(60_000);
        restored();
        assertTrue(desk.state().text().startsWith("let-go"));
    }

    @Test void 되돌리기_전에_앱이_먼저_걸면_그대로_둔다() {
        desk.limit();
        phone.back.clear();
        desk = new CpuDesk(phone);
        desk.recover();
        assertEquals(CpuDesk.HELD, desk.limit().text());
        phone.events.put(phone.now + 60_000, () -> assertEquals("1", phone.settings.get(SAVER)));
        phone.events.put(phone.now + 70_000, () -> phone.app = false);
        phone.pass(200_000);
        restored();
    }

    @Test void 다_되돌리지_못하면_남겨_두고_다시_하되_사용자가_켠_절전은_끄지_않는다() {
        desk.limit();
        phone.back.clear();
        phone.locked = PERCENT;
        assertEquals(new CpuDesk.Answer(false, CpuDesk.FAILED), desk.release());
        assertEquals("0", phone.settings.get(SAVER));
        desk = new CpuDesk(phone);   // 상주가 다시 떴다
        phone.saver(true);
        desk.recover();
        phone.locked = "";
        phone.pass(60_000);
        assertEquals("", phone.disk);
        assertEquals("1", phone.settings.get(SAVER));
        assertFalse(phone.settings.containsKey(PERCENT));
    }

    @Test void 덜_되돌린_채_다시_걸어도_처음_값을_잊지_않는다() {
        desk.limit();
        phone.locked = PERCENT;
        desk.release();
        phone.locked = "";
        assertEquals(CpuDesk.HELD, desk.limit().text());
        desk.release();
        restored();
    }
}
