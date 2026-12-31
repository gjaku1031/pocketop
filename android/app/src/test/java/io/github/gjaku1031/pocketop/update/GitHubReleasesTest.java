package io.github.gjaku1031.pocketop.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.net.HttpURLConnection;

/** 업데이트는 인증 없이 공개 주소로 묻고 받는다 (결정 132) */
class GitHubReleasesTest {
    @Test void 채널마다_공개_REST_주소를_묻는다() {
        String repo = "https://api.github.com/repos/" + GitHubReleases.NAME;
        assertEquals(GitHubReleases.HOME, "https://github.com/" + GitHubReleases.NAME);
        assertEquals(repo + "/releases/latest", GitHubReleases.url(Channel.STABLE));
        // 개발판은 prerelease 가 든 목록에서 가장 큰 번호를 고른다 (그대로)
        assertEquals(repo + "/releases?per_page=30", GitHubReleases.url(Channel.DEV));
        // 지금 판의 릴리스가 훨씬 자주 나온다: 마지막 avf 판이 첫 쪽에서 밀려나지 않게 길게 묻는다
        assertEquals(repo + "/releases?per_page=100", GitHubReleases.url(Channel.AVF));
    }

    @Test void 연결에_인증_머리가_없다() throws Exception {
        for (String url : new String[]{GitHubReleases.url(Channel.STABLE), GitHubReleases.url(Channel.DEV),
                GitHubReleases.HOME + "/releases/download/v0.6.0/pocketop-0.6.0.apk"}) {
            HttpURLConnection c = GitHubHttp.open(url, "application/vnd.github+json");
            assertNull(c.getRequestProperty("Authorization"), url);
            assertEquals("pocketop", c.getRequestProperty("User-Agent"));
            assertFalse(c.getInstanceFollowRedirects(), "리다이렉트는 직접 따라간다");
        }
    }

    @Test void APK_는_github_com_의_공개_자산_주소에서만_받는다() {
        assertTrue(Release.publicAsset("https://github.com/someone/pocketop/releases/download/v0.6.0/pocketop-0.6.0.apk"));
        assertFalse(Release.publicAsset("https://api.github.com/repos/someone/pocketop/releases/assets/1"), "REST 는 시간당 한도에 든다");
        assertFalse(Release.publicAsset("https://github.com/releases/download/x.apk"));
        assertFalse(Release.publicAsset("https://github.com.example.com/a/b/releases/download/x.apk"));
        assertFalse(Release.publicAsset("http://github.com/a/b/releases/download/x.apk"));
    }
}
