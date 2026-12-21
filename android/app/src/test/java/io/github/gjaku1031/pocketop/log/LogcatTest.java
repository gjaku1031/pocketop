package io.github.gjaku1031.pocketop.log;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** logcat 을 돌리지 못한 것과 비어 있는 것을 가른다 */
class LogcatTest {
    @TempDir Path dir;

    @Test void 실행할_수_없는_파일이면_돌리지_못했다고_한다() throws IOException {
        // 루트 도구가 logcat 자리에 다른 파일을 끼워 둔 폰: 파일은 있는데 앱은 실행하지 못한다
        Path fake = Files.writeString(dir.resolve("logcat"), "실행 파일이 아니다");
        assertThrows(Logcat.NotRun.class, () -> Logcat.read(List.of(fake.toString(), "-d"), l -> true));
        assertThrows(Logcat.NotRun.class, () -> Logcat.read(List.of(dir.resolve("none").toString()), l -> true));
    }

    @Test void 담을_줄_없이_실패로_끝나도_돌리지_못한_것이다() {
        assertThrows(Logcat.NotRun.class, () -> Logcat.read(List.of("sh", "-c", "echo usage; exit 1"), l -> false));
    }

    @Test void 담은_줄이_있으면_실패로_끝나도_쓴다() throws IOException {
        assertEquals(List.of("a"), Logcat.read(List.of("sh", "-c", "echo a; echo b; exit 1"), l -> l.equals("a")));
    }

    @Test void 비어_있는_것은_실패가_아니다() throws IOException {
        assertEquals(List.of(), Logcat.read(List.of("sh", "-c", "echo b"), l -> l.equals("a")));
    }
}
