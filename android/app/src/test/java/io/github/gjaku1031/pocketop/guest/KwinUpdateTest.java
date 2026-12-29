package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.guest.KwinUpdate.Plan;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** 깔린 KWin 을 고친 것으로 바꿀지 (ADR-0084): 아는 판만 바꾸고, 사람이 올린 것과 더 새 팩에서는 물러난다 */
class KwinUpdateTest {
    @TempDir Path root;

    private static final String OLD = "4:6.6.6-0ubuntu0.1+droiddeck1", PACK = "4:6.6.7-0ubuntu0.1+droiddeck1", FIXED = PACK + "+pocketop1";

    /** dpkg 상태 파일을 만들어 읽는다 */
    private Map<String, DpkgStatus.Entry> have(String lib, String common, String data, String wayland) throws IOException {
        return have("hold ok installed", lib, common, data, wayland);
    }

    private Map<String, DpkgStatus.Entry> have(String state, String lib, String common, String data, String wayland) throws IOException {
        String s = "Package: bash\nStatus: install ok installed\nVersion: 5.3-1\n\n"
                + entry("kwin-addons", "install ok installed", "4:6.6.7-0ubuntu0.1")
                + entry("libkwin6", state, lib) + entry("kwin-common", state, common) + entry("kwin-data", state, data) + entry("kwin-wayland", state, wayland);
        Path p = root.resolve("var/lib/dpkg/status");
        Files.createDirectories(p.getParent());
        Files.write(p, s.getBytes(StandardCharsets.UTF_8));
        return KwinUpdate.installed(root.toFile());
    }

    private static String entry(String name, String state, String version) {
        return version == null ? "" : "Package: " + name + "\nStatus: " + state + "\nArchitecture: arm64\nVersion: " + version + "\nDescription: x\n Version: 9\n\n";
    }

    private static List<String> names(List<GuestManifest.Pin> pins) {
        return pins.stream().map(p -> p.name.substring(0, p.name.indexOf('_'))).toList();
    }

    @Test void 새_팩이면_libkwin6_하나만_바꾼다() throws IOException {
        Map<String, DpkgStatus.Entry> h = have(PACK, PACK, PACK, PACK);
        assertEquals(Plan.REPLACE, KwinUpdate.plan(h, true, false));
        assertEquals(List.of("libkwin6"), names(KwinUpdate.needed(h)));
    }

    @Test void 옛_팩으로_깐_폰은_나머지_셋을_받을_곳이_생길_때까지_그대로_둔다() throws IOException {
        Map<String, DpkgStatus.Entry> h = have(OLD, OLD, OLD, OLD);
        assertEquals(4, KwinUpdate.needed(h).size());
        boolean all = KwinUpdate.needed(h).stream().noneMatch(p -> p.urls.isEmpty());
        assertEquals(all ? Plan.REPLACE : Plan.LEAVE, KwinUpdate.plan(h, true, false), "받지 못할 것을 앱이 뜰 때마다 해 보지 않는다");
    }

    @Test void 이미_고친_것이면_그대로() throws IOException {
        Map<String, DpkgStatus.Entry> h = have(FIXED, PACK, PACK, PACK);
        assertEquals(Plan.CURRENT, KwinUpdate.plan(h, true, false));
        assertTrue(KwinUpdate.needed(h).isEmpty());
    }

    @Test void 데스크톱이_없으면_하지_않는다() throws IOException {
        assertEquals(Plan.NO_DESKTOP, KwinUpdate.plan(have(PACK, PACK, PACK, PACK), false, false));
    }

    @Test void 사람이_apt_로_올린_것은_덮지_않는다() throws IOException {
        String ubuntu = "4:6.6.7-0ubuntu0.1";
        assertEquals(Plan.LEAVE, KwinUpdate.plan(have(ubuntu, ubuntu, ubuntu, ubuntu), true, false));
        assertEquals(Plan.LEAVE, KwinUpdate.plan(have("4:6.6.8-0ubuntu0.1", PACK, PACK, PACK), true, false), "하나만 올렸어도");
        assertEquals(Plan.LEAVE, KwinUpdate.plan(have(OLD, "4:6.6.8-0ubuntu0.1", OLD, OLD), true, false));
    }

    @Test void 상류의_고침이_든_새_KWin_이_오면_물러난다() throws IOException {
        String next = "4:6.7.0-0ubuntu1+droiddeck1";
        assertEquals(Plan.LEAVE, KwinUpdate.plan(have(next, next, next, next), true, false));
    }

