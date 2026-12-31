package io.github.gjaku1031.pocketop.backup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.json.JSONObject;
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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** 백업에 더한 우분투의 쪽지(guest.json, packages.txt): 만들지 못해도 백업은 되고, 이름을 모르는 가져오기는 건너뛴다 */
class GuestNotesBackupTest {
    private static final char[] PASSWORD = "testpass123".toCharArray();
    @TempDir Path dir;

    private void put(String path, String text) throws IOException {
        Path f = dir.resolve("files").resolve(path);
        Files.createDirectories(f.getParent());
        Files.write(f, text.getBytes(StandardCharsets.UTF_8));
    }

    /** 앱의 내보내기와 같은 차례로 담는다 */
    private byte[] export() throws IOException {
        File files = dir.resolve("files").toFile();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Backup.Writer w = Backup.open(out, PASSWORD, BackupWriterTest.JVM);
        w.bytes(BackupEntries.MANIFEST, "{\"format\":3}".getBytes(StandardCharsets.UTF_8), 0);
        w.bytes(BackupEntries.PREFS, "{}".getBytes(StandardCharsets.UTF_8), 0);
        Backup.addAppFiles(w, files);
        HookGuestBackup.addNotes(w, new File(files, BackupEntries.GUEST_DIR), 0);
        GuestTar.create(w, files, GuestTarTest.LOCAL, dir.resolve("c.log").toFile());
        w.close();
        return out.toByteArray();
    }

    private static InputStream open(byte[] backup) throws IOException {
        return new GZIPInputStream(BackupCipher.decrypt(new ByteArrayInputStream(backup), PASSWORD));
    }

    /** 우분투 앞에 담긴 것들 */
    private static Map<String, String> front(byte[] backup) throws IOException {
        Map<String, String> all = new LinkedHashMap<>();
        try (InputStream in = open(backup)) {
            byte[] h = new byte[512];
            while (Backup.readFully(in, h)) {
                String name = Backup.cstr(h, 0, 100);
                if (name.isEmpty() || name.startsWith("linuxfs")) break;
                byte[] data = new byte[(int) Backup.parseNumber(h, 124, 12)];
                Backup.readFully(in, data);
                Backup.skip(in, Backup.pad(data.length));
                all.put(name, new String(data, StandardCharsets.UTF_8));
            }
        }
        return all;
    }

    private void restores(byte[] backup) throws IOException {
        File stage = Files.createDirectory(dir.resolve("stage")).toFile();
        Backup.Unpacked u;
        try (InputStream in = open(backup)) {
            u = Backup.unpack(in, stage, GuestTar.extractor(stage, dir.resolve("x.log").toFile(), GuestTarTest.LOCAL), t -> { });
        }
        assertTrue(u.guest && u.appFiles);
        assertEquals("{}", u.prefsJson);
        assertEquals("글", Files.readString(stage.toPath().resolve("linuxfs/home/ubuntu/a.txt")));
        assertEquals("열쇠", Files.readString(stage.toPath().resolve("files/moonlight/client.key")));
        assertFalse(Files.exists(stage.toPath().resolve("pocketop")), "쪽지는 풀지 않는다");
    }

    @Test void 쪽지가_우분투_앞에_담기고_가져오기는_그것을_건너뛴다() throws Exception {
        put("moonlight/client.key", "열쇠");
        put("linuxfs/home/ubuntu/a.txt", "글");
        put("linuxfs/usr/lib/os-release", "VERSION_ID=\"26.04\"\n");
        put("linuxfs/var/lib/dpkg/status", "Package: htop\nStatus: install ok installed\nArchitecture: arm64\nVersion: 3.4\n");
        byte[] backup = export();

        Map<String, String> front = front(backup);
        assertEquals("htop 3.4\n", front.get(BackupEntries.GUEST_PACKAGES));
        JSONObject about = new JSONObject(front.get(BackupEntries.GUEST_ABOUT));
        assertEquals("26.04", about.getString("ubuntu"));
        assertTrue(about.getLong("bytes") >= about.getLong("homeBytes") && about.getLong("homeBytes") > 0, about.toString());
        assertNull(BackupEntries.of(BackupEntries.GUEST_ABOUT));
        assertNull(BackupEntries.of(BackupEntries.GUEST_PACKAGES));
        restores(backup);
    }

    @Test void 쪽지를_만들지_못해도_백업은_된다() throws Exception {
        put("moonlight/client.key", "열쇠");
        put("linuxfs/home/ubuntu/a.txt", "글");
        byte[] backup = export();   // os-release 도 dpkg 장부도 없다

        Map<String, String> front = front(backup);
        assertFalse(front.containsKey(BackupEntries.GUEST_ABOUT) || front.containsKey(BackupEntries.GUEST_PACKAGES), front.keySet().toString());
        restores(backup);
    }
}
