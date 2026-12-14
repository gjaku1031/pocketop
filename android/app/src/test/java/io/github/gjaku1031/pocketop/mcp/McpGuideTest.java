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

    /** 깔지 않은 것의 낱말과 도구가 누구에게나 보이지 않는다 (#144) */
    @Test void 머신_붙기는_따로_둔_글에만_있다() throws IOException {
        for (String path : new String[]{"mcp/instructions.md", "mcp-skills/manage/SKILL.md", "mcp-skills/make-extension/SKILL.md"})
            for (String word : new String[]{"herdr", "패인", "머신"}) assertFalse(read(path).contains(word), path + ": " + word);
        for (String path : new String[]{"mcp/instructions.md", "mcp-skills/manage/SKILL.md"}) assertTrue(read(path).contains("alerts_mute"), path);
        assertTrue(read("mcp/instructions-herdr.md").startsWith("\n"), "앞 글의 마지막 목록에 이어 붙지 않게");
        assertTrue(read("mcp-skills/herdr/SKILL.md").contains("alerts_mute"));
    }

    /** 어느 폰에서나 같은 글이다 */
    @Test void 개발자의_기기_이름이_없다() throws IOException {
        for (String path : new String[]{"mcp/instructions.md", "mcp/instructions-herdr.md", "mcp-skills/manage/SKILL.md", "mcp-skills/make-extension/SKILL.md", "mcp-skills/herdr/SKILL.md"})
            assertFalse(read(path).contains("S24U"), path);
    }

    @Test void 스킬은_모두_읽힌다() throws IOException {
        String[] names = new File(ASSETS, "mcp-skills").list();
        Skills skills = new Skills();
        for (String name : names) skills.add(name, Collections.singletonMap("SKILL.md", read("mcp-skills/" + name + "/SKILL.md").getBytes(StandardCharsets.UTF_8)));
        assertEquals(names.length, skills.all().size());
    }

    @Test void 안내글은_둘을_이어도_잘리지_않는다() throws IOException {
        assertTrue((read("mcp/instructions.md") + read("mcp/instructions-herdr.md")).length() < 4096, "Claude Code 는 4,096자에서 자른다");
    }
}
