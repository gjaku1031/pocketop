package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.text.TestTexts;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/** 게임 스트리밍 페이지의 화질과 PC 관리 (#31) */
class StreamMenuTest {
    private static String value(String key, Map<String, String> stored) {
        for (StreamMenu.Row r : StreamMenu.rows(stored::get)) if (r.key().equals(key)) return r.value();
        throw new AssertionError(key);
    }

    @Test void 저장된_값이_없으면_기본의_이름() {
        assertEquals("모니터에 맞춤", value(StreamSettings.KEY_RES, Map.of()));
        assertEquals("자동", value(StreamSettings.KEY_BITRATE, Map.of()));
        assertEquals("켬", value(StreamSettings.KEY_ULL, Map.of()));
        assertEquals("Desktop", value(StreamSettings.KEY_APP, Map.of()));
        assertEquals("40 Mbps", value(StreamSettings.KEY_BITRATE, Map.of(StreamSettings.KEY_BITRATE, "40000")));
        assertEquals("2560 × 1440", value(StreamSettings.KEY_RES, Map.of(StreamSettings.KEY_RES, "2560x1440")));
    }

    @Test void 고를_것은_모두_저장할_수_있는_값이고_하나만_골라져_있다() {
        for (String key : StreamMenu.KEYS)
            for (String stored : new String[]{null, "", "auto", "on", "off", "0", "av1"}) {
                if (stored != null && !StreamSettings.valid(key, stored)) continue;
                List<StreamMenu.Option> o = StreamMenu.options(key, stored);
                for (StreamMenu.Option x : o) assertTrue(StreamSettings.valid(key, x.value()), key + "=" + x.value());
                assertEquals(1, o.stream().filter(StreamMenu.Option::on).count(), key + "=" + stored + " " + o);
            }
    }

    @Test void 손으로_넣은_값도_고른_것으로_보인다() {
        List<StreamMenu.Option> o = StreamMenu.options(StreamSettings.KEY_BITRATE, "62500");
        assertEquals(new StreamMenu.Option("62500", "62.5 Mbps", true), o.get(o.size() - 1));
    }

    @Test void 넣은_글을_저장할_값으로_바꾼다() {
        assertEquals("1920x1080", StreamMenu.typed(StreamSettings.KEY_RES, " 1920 X 1080 "));
        assertEquals("1920x1080", StreamMenu.typed(StreamSettings.KEY_RES, "1920×1080"));
        assertEquals("62500", StreamMenu.typed(StreamSettings.KEY_BITRATE, "62.5"));
        assertEquals("59.94", StreamMenu.typed(StreamSettings.KEY_FPS, "59.94"));
        assertEquals("Steam Big Picture", StreamMenu.typed(StreamSettings.KEY_APP, "Steam Big Picture"));
        for (String bad : new String[]{"", "1920", "1921x1080", "가나"}) assertNull(StreamMenu.typed(StreamSettings.KEY_RES, bad), bad);
        for (String bad : new String[]{"", "501", "-1", "40M"}) assertNull(StreamMenu.typed(StreamSettings.KEY_BITRATE, bad), bad);
        assertNull(StreamMenu.typed(StreamSettings.KEY_FPS, "500"));
    }

    @Test void 주소는_읽을_수_있는_것만() {
        assertEquals("192.0.2.10:47989", StreamMenu.address(" 192.0.2.10:47989 "));
        assertEquals("pc.example.com", StreamMenu.address("pc.example.com"));
        for (String bad : new String[]{"", "192.0.2.10 47989", "pc:0"}) assertNull(StreamMenu.address(bad), bad);
    }

    @Test void 누르면_MCP_와_같은_명령을_부른다() {
        StreamPc pc = new StreamPc("192.0.2.10", 48989, 48984, "책상", "uuid-1", new byte[]{1});
        assertEquals(new StreamMenu.Call("moonlight_pair", Map.of("address", "192.0.2.10:48989")), StreamMenu.pairAgain(pc));
        assertEquals(new StreamMenu.Call("moonlight_pc_remove", Map.of("pc", "uuid-1")), StreamMenu.remove(pc));
        assertEquals(new StreamMenu.Call("moonlight_set", Map.of("key", "res", "value", "")), StreamMenu.set("res", ""));
        assertEquals("remove", StreamMenu.address(false, "192.0.2.11").args().get("action"));
    }

    @Test void 영어면_한글이_없다() {
        TestTexts.use("en");
        for (StreamMenu.Row r : StreamMenu.rows(k -> null)) {
            assertFalse((r.label() + r.value() + StreamMenu.hint(r.key())).matches(".*[가-힣].*"), r.toString());
            for (StreamMenu.Option o : StreamMenu.options(r.key(), null)) assertFalse(o.label().matches(".*[가-힣].*"), o.toString());
        }
    }
}
