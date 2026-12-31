package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/** 폰 폴더를 늘 가리고, 켜져 있을 때 사용자가 쓰는 프로그램에만 보인다 (ADR-0078). 훅의 동작은 tools/hook-build/test/phone-files-test.sh */
class PhoneBindTest {
    @TempDir Path root;

    private String hidden() {
        List<String> b = new ArrayList<>(List.of("/dev:/dev"));
        PhoneBind.hide(root.toFile(), b);
        b.add("/proc:/proc");
        return String.join("|", b);
    }

    @Test void 꺼져_있으면_폰_저장소의_두_이름이_우분투의_것을_본다() {
        String want = "/dev:/dev|" + root + "/sdcard:/sdcard|" + root + "/storage:/storage|/proc:/proc";
        assertEquals(want, hidden());
        assertEquals(want, PhoneBind.add(hidden(), false));
    }

    /** 제 이름으로 묶은 줄은 훅에게 폰 저장소가 켜졌다는 표시다 (DroidDeck#4626) */
    @Test void 켜면_폰의_것으로_바뀌고_한_번만_든다() {
        String want = "/dev:/dev|/proc:/proc|/storage/emulated/0:/storage/emulated/0|/storage/emulated/0:/sdcard";
        assertEquals(want, PhoneBind.add(hidden(), true));
        assertEquals(want, PhoneBind.add(want, true));
    }

    @Test void 우분투의_sdcard_가_폰을_가리키는_링크여도_가린다() throws IOException {
        Files.createSymbolicLink(root.resolve("sdcard"), Path.of("/storage/emulated/0"));
        assertTrue(hidden().contains(root + "/etc/droiddeck/no-phone-files:/sdcard"), hidden());
    }

    /**
     * 폰 폴더를 보이는 자리는 셋뿐이다. 앱이 스스로 돌리는 것(백업 tar, 설치·지우기, 소리, 원격)을 여기 더하지 않는다:
     * 켜진 채 백업하면 폰의 파일이 백업에 담기고, 설치 스크립트의 실수가 폰의 파일에 닿는다
     */
    @Test void 폰_폴더를_보이는_자리는_데스크탑과_터미널과_즐겨찾기뿐이다() throws IOException {
        Map<String, Integer> found = new TreeMap<>();
        Path main = Path.of("src/main/java");
        try (Stream<Path> all = Files.walk(main)) {
            for (Path p : (Iterable<Path>) all.filter(f -> f.toString().endsWith(".java"))::iterator) {
                String name = p.getFileName().toString();
                int n = 0;
                for (String line : Files.readAllLines(p)) {
                    // LinuxRuntime 의 bindPhoneFiles 는 showPhoneFiles 를 받은 것에만 부른다
                    if (line.contains(".showPhoneFiles()") || !name.equals("LinuxRuntime.java") && line.contains("bindPhoneFiles(")) n++;
                    if (line.contains("PhoneBind.add(")) assertEquals("LinuxRuntime.java", name, "묶기는 bindPhoneFiles 로만");
                    assertFalse(line.contains(":/sdcard\"") , name + ": 폰 폴더를 직접 묶지 않는다");
                }
                if (n > 0) found.put(name, n);
            }
        }
        assertEquals(Map.of("GhosttyBackend.java", 1, "GuiService.java", 1, "AndroidFavouritePort.java", 1), found);
    }
}
