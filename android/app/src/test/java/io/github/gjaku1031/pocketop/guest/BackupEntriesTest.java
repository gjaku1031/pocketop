package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Pocketop 백업 안의 이름 → 풀 자리. 남이 만든 파일이어도 정해진 자리 밖에 쓰지 않는다 (#231) */
class BackupEntriesTest {

    @Test
    void 우분투_앱파일_설정_머리표를_가른다() {
        assertEquals(BackupEntries.Kind.GUEST, BackupEntries.of("linuxfs/usr/bin/bash").kind);
        assertEquals("linuxfs/usr/bin/bash", BackupEntries.of("linuxfs/usr/bin/bash").path);
        assertEquals("linuxfs/home/ubuntu/", BackupEntries.of("linuxfs/home/ubuntu/").path, "폴더 이름의 끝 / 는 그대로");

        BackupEntries.Entry key = BackupEntries.of("files/moonlight/client.key");
        assertEquals(BackupEntries.Kind.APP_FILE, key.kind);
        assertEquals("moonlight/client.key", key.path, "files/ 를 뗀 filesDir 기준 경로");

        assertEquals(BackupEntries.Kind.PREFS, BackupEntries.of(BackupEntries.PREFS).kind);
        assertEquals(BackupEntries.Kind.MANIFEST, BackupEntries.of(BackupEntries.MANIFEST).kind);
    }

    @Test
    void 정해진_자리_밖이나_거슬러_올라가는_이름은_버린다() {
        for (String bad : new String[] {
                "/etc/passwd", "../shared_prefs/pocketop.xml", "linuxfs/../files/x", "linuxfs/a/..", "files/../linuxfs/x",
                "linuxfs\\..\\x", "shared_prefs/pocketop.xml", "pocketop/other.json", "linuxfsX/a", "files/", "", "linuxfs/./a"}) {
            assertNull(BackupEntries.of(bad), bad);
        }
    }

    @Test
    void 앱_파일은_정해진_것만_담는다_우분투_복사본_내려받기_진단_파일은_빼고() {
        assertTrue(BackupEntries.appFile("moonlight/client.crt"), "문라이트 페어링 키");
        assertTrue(BackupEntries.appFile("font.ttf"), "사용자 터미널 글꼴");
        assertTrue(BackupEntries.appFile("extensions/extensions.json"), "확장의 장부");
        assertTrue(BackupEntries.appFile("extensions/bundles/0a/install.sh"), "깔 때 쓴 묶음");
        assertTrue(BackupEntries.appFile("background/.config/pocketop/ext/_app/images/picture/photo-1.jpg"), "설정에서 고른 배경 사진");
        for (String skip : new String[] {"linuxfs/etc/x", "linuxfs.old/x", "linuxfs.backup-1130/usr/x", "linuxfs.test.1796023984/x",
                "guest-dl/ubuntu-base.tar.gz", "guest-install.log", "mouse-lag.tsv", "모르는것/x", "import/linuxfs/x", "live/shm/a", ".wayland-rt/pocketop-ime.sock",
                "gui/app.log", "extensions/restored", "graphics_driver/turnip25.1.0/libvulkan.so", "moonlight/frames.csv",
                "moonlight/log", "moonlight/log/", "moonlight/log/2026-12-12.log", "moonlight/log/bad/20261212-183012-net.csv"}) {
            assertFalse(BackupEntries.appFile(skip), skip);
            assertNull(BackupEntries.of("files/" + skip), "가져올 때도 같은 규칙: " + skip);
        }
    }
}
