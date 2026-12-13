package io.github.gjaku1031.pocketop.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.catalog.TestCatalog;
import io.github.gjaku1031.pocketop.extension.Extensions;
import io.github.gjaku1031.pocketop.extension.FakeExtensionPort;
import io.github.gjaku1031.pocketop.extension.Market;
import io.github.gjaku1031.pocketop.notice.TestNotices;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** 가이드의 추천 확장 단계에서 처음에 무엇이 골라져 있고 누르면 어떻게 되나 (결정 93·94) */
class ExtensionPicksTest {
    @TempDir Path dir;
    private final TestCatalog list = new TestCatalog();
    private final ExtensionPicks picks = new ExtensionPicks();
    private FakeExtensionPort port;

    @BeforeEach void make() throws Exception {
        port = new FakeExtensionPort(dir.resolve("phone").toFile());
        add(FakeExtensionPort.manifest("ssh", "1.0.0"), "checked");
        add(FakeExtensionPort.manifest("starter-mac", "1.0.0"), "starter");
        add(FakeExtensionPort.manifest("office", "1.0.0"), "unchecked");
        add(FakeExtensionPort.manifest("starter-windows", "1.0.0"), "starter");
        add(FakeExtensionPort.manifest("plain", "1.0.0"), null);
    }

    private void add(Map<String, Object> m, String how) throws Exception {
        list.official(m, "https://github.com/example/" + m.get("id"), "", "a".repeat(40), "b".repeat(64));
        if (how != null) list.recommended(how);
    }

    private Market market() throws Exception { return new Extensions(port, TestNotices.make()).market(list.received(dir.resolve("lists").toFile())); }

    private static Market.Item item(Market m, String id) { return m.find(Market.Tab.OFFICIAL, id); }
    private static List<String> ids(List<Market.Item> items) { return items.stream().map(i -> i.id).toList(); }

    @Test void 처음에는_스타터_없이_큰_것만_빼고_골라져_있다() throws Exception {
        Market m = market();
        assertEquals(List.of("starter-mac", "starter-windows"), ids(ExtensionPicks.starters(m)));
        assertEquals(List.of("game-streaming", "ssh", "office"), ids(ExtensionPicks.others(m)), "권하지 않는 것은 나오지 않는다");
        assertEquals(List.of("game-streaming", "ssh"), ids(picks.chosen(m)));
    }

    @Test void 스타터는_하나만_골라지고_먼저_깔린다() throws Exception {
        Market m = market();
        picks.press(item(m, "starter-mac"));
        picks.press(item(m, "starter-windows"));
        assertEquals(List.of("starter-windows", "game-streaming", "ssh"), ids(picks.chosen(m)));
        picks.press(item(m, "starter-windows"));
        assertEquals(List.of("game-streaming", "ssh"), ids(picks.chosen(m)));
        picks.press(item(m, "starter-mac"));
        picks.noStarter();
        assertFalse(picks.on(item(m, "starter-mac")));
    }

    @Test void 나머지는_따로따로_뒤집는다() throws Exception {
        Market m = market();
        picks.press(item(m, "ssh"));
        picks.press(item(m, "office"));
        assertEquals(List.of("game-streaming", "office"), ids(picks.chosen(m)));
        picks.press(item(m, "ssh"));
        assertTrue(picks.on(item(m, "ssh")));
    }

    /** 데스크탑을 나중에 깔기로 한 사람, 이미 깔아 둔 것 */
    @Test void 깔_수_없거나_깔린_것은_고른_것이_아니다() throws Exception {
        Map<String, Object> desk = FakeExtensionPort.manifest("wall", "1.0.0");
        desk.put("platforms", new java.util.ArrayList<>(List.of("x86_64")));
        add(desk, "checked");
        port.installed(FakeExtensionPort.manifest("ssh", "1.0.0"), "official");
        port.carried = true;
        Market m = market();
        assertEquals(List.of("game-streaming", "ssh", "office", "wall"), ids(ExtensionPicks.others(m)), "까닭과 함께 보이기는 한다");
        assertEquals(List.of(), ids(picks.chosen(m)));
    }
}
