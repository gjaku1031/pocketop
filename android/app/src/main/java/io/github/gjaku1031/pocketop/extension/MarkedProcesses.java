package io.github.gjaku1031.pocketop.extension;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * 확장의 프로그램과 그것이 낳은 프로세스 찾기. 부모를 죽여도 자식은 init 으로 옮겨 살아남으므로 (ADR-0003) 가족 관계가 아니라
 * 환경에 남은 표시로 찾는다. 스스로 환경을 비우고 띄운 것은 찾지 못한다.
 */
final class MarkedProcesses {
    /** 엔진의 launch 와 {@link AndroidServicesPort} 가 넣는 변수 */
    static final String VARIABLE = "POCKETOP_RUN";

    private MarkedProcesses() { }

    /** 표시의 값이 조건에 맞는 것의 pid. 읽을 수 없는 프로세스(남의 uid, 그새 끝남)는 건너뛴다 */
    static List<Integer> find(Path proc, Predicate<String> mark) {
        List<Integer> found = new ArrayList<>();
        try (DirectoryStream<Path> all = Files.newDirectoryStream(proc, "[0-9]*")) {
            for (Path p : all) {
                try {
                    for (String v : new String(Files.readAllBytes(p.resolve("environ")), StandardCharsets.UTF_8).split("\0"))
                        if (v.startsWith(VARIABLE + "=") && mark.test(v.substring(VARIABLE.length() + 1))) {
                            found.add(Integer.parseInt(p.getFileName().toString()));
                            break;
                        }
                } catch (IOException | NumberFormatException ignored) { }
            }
        } catch (IOException | DirectoryIteratorException ignored) { }
        return found;
    }
}
