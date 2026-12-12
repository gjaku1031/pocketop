package io.github.gjaku1031.pocketop.shellinput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** 장치 목록을 아껴 읽기 (ADR-0037 결정 3): 장치가 바뀌었을 때만 다시 읽고, 옛 장치의 신원으로 새 장치를 열지 않는다 */
class DeviceCatalogTest {
    private static final long SEC = 1_000_000_000L;

    private static final class Phone implements DeviceCatalog.Source {
        /** 노드와 만든 때. null 이면 /dev/input 을 못 읽는다 */
        Map<String, Long> nodes = new HashMap<>();
        final Map<String, String> listed = new java.util.LinkedHashMap<>();
        boolean dumpFails;
        int dumps;

        @Override public Set<String> nodes() { return nodes == null ? null : new HashSet<>(nodes.keySet()); }
        @Override public long created(String node) { return nodes.get(node); }

        @Override public String dump() {
            dumps++;
            if (dumpFails) return null;
            StringBuilder s = new StringBuilder("Event Hub State:\n  Devices:\n");
            int n = 0;
            for (Map.Entry<String, String> e : listed.entrySet()) {
                s.append("    ").append(++n).append(": ").append(e.getValue()).append("\n      Classes: KEYBOARD | ALPHAKEY | EXTERNAL\n      Path: /dev/input/")
                        .append(e.getKey()).append("\n      Identifier: bus=0x0003, vendor=0x0001\n");
            }
            return s.toString();
        }

        void plug(String node, long created, String name) {
            nodes.put(node, created);
            if (name != null) listed.put(node, name);
        }
    }

    private final Phone phone = new Phone();
    private final DeviceCatalog catalog = new DeviceCatalog(phone);

    private String names(long now) {
        StringBuilder s = new StringBuilder();
        for (ExternalDevices.Identity id : catalog.scan(now).wanted()) s.append(id.node()).append('=').append(id.name()).append(' ');
        return s.toString().trim();
    }

    @Test void 장치가_그대로면_다시_읽지_않는다() {
        phone.plug("event0", 1, null);
        phone.plug("event7", 5, "Lab Keyboard");
        assertEquals("event7=Lab Keyboard", names(0));
        assertEquals(1, phone.dumps);
        names(SEC);
        names(2 * SEC);
        assertEquals(3, phone.dumps, "바뀐 직후에는 볼 때마다 읽는다");
        for (long t = DeviceCatalog.SETTLE_NS; t < 60 * SEC; t += SEC) assertEquals("event7=Lab Keyboard", names(t));
        assertEquals(3, phone.dumps);
    }

    @Test void 노드가_생기거나_없어지면_다시_읽는다() {
        phone.plug("event7", 5, "Lab Keyboard");
        names(0);
        names(10 * SEC);
        int before = phone.dumps;
        phone.plug("event8", 900, "Other Keyboard");
        assertEquals("event7=Lab Keyboard event8=Other Keyboard", names(11 * SEC));
        assertEquals(before + 1, phone.dumps);
        phone.nodes.remove("event7");
        phone.listed.remove("event7");
        assertEquals("event8=Other Keyboard", names(20 * SEC));
    }

    @Test void 막_꽂힌_장치가_목록에_늦게_올라도_연다() {
        phone.plug("event0", 1, null);
        names(0);
        names(10 * SEC);
        phone.plug("event7", 500, null);
        assertEquals("", names(11 * SEC), "노드는 생겼는데 안드로이드의 목록에는 아직 없다");
        phone.listed.put("event7", "Lab Keyboard");
        assertEquals("event7=Lab Keyboard", names(12 * SEC));
    }

    @Test void 같은_이름의_노드에_다른_장치가_오면_옛_신원을_쓰지_않는다() {
        phone.plug("event7", 5, "Lab Keyboard");
        names(0);
        names(10 * SEC);
        int before = phone.dumps;
        // 1초 안에 뽑고 다른 것을 꽂았다: 이름은 같고 만든 때만 다르다. 새 장치는 아직 목록에 없다
        phone.nodes.put("event7", 600L);
        phone.listed.remove("event7");
        assertEquals("", names(11 * SEC));
        assertEquals(before + 1, phone.dumps);
    }

    @Test void 목록을_못_읽으면_아무것도_없고_다음에_다시_읽는다() {
        phone.plug("event7", 5, "Lab Keyboard");
        phone.dumpFails = true;
        assertFalse(catalog.scan(0).readable());
        assertTrue(catalog.scan(0).wanted().isEmpty());
        assertFalse(catalog.scan(100 * SEC).readable());
        int before = phone.dumps;
        phone.dumpFails = false;
        assertEquals("event7=Lab Keyboard", names(200 * SEC));
        assertEquals(before + 1, phone.dumps);
    }

    @Test void 장치_폴더를_못_읽으면_아무것도_없다() {
        phone.nodes = null;
        assertFalse(catalog.scan(0).readable());
        assertEquals(0, phone.dumps);
        phone.nodes = new HashMap<>();
        phone.plug("event7", 5, "Lab Keyboard");
        assertEquals("event7=Lab Keyboard", names(SEC));
    }
}
