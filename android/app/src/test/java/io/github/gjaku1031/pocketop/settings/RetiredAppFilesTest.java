package io.github.gjaku1031.pocketop.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** 없앤 기능이 앱의 files 폴더에 남긴 것 치우기 (ADR-0069) */
class RetiredAppFilesTest {
    @TempDir Path files;
    @TempDir Path elsewhere;

    private void put(String rel) throws Exception {
        Path p = files.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, "x");
    }

    @Test void 확장의_장부와_목록_캐시와_작업_자리를_치운다() throws Exception {
        put("extensions/extensions.json");
        put("extensions/bundles/0a/install.sh");
        put("catalog/lists/index.json");
        put("ext-install/x/.part");
        put("font.ttf");
        put("background/.config/pocketop/ext/_app/images/picture/photo-1.jpg");
        put("wallpaper/photo-1.jpg");
        assertEquals(List.of("extensions", "catalog", "ext-install", "font.ttf", "wallpaper"), RetiredAppFiles.sweep(files.toFile()), "결정 114: 가져온 터미널 글꼴의 사본도, 0.6.0: 배경 사진의 사본도");
        for (String gone : RetiredAppFiles.DIRS) assertFalse(Files.exists(files.resolve(gone)), gone);
        assertTrue(Files.exists(files.resolve("background/.config/pocketop/ext/_app/images/picture/photo-1.jpg")), "사람이 고른 사진의 사본은 남긴다");
        assertEquals(List.of(), RetiredAppFiles.sweep(files.toFile()), "다시 불러도 할 일이 없다");
    }

    @Test void 링크는_따라가지_않고_링크만_지운다() throws Exception {
        Files.writeString(elsewhere.resolve("keep"), "x");
        Files.createDirectories(files.resolve("extensions"));
        Files.createSymbolicLink(files.resolve("extensions/out"), elsewhere);
        Files.createSymbolicLink(files.resolve("catalog"), elsewhere);
        assertEquals(List.of("extensions", "catalog"), RetiredAppFiles.sweep(files.toFile()));
        assertTrue(Files.exists(elsewhere.resolve("keep")));
        assertFalse(Files.exists(files.resolve("catalog"), java.nio.file.LinkOption.NOFOLLOW_LINKS));
    }

    @Test void 지우는_알림_채널은_지금_쓰는_채널이_아니다() throws Exception {
        java.util.Set<String> live = new java.util.HashSet<>();
        java.util.regex.Pattern channel = java.util.regex.Pattern.compile("CHANNEL\\s*=\\s*\"([^\"]+)\"");
        try (java.util.stream.Stream<Path> all = Files.walk(Path.of("src/main/java"))) {
            for (Path f : (Iterable<Path>) all.filter(x -> x.toString().endsWith(".java"))::iterator) {
                java.util.regex.Matcher m = channel.matcher(Files.readString(f));
                while (m.find()) live.add(m.group(1));
            }
        }
        assertTrue(live.contains("pocketop"), "채널 이름을 읽었다: " + live);
        for (String gone : RetiredAppFiles.CHANNELS) assertFalse(live.contains(gone), gone + " 은 지금도 쓰는 채널");
    }
}
