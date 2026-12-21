package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.failure.ShownFailure;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 2단계의 DD-Turnip 넣기 (#455): 이미 깐 게스트에서 2단계를 다시 돌리면 새 판이 옛 판을 덮고, 옛 판이 남지 않는다.
 * ICD(저장소 guest/assets/turnip/)는 드라이버를 넣은 자리를 가리킨다.
 */
class TurnipInstallTest {
    @TempDir Path dir;

    private static final File ICD_ASSET = new File("../../guest/assets/turnip/ddturnip1_icd.json");

    private File root() { return dir.resolve("linuxfs").toFile(); }

    private void put(String rel, String content) throws IOException {
        Path p = dir.resolve("linuxfs").resolve(rel);
        Files.createDirectories(p.getParent());
        Files.write(p, content.getBytes(StandardCharsets.UTF_8));
    }

    private String read(String rel) throws IOException {
        return new String(Files.readAllBytes(dir.resolve("linuxfs").resolve(rel)), StandardCharsets.UTF_8);
    }

    private boolean has(String rel) { return Files.exists(dir.resolve("linuxfs").resolve(rel)); }

    /** 릴리스 zip 과 같은 모양 (v1.0.0·v1.4.0·v1.8.0 모두 이 경로들) */
    private File zip(String version, boolean withLinux) throws IOException {
        File z = dir.resolve("DD-Turnip-" + version + ".zip").toFile();
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(z))) {
            String[][] entries = {
                    {"LICENSES/mesa/MIT", "mit " + version},
                    {"NOTICE", "notice " + version},
                    {"android/libvulkan_freedreno.so", "bionic " + version},
                    {"linux/meta.json", "{\"driverVersion\": \"DD-Turnip-" + version + "\"}"},
                    {"manifest.json", "{}"},
            };
            for (String[] e : entries) {
                out.putNextEntry(new ZipEntry(e[0]));
                out.write(e[1].getBytes(StandardCharsets.UTF_8));
            }
            if (withLinux) {
                out.putNextEntry(new ZipEntry("linux/libvulkan_freedreno.so"));
                out.write(("glibc " + version).getBytes(StandardCharsets.UTF_8));
            }
        }
        return z;
    }

    private static InputStream icd(String content) { return new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)); }

    @Test void 처음_넣으면_드라이버_라이선스_ICD_가_생긴다() throws IOException {
        GuestInstall.installTurnip(zip("v1.8.0", true), root(), icd("새 ICD"));
        assertEquals("glibc v1.8.0", read(GuestInstall.TURNIP_LIB));
        assertTrue(new File(root(), GuestInstall.TURNIP_LIB).canExecute());
        assertEquals("{\"driverVersion\": \"DD-Turnip-v1.8.0\"}", read("usr/share/licenses/dd-turnip/linux/meta.json"));
        assertEquals("mit v1.8.0", read("usr/share/licenses/dd-turnip/LICENSES/mesa/MIT"));
        assertEquals("새 ICD", read(GuestInstall.TURNIP_ICD));
        assertFalse(has("usr/share/licenses/dd-turnip/android/libvulkan_freedreno.so"));   // 안드로이드용·manifest 는 넣지 않는다
        assertFalse(has("usr/share/licenses/dd-turnip/manifest.json"));
    }

    @Test void 옛_판이_깔린_게스트에서는_새_판으로_덮고_옛_폴더를_지운다() throws IOException {
        // 1.0 을 깐 게스트: 드라이버는 판이 든 폴더, ICD 는 그 폴더를 가리킨다
        put("usr/local/lib/dd-turnip-1.0/libvulkan_freedreno.so", "glibc v1.0.0");
        put(GuestInstall.TURNIP_ICD, "옛 ICD → dd-turnip-1.0");
        put("usr/share/licenses/dd-turnip/linux/meta.json", "{\"driverVersion\": \"DD-Turnip-v1.0.0\"}");
        GuestInstall.installTurnip(zip("v1.8.0", true), root(), icd("새 ICD"));
        assertEquals("glibc v1.8.0", read(GuestInstall.TURNIP_LIB));
        assertEquals("새 ICD", read(GuestInstall.TURNIP_ICD));
        assertEquals("{\"driverVersion\": \"DD-Turnip-v1.8.0\"}", read("usr/share/licenses/dd-turnip/linux/meta.json"));
        assertFalse(has("usr/local/lib/dd-turnip-1.0"));
    }

    @Test void 같은_자리에_다른_판이_있으면_판을_비교하지_않고_덮는다() throws IOException {
        GuestInstall.installTurnip(zip("v1.8.0", true), root(), icd("ICD"));
        GuestInstall.installTurnip(zip("v1.0.0", true), root(), icd("ICD"));   // 되돌리기(고정값을 옛 판으로)도 같은 길
        assertEquals("glibc v1.0.0", read(GuestInstall.TURNIP_LIB));
    }

    @Test void 드라이버가_없는_zip_이면_ICD_를_바꾸지_않고_옛_판도_지우지_않는다() throws IOException {
        put("usr/local/lib/dd-turnip-1.0/libvulkan_freedreno.so", "glibc v1.0.0");
        put(GuestInstall.TURNIP_ICD, "옛 ICD");
        put(TurnipUpdate.META, "{\"driverVersion\": \"DD-Turnip-v1.0.0\"}");
        assertThrows(ShownFailure.class, () -> GuestInstall.installTurnip(zip("v9", false), root(), icd("새 ICD")));
        assertEquals("옛 ICD", read(GuestInstall.TURNIP_ICD));
        assertEquals("DD-Turnip-v1.0.0", TurnipUpdate.installed(root()), "판 표시는 드라이버를 넣은 뒤에만 바뀐다: 다음에 다시 한다");
        assertFalse(has("usr/share/licenses/dd-turnip/linux/.meta.json.pocketop-new"));
        assertTrue(has("usr/local/lib/dd-turnip-1.0/libvulkan_freedreno.so"));
    }

    @Test void 옛_폴더를_지우지_못해도_새_판은_들어가고_실패로_끝나지_않는다() throws IOException {
        // 옛 폴더 자리가 지울 수 없는 것: 부모 폴더에 쓰기 권한이 없으면 rm 이 실패한다
        put("usr/local/lib/dd-turnip-1.0/libvulkan_freedreno.so", "glibc v1.0.0");
        File lib = new File(root(), "usr/local/lib");
        File newLib = new File(root(), GuestInstall.TURNIP_LIB);
        Files.createDirectories(newLib.getParentFile().toPath());   // 새 자리는 미리 만들어 둔다 (lib 폴더를 잠그기 전에)
        assertTrue(lib.setWritable(false, false));
        try {
            Assumptions.assumeFalse(new File(lib, "probe").mkdir(), "root 로 돌아 권한이 막히지 않음");
            List<String> left = GuestInstall.installTurnip(zip("v1.8.0", true), root(), icd("새 ICD"));
            assertEquals(Arrays.asList("usr/local/lib/dd-turnip-1.0"), left);
            assertEquals("glibc v1.8.0", read(GuestInstall.TURNIP_LIB));
            assertEquals("새 ICD", read(GuestInstall.TURNIP_ICD));
        } finally {
            lib.setWritable(true, false);
        }
    }

    @Test void 저장소의_ICD_는_드라이버를_넣는_자리를_가리킨다() throws IOException {
        String json = new String(Files.readAllBytes(ICD_ASSET.toPath()), StandardCharsets.UTF_8);
        Matcher m = Pattern.compile("\"library_path\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
        assertTrue(m.find(), "library_path 가 없음: " + json);
        assertEquals("/" + GuestInstall.TURNIP_LIB, m.group(1));
        assertEquals("turnip/" + ICD_ASSET.getName(), GuestInstall.TURNIP_ICD_ASSET);
        assertTrue(GuestInstall.TURNIP_ICD.endsWith("/" + ICD_ASSET.getName()));
        for (String old : GuestInstall.TURNIP_OLD_DIRS) assertFalse(GuestInstall.TURNIP_LIB.startsWith(old + "/"), old);
    }
}
