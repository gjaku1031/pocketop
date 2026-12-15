package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 안 맞는 까닭은 규격 3.2 의 표 차례로 하나 */
class FitTest {
    /** 값을 바꿔 가며 쓰는 폰 */
    static final class Phone implements Fit.Device {
        String version = "1.2.0";
        List<String> abis = List.of("arm64-v8a", "armeabi-v7a");
        Fit.Ubuntu ubuntu = Fit.Ubuntu.DESKTOP;
        Set<String> capabilities = Set.of(), builtins = Set.of();
        boolean debug;

        @Override public String appVersion() { return version; }
        @Override public List<String> abis() { return abis; }
        @Override public Fit.Ubuntu ubuntu() { return ubuntu; }
        @Override public boolean has(String capability) { return capabilities.contains(capability); }
        @Override public Set<String> builtins() { return builtins; }
        @Override public boolean debug() { return debug; }
    }

    private final Phone phone = new Phone();

    private static Origin community(String owner) { return FakeExtensionPort.community("https://github.com/" + owner + "/tiles"); }

    private String head(Map<String, Object> json) throws BadManifestException {
        var why = Fit.head(Examples.reader().head(json), phone);
        return why == null ? null : why.get();
    }

    private String rest(Map<String, Object> json, Origin from) {
        var why = Fit.rest(Examples.manifest(json), from, phone);
        return why == null ? null : why.get();
    }

    @Test void 앱이_낮으면_필요한_판을_알린다() throws Exception {
        Map<String, Object> json = Examples.set(Examples.one("ssh"), "/minAppVersion", "1.2.1");
        assertEquals("Pocketop 을 업데이트해야 해요 (1.2.1 이상)", head(json));
        phone.version = "1.2.1-dev.5";
        assertNull(head(json), "개발판의 꼬리는 떼고 본다");
        phone.version = "1.10.0";
        assertNull(head(json), "글자가 아니라 수로 견준다");
        assertEquals("Pocketop 을 업데이트해야 해요", head(Examples.set(json, "/apiVersion", 2L)));
        assertEquals("Pocketop 을 업데이트해야 해요 (2.0.0 이상)", head(Examples.set(json, "/minAppVersion", "2.0.0")));
        assertEquals("확장이 오래됐어요. 이 Pocketop 은 더는 읽지 않는 형식이에요", head(Examples.set(Examples.one("ssh"), "/apiVersion", 0L)));
    }

    /** 파일 방식 keep 을 모르는 0.3.0: 전체를 읽기 전에 판에서 걸려, 모르는 방식을 아는 것처럼 다루지 않는다 (ADR-0057) */
    @Test void 지워도_남는_파일을_선언한_확장은_옛_앱에서_업데이트를_청한다() throws Exception {
        Map<String, Object> ssh = Examples.set(Examples.set(Examples.one("ssh"), "/permissions/files", Examples.array(Examples.object("path", "~/.local/bin/example-tool", "mode", "keep"))),
                "/minAppVersion", "0.4.0");
        phone.version = "0.3.0";
        assertEquals("Pocketop 을 업데이트해야 해요 (0.4.0 이상)", head(ssh));
        phone.version = "0.4.0-dev.1";
        assertNull(head(ssh));
    }

    @Test void 공식_예제는_맞는_폰에_깔린다() {
        assertNull(rest(Examples.one("ssh"), FakeExtensionPort.OFFICIAL));
        assertNull(rest(Examples.one("widgets"), community("Example")), "소유자는 소문자로 견준다");
        assertNull(rest(Examples.one("theme-mac"), FakeExtensionPort.OFFICIAL));
    }

    @Test void 목록_밖의_저장소는_소유자의_이름표만_쓴다() {
        for (String owner : List.of("other", "exampl", "example-x")) assertEquals("확장에 오류가 있어요", rest(Examples.one("widgets"), community(owner)), owner);
        assertEquals("확장에 오류가 있어요", rest(Examples.one("ssh"), community("ssh")));
        assertEquals("확장에 오류가 있어요", rest(Examples.set(Examples.one("ssh"), "/id", "other.ssh"), community("example")));
        assertNull(rest(Examples.one("ssh"), Origin.FILE));
    }

