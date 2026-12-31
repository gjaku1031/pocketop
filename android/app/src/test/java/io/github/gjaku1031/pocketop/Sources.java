package io.github.gjaku1031.pocketop;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** 소스를 훑는 시험이 볼 앱의 자바 파일: 두 판이 쓰는 것과 한쪽 판의 것 모두. 시험은 어느 판으로 돌든 같은 것을 본다 */
public final class Sources {
    private static final String[] ROOTS = {"src/main/java", "src/hook/java", "src/avf/java"};

    private Sources() { }

    /** @return 앱의 {@code .java} 파일 모두 (이름 차례) */
    public static List<Path> java() throws IOException {
        List<Path> out = new ArrayList<>();
        for (String root : ROOTS) {
            if (!Files.isDirectory(Path.of(root))) continue;
            try (Stream<Path> all = Files.walk(Path.of(root))) {
                all.filter(f -> f.toString().endsWith(".java")).sorted().forEach(out::add);
            }
        }
        return out;
    }
}
