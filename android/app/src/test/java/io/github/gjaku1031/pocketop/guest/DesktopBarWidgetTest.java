package io.github.gjaku1031.pocketop.guest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 우리 위젯이 막대와 바탕에 놓였는지를 KDE 배치 파일에서 (#144, #160) */
class DesktopBarWidgetTest {
    private static final DesktopBarWidget.Where NONE = new DesktopBarWidget.Where(false, false);

    @TempDir File home;

    private DesktopBarWidget.Where with(String layout) throws IOException {
        File f = new File(home, DesktopBarWidget.LAYOUT);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), layout.getBytes(StandardCharsets.UTF_8));
        return DesktopBarWidget.where(home);
    }

    @Test void 기본_KDE_배치에는_없다() throws IOException {
        assertEquals(NONE, DesktopBarWidget.where(home), "데스크탑을 켠 적이 없다");
        assertEquals(NONE, with("[Containments][2]\nplugin=org.kde.panel\n\n[Containments][2][Applets][3]\nimmutability=1\nplugin=org.kde.plasma.digitalclock\n"));
    }

    @Test void 위젯이_놓이면_있다() throws IOException {
        assertEquals(new DesktopBarWidget.Where(true, false), with("[Containments][2][Applets][30]\nimmutability=1\nplugin=io.github.gjaku1031.pocketop.bar\n\n[Containments][2][Applets][30][Configuration][General]\npart=connect\n"));
    }

    @Test void 바탕에_놓은_것은_막대와_가른다() throws IOException {
        String desk = "[Containments][1]\nItemGeometries-1280x800=\nformfactor=0\nplugin=org.kde.plasma.folder\n\n", panel = "[Containments][2]\nformfactor=2\nplugin=org.kde.panel\n\n";
        String on = "[Applets][30]\nimmutability=1\nplugin=io.github.gjaku1031.pocketop.bar\n\n";
        assertEquals(new DesktopBarWidget.Where(false, true), with(desk + "[Containments][1]" + on + panel));
        assertEquals(new DesktopBarWidget.Where(true, true), with("[Containments][1]" + on + "[Containments][2]" + on + panel + desk), "containment 의 글이 뒤에 와도");
        assertEquals(NONE, with(desk + "[Containments][1][Applets][30][Configuration]\nplugin=io.github.gjaku1031.pocketop.bar\n"), "설정 안의 같은 글은 위젯이 아니다");
    }

    @Test void 위젯_이름이_확장_starter_의_것과_같다() throws IOException {
        String meta = new String(Files.readAllBytes(new File("../../extensions/starter/plasmoid/metadata.json").toPath()), StandardCharsets.UTF_8);
        assertTrue(meta.contains("\"Id\": \"" + DesktopBarWidget.ID + "\""), meta);
    }
}
