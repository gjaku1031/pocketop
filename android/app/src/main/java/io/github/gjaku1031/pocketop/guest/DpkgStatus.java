package io.github.gjaku1031.pocketop.guest;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** 게스트 dpkg 상태 파일({@code /var/lib/dpkg/status})에서 패키지 하나가 깔려 있는지 본다. 안드로이드 없이 돈다 (DpkgStatusTest) */
final class DpkgStatus {
    private DpkgStatus() { }

    /**
     * @param status  dpkg 상태 파일
     * @param name    패키지 이름 (아키텍처가 붙은 여러 항목이면 어느 하나라도)
     * @return 그 패키지의 Status 가 "… ok installed" 다 ("install" 과 apt-mark hold 한 "hold"). 파일이 없거나 읽지 못하면 false
     */
    static boolean installed(File status, String name) {
        try (BufferedReader r = Files.newBufferedReader(status.toPath(), StandardCharsets.UTF_8)) {
            boolean mine = false;
            for (String l; (l = r.readLine()) != null; ) {
                if (l.isEmpty()) mine = false;
                else if (l.startsWith("Package: ")) mine = l.substring(9).trim().equals(name);
                else if (mine && l.startsWith("Status: ") && l.substring(8).trim().endsWith(" ok installed")) return true;
            }
        } catch (IOException | RuntimeException e) {
            return false;
        }
        return false;
    }
}