    @Test void 꾸러미가_빠졌거나_상태를_못_읽으면_그대로_둔다() throws IOException {
        assertEquals(Plan.LEAVE, KwinUpdate.plan(have(PACK, PACK, PACK, null), true, false));
        assertEquals(Plan.LEAVE, KwinUpdate.plan(KwinUpdate.installed(new File("/nonexistent")), true, false));
        assertEquals(Plan.LEAVE, KwinUpdate.plan(have("deinstall ok config-files", PACK, PACK, PACK, PACK), true, false), "지우고 설정만 남은 것");
    }

    /** libkwin6 을 깔다 끊긴 폰 */
    private Map<String, DpkgStatus.Entry> cut() throws IOException {
        have("install ok installed", FIXED, PACK, PACK, PACK);
        Path p = root.resolve("var/lib/dpkg/status");
        Files.writeString(p, Files.readString(p).replace("Package: libkwin6\nStatus: install ok installed", "Package: libkwin6\nStatus: install ok unpacked"));
        return KwinUpdate.installed(root.toFile());
    }

    @Test void 깔다_끊긴_것은_다시_깐다() throws IOException {
        Map<String, DpkgStatus.Entry> h = cut();
        assertEquals(Plan.REPLACE, KwinUpdate.plan(h, true, false));
        assertEquals(List.of("libkwin6"), names(KwinUpdate.needed(h)));
    }

    @Test void 묶기_전에_끊긴_것은_묶기만_다시_한다() throws IOException {
        assertFalse(KwinUpdate.interrupted(root.toFile()));
        Files.createDirectories(root.resolve("var/lib/pocketop"));
        Files.writeString(root.resolve("var/lib/pocketop/kwin-installing"), "libkwin6 \n");
        assertTrue(KwinUpdate.interrupted(root.toFile()));
        assertEquals(Plan.HOLD, KwinUpdate.plan(have("install ok installed", FIXED, PACK, PACK, PACK), true, true));
        assertTrue(Plan.HOLD.todo());
        assertEquals(Plan.REPLACE, KwinUpdate.plan(cut(), true, true), "덜 깔렸으면 깔기부터");
        assertEquals(Plan.LEAVE, KwinUpdate.plan(have("4:6.6.8-0ubuntu0.1", PACK, PACK, PACK), true, true), "그새 사람이 올렸으면 그대로");
        assertEquals(Plan.CURRENT, KwinUpdate.plan(have("install ok installed", FIXED, PACK, PACK, PACK), true, false), "사람이 스스로 푼 것은 그대로");
    }

    @Test void 막_끈_데스크톱은_정해진_만큼만_기다린다() {
        int[] left = {3}, naps = {0};
        assertTrue(KwinUpdate.closed(() -> left[0]-- > 0, 5, () -> naps[0]++));
        assertEquals(3, naps[0]);
        naps[0] = 0;
        assertFalse(KwinUpdate.closed(() -> true, 5, () -> naps[0]++));
        assertEquals(5, naps[0]);
        assertFalse(KwinUpdate.closed(() -> true, 0, () -> naps[0]++), "기다리지 않는 쪽");
        assertEquals(5, naps[0]);
    }

    @Test void 고정값의_판은_짓는_스크립트의_판과_같다() throws IOException {
        File build = new File("../../tools/kwin-build/build.sh");
        String s = new String(Files.readAllBytes(build.toPath()), StandardCharsets.UTF_8);
        String made = value(s, "UPSTREAM") + value(s, "SUFFIX");
        assertEquals(made, KwinUpdate.FIXED);
        assertEquals(FIXED, "4:" + made);
        String url = GuestManifest.KWIN[0].urls.get(0);
        assertTrue(url.endsWith("/libkwin6_" + made.replace("+", "%2B") + "_arm64.deb"), url);
        for (GuestManifest.Pin p : GuestManifest.KWIN) {
            assertTrue(p.sha256.matches("[0-9a-f]{64}") && p.size > 100_000, p.name);
            assertTrue(p.name.matches("[a-z0-9-]+_[0-9A-Za-z.+~-]+"), "apt 가 읽는 파일 이름: " + p.name);
        }
    }

    private static String value(String script, String name) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?m)^" + name + "=(\\S+)$").matcher(script);
        assertTrue(m.find(), name);
        return m.group(1);
    }
}
