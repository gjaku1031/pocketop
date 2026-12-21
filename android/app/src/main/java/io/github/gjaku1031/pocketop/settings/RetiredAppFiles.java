package io.github.gjaku1031.pocketop.settings;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;

/**
 * 없앤 기능이 앱의 files 폴더에 남긴 것을 치운다 (ADR-0069): 확장의 장부·받은 묶음(extensions), 확장 목록의 캐시(catalog),
 * 확장을 깔던 작업 자리(ext-install), 폰 터미널에 가져온 글꼴의 사본(font.ttf, 쓰다 만 font.ttf.new, 결정 114),
 * 폰 화면의 배경 사진을 줄이고 흐리게 한 사본(wallpaper, 0.6.0 에서 배경 사진을 없앰).
 * 모두 앱만 쓰던 것이다 (글꼴과 사진은 사람이 고른 파일의 사본이고 원본은 폰에 남는다).
 * 확장의 설정 그림(background, 옛 배경 사진의 원본 사본)은 사람이 고른 사진이라 남긴다.
 * 앱이 뜰 때마다 부른다: 없으면 할 일이 없다. 링크는 따라가지 않고 링크만 지운다. 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
public final class RetiredAppFiles {
    /** files 폴더 안의 이름 (폴더나 파일) */
    static final List<String> DIRS = List.of("extensions", "catalog", "ext-install", "font.ttf", "font.ttf.new", "wallpaper");
    /**
     * 없앤 기능의 알림 채널: 확장의 알림(pocketop-extension, ADR-0069). 앱을 올려도 채널은 안드로이드 설정에 남으므로
     * {@code PocketopApp} 이 뜰 때마다 지운다 (없으면 아무 일 없다)
     */
    public static final List<String> CHANNELS = List.of("pocketop-extension");

    private RetiredAppFiles() { }

    /**
     * 치운다. 지우지 못한 것은 남기고 다음에 다시 본다.
     *
     * @param files 앱의 files 폴더
     * @return 다 지운 이름 (이미 없던 것은 빼고)
     */
    public static List<String> sweep(File files) {
        List<String> gone = new ArrayList<>();
        for (String name : DIRS) {
            Path p = new File(files, name).toPath();
            if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) continue;
            try {
                delete(p);
                gone.add(name);
            } catch (IOException e) {
                // 남은 것은 다음에 앱이 뜰 때 다시 본다
            }
        }
        return gone;
    }

    private static void delete(Path top) throws IOException {
        if (!Files.isDirectory(top, LinkOption.NOFOLLOW_LINKS)) {
            Files.delete(top);
            return;
        }
        Files.walkFileTree(top, new SimpleFileVisitor<>() {
            @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
                Files.delete(f);
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult postVisitDirectory(Path d, IOException e) throws IOException {
                if (e != null) throw e;
                Files.delete(d);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
