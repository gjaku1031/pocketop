package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.github.gjaku1031.pocketop.guest.TurnipUpdate.Plan;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** 이미 깔린 데스크톱의 DD-Turnip 을 박힌 판으로 맞출지 (메인 결정 12-20): 깔린 판·박힌 판·데스크톱 유무·도는 중 → 할 일 */
class TurnipUpdateTest {
    @TempDir Path dir;

    private static final String NOW = GuestManifest.TURNIP.name;

    private File root() { return dir.resolve("data/io.github.gjaku1031.pocketop/files/linuxfs").toFile(); }

    private void put(String rel, String content) throws IOException {
        Path p = root().toPath().resolve(rel);
        Files.createDirectories(p.getParent());
        Files.write(p, content.getBytes(StandardCharsets.UTF_8));
    }

    // ---------- 판정 ----------
    @Test void 데스크톱이_없으면_아무것도_하지_않는다() {
        assertEquals(Plan.NO_DESKTOP, TurnipUpdate.plan("DD-Turnip-v1.4.0", NOW, false, false));
        assertEquals(Plan.NO_DESKTOP, TurnipUpdate.plan(null, NOW, false, true));
    }

    @Test void 판이_같으면_그대로() {
        assertEquals(Plan.CURRENT, TurnipUpdate.plan(NOW, NOW, true, false));
        assertEquals(Plan.CURRENT, TurnipUpdate.plan(NOW, NOW, true, true));
    }

    @Test void 판이_다르면_갈아_끼운다() {
        assertEquals(Plan.REPLACE, TurnipUpdate.plan("DD-Turnip-v1.4.0", NOW, true, false));
        assertEquals(Plan.REPLACE, TurnipUpdate.plan("DD-Turnip-v9.9.9", NOW, true, false), "박힌 판이 더 옛것이어도 박힌 판으로");
    }

    @Test void 그대로_두기로_한_판은_바꾸지_않는다() {
        assertEquals(Plan.CURRENT, TurnipUpdate.plan("DD-Turnip-v1.8.0", NOW, true, false));
        assertEquals(Plan.CURRENT, TurnipUpdate.plan("DD-Turnip-v1.8.0", NOW, true, true), "데스크톱을 내렸다 켜라는 말도 하지 않는다");
    }

    @Test void 표시가_없으면_옛_판으로_본다() {
        assertEquals(Plan.REPLACE, TurnipUpdate.plan(null, NOW, true, false));
    }

    @Test void 데스크톱이_돌고_있으면_다음에() {
        assertEquals(Plan.DESKTOP_RUNNING, TurnipUpdate.plan("DD-Turnip-v1.4.0", NOW, true, true));
        assertEquals(Plan.DESKTOP_RUNNING, TurnipUpdate.plan(null, NOW, true, true));
    }

    // ---------- 깔린 판 읽기 ----------
    @Test void 깔린_판은_meta_json_의_driverVersion() throws IOException {
        assertNull(TurnipUpdate.installed(root()));
        put(TurnipUpdate.META, "{\n  \"name\": \"x\",\n  \"driverVersion\" : \"DD-Turnip-v1.4.0\",\n  \"mesa\": \"27\"\n}");
        assertEquals("DD-Turnip-v1.4.0", TurnipUpdate.installed(root()));
        put(TurnipUpdate.META, "{}");
        assertNull(TurnipUpdate.installed(root()), "깨졌거나 키가 없으면 모름 = 옛 판");
    }

    @Test void 설치가_남기는_표시를_읽는다() throws IOException {
        // install 이 zip 의 linux/meta.json 을 넣는 자리와 TurnipUpdate 가 읽는 자리가 같다
        File zip = dir.resolve("t.zip").toFile();
        try (java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(zip))) {
            out.putNextEntry(new java.util.zip.ZipEntry("linux/meta.json"));
            out.write(("{\"driverVersion\": \"" + NOW + "\"}").getBytes(StandardCharsets.UTF_8));
            out.putNextEntry(new java.util.zip.ZipEntry("linux/libvulkan_freedreno.so"));
            out.write("glibc".getBytes(StandardCharsets.UTF_8));
        }
        TurnipUpdate.install(zip, root(), new java.io.ByteArrayInputStream("icd".getBytes(StandardCharsets.UTF_8)));
        assertEquals(NOW, TurnipUpdate.installed(root()));
        assertEquals(Plan.CURRENT, TurnipUpdate.plan(TurnipUpdate.installed(root()), NOW, true, false));
    }
}
