package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.fail;

import io.github.gjaku1031.pocketop.mcp.Commands;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;

/**
 * docs/COMMANDS.md 가 명령의 선언과 같은지 (CI). 다르면 tools/dev/commands-doc.sh 로 다시 만든다:
 * 이 시험을 POCKETOP_WRITE_COMMANDS_DOC=1 로 돌리면 파일을 쓰고, 빌드 PC 에서 돌면 실패 글의 base64 줄을 스크립트가 받아 쓴다.
 */
class CommandsDocTest {
    /** 시험은 android/app 에서 돈다 */
    static final File DOC = new File("../../docs/COMMANDS.md");

    @Test void 문서가_명령의_선언과_같다() throws IOException {
        Commands cs = new Commands();
        CommandCatalog.fill(cs, CommandCatalog.Ports.none());
        String want = Help.markdown(cs);
        if (System.getenv("POCKETOP_WRITE_COMMANDS_DOC") != null) Files.write(DOC.toPath(), want.getBytes(StandardCharsets.UTF_8));
        String have = DOC.isFile() ? new String(Files.readAllBytes(DOC.toPath()), StandardCharsets.UTF_8) : "";
        if (!want.equals(have))
            fail("docs/COMMANDS.md 가 명령의 선언과 다르다. tools/dev/commands-doc.sh 로 다시 만든다.\nCOMMANDS.md base64: "
                    + Base64.getEncoder().encodeToString(want.getBytes(StandardCharsets.UTF_8)));
    }
}
