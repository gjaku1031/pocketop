package io.github.gjaku1031.pocketop.guest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 우리 위 막대 위젯이 놓였는지를 KDE 배치 파일에서 (#144) */
class DesktopBarWidgetTest {
    @TempDir File home;

    private boolean with(String layout) throws IOException {
        File f = new File(home, DesktopBarWidget.LAYOUT);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), layout.getBytes(StandardCharsets.UTF_8));
        return DesktopBarWidget.placed(home);
    }

    @Test void 기본_KDE_배치에는_없다() throws IOException {
        assertFalse(DesktopBarWidget.placed(home), "데스크탑을 켠 적이 없다");
        assertFalse(with("[Containments][2]\nplugin=org.kde.panel\n\n[Containments][2][Applets][3]\nimmutability=1\nplugin=org.kde.plasma.digitalclock\n"));
    }

    @Test void 위젯이_놓이면_있다() throws IOException {
        assertTrue(with("[Containments][2][Applets][30]\nimmutability=1\nplugin=io.github.gjaku1031.pocketop.bar\n\n[Containments][2][Applets][30][Configuration][General]\npart=connect\n"));
    }

    @Test void 위젯_이름이_게스트에_까는_것과_같다() {
        assertTrue(new File("../../guest/rootfs/usr/share/plasma/plasmoids/" + DesktopBarWidget.ID + "/metadata.json").isFile());
    }
}