    @Test void 터미널의_MCP_는_공식_확장만_청한다() {
        String why = "공식 확장만 받을 수 있는 권한을 요구해요: 터미널에서 Pocketop 기능 쓰기나 모니터 검색창";
        assertNull(rest(Examples.set(Examples.one("ssh"), "/permissions/mcp", "terminal"), FakeExtensionPort.OFFICIAL));
        assertNull(rest(Examples.set(Examples.one("ssh"), "/permissions/mcp", "terminal"), Origin.FILE), "디버그로는 깔리지만 MCP 는 안 된다 (AgainTest)");
        assertEquals(why, rest(Examples.set(Examples.one("widgets"), "/permissions/mcp", "terminal"), community("example")));
    }

    @Test void 앱에_없는_기능을_켜는_확장은_깔리지_않는다() {
        assertEquals("확장에 오류가 있어요", rest(Examples.one("game-streaming"), FakeExtensionPort.OFFICIAL));
        phone.builtins = Set.of("game-streaming");
        assertNull(rest(Examples.one("game-streaming"), FakeExtensionPort.OFFICIAL));
    }

    @Test void 까닭은_표의_차례로_하나다() {
        Map<String, Object> json = Examples.set(Examples.one("starter-mac"), "/capabilities", Examples.array("key-grab", "wireless-debugging"));
        Examples.set(json, "/settings/-", Examples.object("id", "feature", "type", "builtin", "builtin", "game-streaming"));
        phone.abis = List.of("x86_64");
        phone.ubuntu = Fit.Ubuntu.NONE;
        assertEquals("확장에 오류가 있어요", rest(json, FakeExtensionPort.OFFICIAL));
        phone.builtins = Set.of("game-streaming");
        assertEquals("이 기기에서는 안 돼요", rest(json, FakeExtensionPort.OFFICIAL));
        phone.abis = List.of("arm64-v8a");
        assertEquals("우분투가 필요해요", rest(json, FakeExtensionPort.OFFICIAL));
        phone.ubuntu = Fit.Ubuntu.BASE;
        assertEquals("데스크탑이 필요해요", rest(json, FakeExtensionPort.OFFICIAL));
        phone.ubuntu = Fit.Ubuntu.DESKTOP;
        assertEquals("이 기기에서는 안 돼요: key-grab", rest(json, FakeExtensionPort.OFFICIAL));
        phone.capabilities = Set.of("key-grab");
        assertEquals("무선 디버깅이 필요해요. 개발자 옵션에서 켜고 Pocketop 과 페어링해 주세요", rest(json, FakeExtensionPort.OFFICIAL));
        phone.capabilities = Set.of("key-grab", "wireless-debugging");
        assertNull(rest(json, FakeExtensionPort.OFFICIAL), "의존은 Dependencies 가 푼다");
    }

    @Test void 우분투가_없어도_되는_확장은_우분투_없이_깔린다() {
        phone.ubuntu = Fit.Ubuntu.NONE;
        assertNull(rest(Examples.one("theme-mac"), FakeExtensionPort.OFFICIAL));
        assertEquals("우분투가 필요해요", rest(Examples.set(Examples.one("theme-mac"), "/needs/ubuntu", "base"), FakeExtensionPort.OFFICIAL));
    }

    @Test void 따로_받을_파일이_있는_확장도_된다() { assertNull(rest(Examples.one("wallpaper"), FakeExtensionPort.OFFICIAL)); }

    @Test void 검색창은_공식_확장만_켠다() {
        phone.builtins = Set.of("search-box");
        Map<String, Object> m = Examples.searchBox();
        assertEquals("공식 확장만 받을 수 있는 권한을 요구해요: 터미널에서 Pocketop 기능 쓰기나 모니터 검색창", rest(m, community("example")));
        assertNull(rest(m, Origin.FILE), "깔리기는 한다. 켜지는지는 AppFeatures.opens 가 본다");
    }
}
