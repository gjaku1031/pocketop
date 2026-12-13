package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.extension.AppFeatures.Feature;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 앱에 든 기능의 켜짐 (#41, ADR-0054): 스위치와 그것을 쓰는 확장, 그리고 스위치로 켜도 되는 묶음인지 */
class AppFeaturesTest {
    private static final Feature F = Feature.GAME_STREAMING;
    private boolean switched;
    private List<String> users = List.of();
    private final List<String> did = new ArrayList<>();

    private final AppFeatures features = new AppFeatures(new AppFeatures.Port() {
        @Override public boolean switched(Feature f) { return switched; }
        @Override public void turn(Feature f, boolean on) { switched = on; did.add(on ? "켬" : "끔"); }
        @Override public List<String> users(Feature f) { return users; }
        @Override public void erase(Feature f) { did.add("지움"); }
    });

    @Test void 깔면_켜지고_지우면_꺼진다() {
        assertFalse(features.on(F));
        features.install(F);
        features.install(F);
        assertTrue(features.on(F));
        assertEquals(List.of(), features.remove(F, false));
        assertFalse(features.on(F));
        assertEquals(List.of("켬", "끔"), did, "데이터는 남는다");
    }

    @Test void 같이_지우기는_멈춘_뒤에_지운다() {
        switched = true;
        features.remove(F, true);
        assertEquals(List.of("끔", "지움"), did);
    }

    @Test void 다른_확장이_쓰면_켜져_있고_지우지_못하며_누가_쓰는지_답한다() {
        users = List.of("거실 PC");
        assertTrue(features.on(F));
        assertFalse(features.installed(F));
        switched = true;
        assertEquals(List.of("거실 PC"), features.remove(F, true));
        assertTrue(switched);
        assertEquals(List.of(), did);
    }

    private static Feature carried(Map<String, Object> json, Origin from) { return AppFeatures.carried(Examples.manifest(json), from); }
    private static Map<String, Object> streaming() { return Examples.one("game-streaming"); }

    @Test void 공식_목록의_게임_스트리밍만_스위치로_켠다() {
        assertEquals(F, carried(streaming(), FakeExtensionPort.OFFICIAL));
        assertNull(carried(streaming(), Origin.FILE));
        assertNull(carried(Examples.set(streaming(), "/id", "example.game-streaming"), FakeExtensionPort.community("https://github.com/example/game-streaming")));
        assertNull(carried(Examples.set(streaming(), "/id", "couch"), FakeExtensionPort.OFFICIAL), "그 기능을 쓰는 다른 확장은 엔진으로 간다");
        assertNull(carried(Examples.one("ssh"), FakeExtensionPort.OFFICIAL));
    }

    @Test void 게스트에서_도는_것이_하나라도_있으면_스위치로_켜지_않는다() {
        assertNull(carried(Examples.set(streaming(), "/tiles/-", Examples.object("id", "x", "icon", "nf:f233", "label", Examples.object("en", "X"),
                "action", Examples.object("guest", Examples.array("true")))), FakeExtensionPort.OFFICIAL));
        assertNull(carried(Examples.set(streaming(), "/services", Examples.array(Examples.object("id", "x", "cmd", Examples.array("true"), "when", "base"))), FakeExtensionPort.OFFICIAL));
        assertNull(carried(Examples.set(streaming(), "/settings", Examples.array(Examples.object("id", "x", "type", "builtin", "builtin", "another-feature"))), FakeExtensionPort.OFFICIAL));
        assertNull(carried(Examples.set(streaming(), "/depends", Examples.array(Examples.object("id", "ssh", "version", "^1.0.0"))), FakeExtensionPort.OFFICIAL));
        Map<String, Object> apt = Examples.set(streaming(), "/needs/ubuntu", "base");
        assertNull(carried(Examples.set(apt, "/permissions/apt", Examples.array("curl")), FakeExtensionPort.OFFICIAL));
    }

    @Test void 검색창은_혼자_깔리지_않고_쓰는_확장이_있을_때만_켜진다() {
        assertNull(Feature.carried(Feature.SEARCH_BOX.id));
        assertEquals(F, Feature.carried(F.id));
        assertFalse(features.on(Feature.SEARCH_BOX));
        users = List.of("런처");
        assertTrue(features.on(Feature.SEARCH_BOX));
    }
}
