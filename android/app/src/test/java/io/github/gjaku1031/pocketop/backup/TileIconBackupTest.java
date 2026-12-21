package io.github.gjaku1031.pocketop.backup;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.TileIcons;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** 홈 타일의 아이콘 이미지가 Pocketop 백업을 오간다 (사용자 12-15): 그림 파일은 앱 파일 칸으로, 짝은 설정으로. 그림이 없던 옛 백업도 읽힌다 */
class TileIconBackupTest {
    private static final char[] PASSWORD = "testpass123".toCharArray();
    @TempDir Path dir;

    /** files 의 앱 파일과 이 설정으로 백업을 만든다 */
    private static byte[] export(File files, Map<String, Object> pocketop) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Backup.Writer w = Backup.open(out, PASSWORD, t -> { }, BackupWriterTest.JVM);
        Backup.addAppFiles(w, files);
        w.bytes(BackupEntries.PREFS, BackupPrefs.toJson(Map.of("pocketop", pocketop)).getBytes(StandardCharsets.UTF_8), 0);
        w.close();
        return out.toByteArray();
    }

    private static Backup.Unpacked unpack(byte[] backup, File stage) throws IOException {
        Files.createDirectories(stage.toPath());
        try (InputStream in = new GZIPInputStream(BackupCipher.decrypt(new ByteArrayInputStream(backup), PASSWORD))) {
            return Backup.unpack(in, stage, null, t -> { });
        }
    }

    @Test void 그림_파일과_짝이_함께_돌아온다() throws IOException {
        File files = dir.resolve("files").toFile();
        Path icons = files.toPath().resolve(TileIcons.DIR);
        Files.createDirectories(icons);
        byte[] gif = "GIF89a 움직이는 그림".getBytes(StandardCharsets.UTF_8);
        TileIcons pairs = TileIcons.of("").with("fav:1", TileIcons.Kind.GIF).with("weather/now", TileIcons.Kind.PNG);
        for (String f : pairs.files()) Files.write(icons.resolve(f), gif);

        File stage = dir.resolve("stage").toFile();
        Backup.Unpacked u = unpack(export(files, Map.of(PocketopSettings.TILE_ICONS, pairs.save())), stage);

        assertTrue(u.appFiles);
        for (String f : pairs.files()) assertArrayEquals(gif, Files.readAllBytes(stage.toPath().resolve(BackupEntries.APP_FILES + TileIcons.DIR + "/" + f)), f);
        TileIcons back = TileIcons.of((String) BackupPrefs.fromJson(u.prefsJson).get("pocketop").get(PocketopSettings.TILE_ICONS));
        assertEquals(pairs, back);
        List<String> restored = List.of(stage.toPath().resolve(BackupEntries.APP_FILES + TileIcons.DIR).toFile().list());
        assertEquals(List.of(), back.tidy(restored, id -> false).delete(), "돌아온 그림은 모두 짝이 있다");
    }

    @Test void 그림이_없던_옛_백업도_읽히고_남은_그림은_치운다() throws IOException {
        File old = dir.resolve("old").toFile();
        Files.createDirectories(old.toPath().resolve("moonlight"));
        Files.writeString(old.toPath().resolve("moonlight/client.crt"), "키");
        File stage = dir.resolve("stage").toFile();
        Backup.Unpacked u = unpack(export(old, Map.of(PocketopSettings.HOME_TILES, "phoneterm,ubuntu")), stage);

        assertTrue(u.appFiles);
        assertFalse(stage.toPath().resolve(BackupEntries.APP_FILES + TileIcons.DIR).toFile().exists());
        Object saved = BackupPrefs.fromJson(u.prefsJson).get("pocketop").get(PocketopSettings.TILE_ICONS);
        assertEquals(null, saved, "옛 백업에는 짝이 없다");
        // 복원은 설정을 통째로 바꾸고 앱 파일은 덮어 합친다: 복원 전에 있던 그림은 짝 없이 남고, 앱이 다시 뜰 때 치운다
        TileIcons.Tidy t = TileIcons.of((String) saved).tidy(List.of("fav=1.gif", "icon123.part"), id -> false);
        assertEquals(TileIcons.of(""), t.kept());
        assertEquals(List.of("fav=1.gif", "icon123.part"), t.delete());
    }

    @Test void 아이콘_폴더는_앱_파일로_담는다() {
        assertTrue(BackupEntries.appFile(TileIcons.DIR + "/fav=1.gif"));
        assertTrue(BackupEntries.appFile(TileIcons.DIR + "/weather+now.png"));
        assertFalse(BackupEntries.appFile(TileIcons.DIR + "/../font.ttf"));
    }
}
