package io.github.gjaku1031.pocketop.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.backup.BackupPrefs;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 이 폰의 값 목록: 앱이 쓰는 저장소는 모두 이 폰의 것이나 옮기는 것으로 나뉘고, 이 폰의 것은 백업에 담기지도 넣어지지도 않는다 (리뷰 B1) */
class DeviceValuesTest {
    private static final Path SRC = Path.of("src/main/java/io/github/gjaku1031/pocketop");
    /** getSharedPreferences("이름" 과 PREFS = "이름" 꼴의 상수 */
    private static final Pattern LITERAL = Pattern.compile("getSharedPreferences\\(\\s*\"([^\"]+)\"");
    private static final Pattern CONSTANT = Pattern.compile("\\b[A-Z_]*PREFS\\s*=\\s*\"([^\"]+)\"");

    /** 기존 방식의 판만 쓰던 저장소: 소스에는 없지만 그 판의 백업에 들어 있을 수 있다 */
    private static final Set<String> BEFORE = Set.of("gui-pace", "gui-phone-output", "wine-finish", "kwin-update", "pocketop-update", "pocketop-shell-worker");

    /** @return 소스에 나오는 저장소 이름 전부 */
    private static Set<String> storesInSource() throws IOException {
        Set<String> out = new TreeSet<>();
        for (Path p : io.github.gjaku1031.pocketop.Sources.java()) {
            String s = Files.readString(p);
            for (Pattern pat : new Pattern[]{LITERAL, CONSTANT}) {
                Matcher m = pat.matcher(s);
                while (m.find()) if (!m.group(1).contains("/")) out.add(m.group(1));   // BackupEntries 의 백업 안 경로는 저장소가 아니다
            }
        }
        return out;
    }

    @Test void 앱이_쓰는_저장소는_모두_이_폰의_것이나_옮기는_것으로_적혀_있다() throws IOException {
        Set<String> found = storesInSource();
        assertTrue(found.contains("pocketop-pacesetter") && found.contains("pocketop"), "소스에서 이름을 모으지 못함: " + found);
        for (String s : found)
            assertTrue(DeviceValues.STORES.contains(s) ^ DeviceValues.CARRIED.contains(s), "settings.DeviceValues 에 이 폰의 것(STORES)인지 옮기는 것(CARRIED)인지 적는다: " + s);
        for (String s : DeviceValues.STORES) assertTrue(found.contains(s) ^ BEFORE.contains(s), "소스에 없는 이름이거나, 앞 판의 것인데 다시 쓴다: " + s);
    }

    @Test void 이_폰의_저장소는_백업에_담지도_넣지도_않는다() {
        for (String s : DeviceValues.STORES) assertFalse(BackupPrefs.included(s), s);
        for (String s : DeviceValues.CARRIED) assertTrue(BackupPrefs.included(s), s);
        assertTrue(DeviceValues.value("pocketop-pacesetter", "paired"));
        assertTrue(DeviceValues.value("pocketop-pacesetter", "wirelessReturnBoot"));
        assertTrue(DeviceValues.value("pocketop", PocketopSettings.DEVELOPER));
        assertFalse(DeviceValues.value("pocketop", PocketopSettings.WIRELESS_USE), "무선 디버깅 쓰기는 옮긴다 (명령으로 시작한 복원만 지금 값: CommandLocked)");
    }

    @Test void 옛_백업에_든_페어링과_부팅_표시는_어느_복원에서도_넣지_않는다() throws IOException {
        // 백업을 담는 곳(Backup 의 저장소 모으기)과 넣는 곳(applyPrefs) 둘 다 included 를 지난다
        String backup = Files.readString(SRC.resolve("backup/Backup.java"));
        assertTrue(backup.contains("if (BackupPrefs.included(name)) all.put(name"), "담을 때");
        assertTrue(backup.contains("if (!BackupPrefs.included(f.getKey())) continue;"), "넣을 때");
        // 화면의 복원(keepLocked=false)도 이 폰의 열쇠는 지금 값 그대로
        Map<String, Object> out = io.github.gjaku1031.pocketop.backup.BackupPrefsAccess.replaced("pocketop",
                Map.of(PocketopSettings.DEVELOPER, true, "phoneTextSize", 20), Map.of("phoneTextSize", 14), false);
        assertEquals(Map.of("phoneTextSize", 20), out);
    }
}
