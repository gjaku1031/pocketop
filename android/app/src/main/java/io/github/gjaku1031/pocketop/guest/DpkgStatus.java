package io.github.gjaku1031.pocketop.guest;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** 게스트 dpkg 상태 파일({@code /var/lib/dpkg/status})에서 패키지가 깔려 있는지와 그 판을 본다. 안드로이드 없이 돈다 (DpkgStatusTest) */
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

    /**
     * 패키지 하나의 판과 상태
     * @param version 판 (예: 4:6.6.7-0ubuntu0.1+droiddeck1)
     * @param ok      끝까지 깔렸다 ("… ok installed"). 도중에 끊긴 패키지는 거짓
     */
    record Entry(String version, boolean ok) { }

    /**
     * @param status dpkg 상태 파일
     * @param names  볼 패키지 이름들
     * @return 이름마다 판과 상태. 판이 없는 것(깔린 적이 없거나 지웠다)은 들지 않는다. 읽지 못하면 빈 것
     */
    static java.util.Map<String, Entry> versions(File status, java.util.Collection<String> names) {
        java.util.Map<String, Entry> out = new java.util.HashMap<>();
        try (BufferedReader r = Files.newBufferedReader(status.toPath(), StandardCharsets.UTF_8)) {
            String name = null, version = null, state = "";
            for (String l; ; ) {
                l = r.readLine();
                if (l == null || l.isEmpty()) {
                    // 지우고 설정만 남은 것(config-files)은 깔린 것이 아니다
                    if (name != null && version != null && !state.endsWith(" config-files")) out.put(name, new Entry(version, state.endsWith(" ok installed")));
                    if (l == null) return out;
                    name = version = null;
                    state = "";
                } else if (l.startsWith("Package: ")) {
                    String n = l.substring(9).trim();
                    name = names.contains(n) ? n : null;
                } else if (l.startsWith("Version: ")) version = l.substring(9).trim();
                else if (l.startsWith("Status: ")) state = l.substring(8).trim();
            }
        } catch (IOException | RuntimeException e) {
            return java.util.Map.of();
        }
    }
}
