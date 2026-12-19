package io.github.gjaku1031.pocketop.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;

/** 게스트의 Claude 가 읽는 안내글과 스킬 (assets/mcp, assets/mcp-skills) */
class McpGuideTest {
    private static final File ASSETS = new File("src/main/assets");

    private static String read(String path) throws IOException {
        return new String(Files.readAllBytes(new File(ASSETS, path).toPath()), StandardCharsets.UTF_8);
    }

    /** 앱에서 없어진 머신 붙기의 낱말이 남지 않는다 (#144, #187) */
    @Test void 머신_붙기의_낱말이_없다() throws IOException {
        for (String path : new String[]{"mcp/instructions.md", "mcp-skills/manage/SKILL.md"})
            for (String word : new String[]{"패인", "머신"}) assertFalse(read(path).contains(word), path + ": " + word);
    }

    /** 확장 엔진·마켓을 없앴다 (ADR-0069): 없는 도구를 가리키지 않는다 */
    @Test void 없앤_확장_도구를_가리키지_않는다() throws IOException {
        for (String path : new String[]{"mcp/instructions.md", "mcp-skills/manage/SKILL.md"})
            for (String word : new String[]{"extension_", "alerts_", "make-extension", "ext_engine"}) assertFalse(read(path).contains(word), path + ": " + word);
    }

    /** 어느 폰에서나 같은 글이다 */
    @Test void 개발자의_기기_이름이_없다() throws IOException {
        for (String path : new String[]{"mcp/instructions.md", "mcp-skills/manage/SKILL.md"})
            assertFalse(read(path).contains("S24U"), path);
    }

    @Test void 스킬은_모두_읽힌다() throws IOException {
        String[] names = new File(ASSETS, "mcp-skills").list();
        Skills skills = new Skills();
        for (String name : names) skills.add(name, Collections.singletonMap("SKILL.md", read("mcp-skills/" + name + "/SKILL.md").getBytes(StandardCharsets.UTF_8)));
        assertEquals(names.length, skills.all().size());
    }

    @Test void 안내글은_잘리지_않는다() throws IOException {
        assertTrue(read("mcp/instructions.md").length() < 4096, "Claude Code 는 4,096자에서 자른다");
    }
}
