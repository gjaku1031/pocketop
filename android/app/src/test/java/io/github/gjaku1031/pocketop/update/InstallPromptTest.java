package io.github.gjaku1031.pocketop.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 설치 직전 확인창 글자: 개발 빌드면 덮어쓴다는 말을 먼저 (#109) */
class InstallPromptTest {

    private static Release release(int code, int commits) throws UpdateFailure {
        StringBuilder body = new StringBuilder("versionCode: " + code + "\nversionName: abc1234\n\n## 커밋\n");
        for (int i = 1; i <= commits; i++) body.append("- 커밋 ").append(i).append(" (abc1234)\n");
        return Release.parse("{\"tag_name\":\"build-" + code + "\",\"body\":" + org.json.JSONObject.quote(body.toString())
                + ",\"assets\":[{\"name\":\"deck-" + code + ".apk\",\"size\":1,"
                + "\"url\":\"https://api.github.com/repos/someone/pocketop/releases/assets/1\"}]}");
    }

    @Test
    void Deck_이_깐_빌드면_세션이_끊긴다는_말과_바뀐_점() throws UpdateFailure {
        InstallPrompt p = InstallPrompt.of(release(185, 2), new Installed(184, false), "main");

        assertEquals("Pocketop 185 설치 (지금 184)", p.title);
        assertEquals("설치하면 Pocketop 이 다시 시작되어 터미널·데스크탑 세션이 끊깁니다.\n\n바뀐 점\n• 커밋 1\n• 커밋 2", p.message);
    }

    @Test
    void 개발_빌드면_브랜치를_덮어쓴다는_말을_먼저() throws UpdateFailure {
        InstallPrompt p = InstallPrompt.of(release(185, 0), new Installed(180, true), "84-ime-test");

        assertTrue(p.message.startsWith("지금 개발 빌드(브랜치 84-ime-test)가 깔려 있어 덮어씁니다.\n\n설치하면 Pocketop 이"), p.message);
    }

    @Test
    void 브랜치를_모르면_개발_빌드라고만() throws UpdateFailure {
        InstallPrompt p = InstallPrompt.of(release(185, 0), new Installed(1, true), "");

        assertTrue(p.message.startsWith("지금 개발 빌드가 깔려 있어 덮어씁니다."), p.message);
    }

    @Test
    void 바뀐_점이_많으면_12개까지만() throws UpdateFailure {
        InstallPrompt p = InstallPrompt.of(release(185, 15), new Installed(184, false), "main");

        assertTrue(p.message.endsWith("• 커밋 12\n… 외 3개"), p.message);
    }
}
