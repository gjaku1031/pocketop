package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** dpkg 상태 파일에서 패키지가 깔려 있는지 */
class DpkgStatusTest {
    @TempDir Path dir;

    private File status(String text) throws Exception {
        Path p = dir.resolve("status");
        Files.write(p, text.getBytes(StandardCharsets.UTF_8));
        return p.toFile();
    }

    @Test void 깔린_것만_깔렸다고_본다() throws Exception {
        File f = status("Package: hangover-libwow64fex\nStatus: install ok installed\n\n"
                + "Package: hangover-wine\nStatus: install ok installed\nVersion: 11.16\n\n");
        assertTrue(DpkgStatus.installed(f, "hangover-wine"));
        assertFalse(DpkgStatus.installed(f, "hangover"), "이름이 앞부분만 같은 것은 아니다");
        assertTrue(DpkgStatus.installed(status("Package: hangover-wine\nStatus: hold ok installed\n\n"), "hangover-wine"), "apt-mark hold 한 것도 깔려 있다");
    }

    @Test void apt_remove_로_지운_것은_설정만_남아도_깔리지_않았다() throws Exception {
        assertFalse(DpkgStatus.installed(status("Package: hangover-wine\nStatus: deinstall ok config-files\n\n"), "hangover-wine"));
        assertFalse(DpkgStatus.installed(status("Package: fonts-nanum\nStatus: install ok installed\n\n"), "hangover-wine"));
        assertFalse(DpkgStatus.installed(dir.resolve("없음").toFile(), "hangover-wine"));
    }
}
