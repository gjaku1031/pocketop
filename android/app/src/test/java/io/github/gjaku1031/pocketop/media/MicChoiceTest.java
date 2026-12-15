package io.github.gjaku1031.pocketop.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.media.MicChoice.Dev;
import io.github.gjaku1031.pocketop.media.MicChoice.Entry;
import io.github.gjaku1031.pocketop.media.MicChoice.Pick;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 마이크 고르기 (#420, 사용자 12-06): 목록, 빠졌을 때 폰 마이크로, 다시 붙으면 고른 것으로 */
class MicChoiceTest {
    private static final Dev BOTTOM = new Dev(10, MicChoice.BUILTIN_MIC, "SM-S928N"), BACK = new Dev(11, MicChoice.BUILTIN_MIC, "SM-S928N");
    private static final Dev BUDS = new Dev(30, MicChoice.BLUETOOTH_SCO, "Galaxy Buds2 Pro");
    private static final Dev USB = new Dev(40, MicChoice.USB_HEADSET, "USB Audio");
    /** 전화 회선·되먹임 같은 사람용이 아닌 입력 (TYPE_TELEPHONY 18, TYPE_REMOTE_SUBMIX 25, TYPE_ECHO_REFERENCE 28) */
    private static final Dev TEL = new Dev(50, 18, ""), SUBMIX = new Dev(51, 25, ""), ECHO = new Dev(52, 28, "");

    private static List<String> keys(List<Entry> l) {
        List<String> out = new ArrayList<>();
        for (Entry e : l) out.add(e.key);
        return out;
    }

    private static List<String> labels(List<Entry> l) {
        List<String> out = new ArrayList<>();
        for (Entry e : l) out.add(e.label);
        return out;
    }

    @Test void 목록은_내장_하나_붙은_장치_무음() {
        List<Entry> l = MicChoice.list(List.of(TEL, BUDS, BOTTOM, BACK, SUBMIX, USB, ECHO));
        assertEquals(List.of("builtin", "7:Galaxy Buds2 Pro", "22:USB Audio", "mute"), keys(l), "내장은 하나로 맨 앞, 사람용이 아닌 입력은 뺀다, 무음은 맨 끝");
        assertEquals(List.of("폰 마이크", "블루투스 · Galaxy Buds2 Pro", "USB 마이크 · USB Audio", "무음"), labels(l));
        assertEquals(10, l.get(0).dev.id, "내장은 처음 것");
        assertNull(l.get(3).dev);
    }

    @Test void 같은_장치가_둘로_잡혀도_한_줄() {
        // 블루투스 SCO 입력이 주소만 다르게 둘 잡히는 기기가 있다
        List<Entry> l = MicChoice.list(List.of(BOTTOM, BUDS, new Dev(31, MicChoice.BLUETOOTH_SCO, "Galaxy Buds2 Pro")));
        assertEquals(List.of("builtin", "7:Galaxy Buds2 Pro", "mute"), keys(l));
    }

    @Test void 기본은_폰_내장() {
        List<Entry> l = MicChoice.list(List.of(BUDS, BOTTOM));
        for (String c : new String[]{null, "", "builtin"}) {
            Pick p = MicChoice.resolve(c, l);
            assertFalse(p.mute || p.fallback);
            assertEquals(10, p.dev().id);
            assertFalse(p.bluetooth(), "블루투스가 붙어 있어도 고르지 않으면 쓰지 않는다");
        }
    }

    @Test void 고른_장치를_쓰고_블루투스면_SCO() {
        Pick p = MicChoice.resolve("7:Galaxy Buds2 Pro", MicChoice.list(List.of(BOTTOM, BUDS)));
        assertEquals(30, p.dev().id);
        assertTrue(p.bluetooth());
        assertFalse(p.fallback);
    }

    @Test void 고른_장치가_빠지면_폰_마이크로() {
        Pick p = MicChoice.resolve("7:Galaxy Buds2 Pro", MicChoice.list(List.of(BOTTOM)));
        assertTrue(p.fallback);
        assertEquals(10, p.dev().id);
        assertEquals("고른 마이크 없음 — 폰 마이크", MicChoice.FALLBACK_NOTE.get());
    }

    @Test void 다시_붙으면_id_가_바뀌어도_고른_것으로() {
        Dev again = new Dev(77, MicChoice.BLUETOOTH_SCO, "Galaxy Buds2 Pro");
        Pick p = MicChoice.resolve("7:Galaxy Buds2 Pro", MicChoice.list(List.of(BOTTOM, again)));
        assertFalse(p.fallback);
        assertEquals(77, p.dev().id, "종류와 이름으로 맞춘다");
        Pick other = MicChoice.resolve("7:Galaxy Buds2 Pro", MicChoice.list(List.of(BOTTOM, new Dev(78, MicChoice.BLUETOOTH_SCO, "AirPods"))));
        assertTrue(other.fallback, "다른 이어폰은 고른 것이 아니다");
    }

    @Test void 무음은_장치_없이() {
        Pick p = MicChoice.resolve("mute", MicChoice.list(List.of(BOTTOM)));
        assertTrue(p.mute);
        assertNull(p.dev());
        assertFalse(p.fallback);
        assertFalse(p.bluetooth());
    }

    @Test void 열쇠만으로_이름() {
        assertEquals("폰 마이크", MicChoice.label("builtin"));
        assertEquals("무음", MicChoice.label("mute"));
        assertEquals("블루투스 · Galaxy Buds2 Pro", MicChoice.label("7:Galaxy Buds2 Pro"), "빠진 장치도 이름으로 보인다");
        assertEquals("유선 이어폰 마이크", MicChoice.label("3:h2w"));
        assertEquals("USB 마이크", MicChoice.label("22:0"), "숫자뿐인 이름은 붙이지 않는다");
    }

    @Test void 장치_글은_실제_경로가_먼저() {
        // #423: 로그·gui mic 의 장치는 AudioRecord 가 실제로 붙은 곳 (경로 변경 알림에서 다시 센다)
        assertEquals("15:⟦SM-S928N⟧", MicChoice.routed(BOTTOM, BUDS), "실제 경로가 있으면 요청한 장치보다 그것");
        assertEquals("7:⟦Galaxy Buds2 Pro⟧(요청)", MicChoice.routed(null, BUDS), "경로를 아직 모르면 요청한 장치");
        assertEquals("기본", MicChoice.routed(null, null));
    }

    @Test void 설정_열쇠_꼴() {
        for (Entry e : MicChoice.list(List.of(BOTTOM, BUDS, USB))) assertTrue(io.github.gjaku1031.pocketop.settings.PocketopSettings.micKey(e.key), e.key);
        assertFalse(io.github.gjaku1031.pocketop.settings.PocketopSettings.micKey("bluetooth"));
        assertFalse(io.github.gjaku1031.pocketop.settings.PocketopSettings.micKey("7:a\nb"));
    }
}
