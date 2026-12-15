package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/** 다른 앱의 백업에서 옮기는 설정의 표 (#103, ADR-0023) */
class ImportPrefsTest {
    private static ImportPrefs of(String store, Map<String, Object> values) { return new ImportPrefs(Map.of(store, values)); }

    @Test void 아는_설정만_옮기고_나머지는_이름을_알린다() {
        ImportPrefs p = of("pocketop", Map.of("phoneTextSize", 40, "mouseSpeed", 99f, "termFont", 3));
        assertEquals(Map.of("pocketop", Map.of("phoneTextSize", 40)), p.kept);
        assertEquals(List.of("pocketop/mouseSpeed", "pocketop/termFont"), p.left.stream().sorted().toList(), "범위 밖, 종류가 다름");
    }

    @Test void 자동_시작은_참거짓에서_선택_항목으로_바꾼다() {
        assertEquals(Map.of("autoStart", "off"), of("pocketop", Map.of("autoStart", false)).kept.get("pocketop"));
        assertEquals(Map.of("autoStart", "on"), of("pocketop", Map.of("autoStart", true)).kept.get("pocketop"));
    }

    @Test void 테마를_입은_채_만든_백업은_입기_전의_값을_옮긴다() {
        String worn = "{\"theme\":\"look/light\",\"state\":\"ON\",\"keep\":false,\"desktop\":false,\"was\":{\"phoneColor\":\"black\",\"phoneFont\":null},\"set\":{\"phoneColor\":\"#ffffff\",\"phoneFont\":\"mono\"}}";
        ImportPrefs p = of("pocketop", Map.of("theme", worn, "phoneColor", "#ffffff", "phoneFont", "mono"));
        assertEquals(Map.of("pocketop", Map.of("phoneColor", "black")), p.kept);
        assertEquals(List.of(), p.left);
    }

    @Test void 개발자_옵션은_백업으로_켜지지_않는다() {
        ImportPrefs p = of("pocketop", Map.of("developer", true));
        assertEquals(Map.of(), p.kept);
        assertEquals(List.of("pocketop/developer"), p.left);
    }

    @Test void 없앤_설정과_그_앱에만_맞는_값은_말없이_두고_온다() {
        ImportPrefs p = new ImportPrefs(Map.of("pocketop", Map.of("screensaver", "on"), "pocketop-pacesetter", Map.of("paired", true),
                "setup", Map.of("asked.x", true), "pocketop-off", Map.of("off", true), "pocketop-connect-race", Map.of("hz", 120)));
        assertEquals(Map.of(), p.kept);
        assertEquals(List.of(), p.left);
    }

    @Test void 문라이트의_기기_번호는_페어링_키와_같이_옮긴다() {
        ImportPrefs p = of("moonlight", Map.of("uniqueId", "0123456789abcdef", "모르는것", "x"));
        assertEquals(Map.of("moonlight", Map.of("uniqueId", "0123456789abcdef")), p.kept);
        assertEquals(List.of("moonlight/모르는것"), p.left);
    }

    @Test void 즐겨찾기_타일은_읽히는_것만_옮긴다() {
        String tiles = "[{\"no\":1,\"kind\":\"keys\",\"name\":\"a\",\"value\":\"Ctrl+A\"}]";
        assertEquals(Map.of("pocketop", Map.of("favourites", tiles)), of("pocketop", Map.of("favourites", tiles)).kept);
        assertEquals(List.of("pocketop/favourites"), of("pocketop", Map.of("favourites", "깨짐")).left);
    }
}
