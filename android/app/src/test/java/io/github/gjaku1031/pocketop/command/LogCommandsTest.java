package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** {@code log read} 가 로그를 읽지 못했을 때의 글 */
class LogCommandsTest {
    @Test void logcat_을_실행하지_못하면_파일을_다시_고르라고_하지_않는다(@TempDir Path dir) throws Exception {
        Path fake = Files.writeString(dir.resolve("logcat"), "실행 파일이 아니다");
        ShownFailure e = assertThrows(ShownFailure.class, () -> LogCommands.runLogcat(List.of(fake.toString(), "-d"), l -> true));
        assertEquals(Texts.get(R.string.log_no_logcat), FailureText.text(e));
    }
}
