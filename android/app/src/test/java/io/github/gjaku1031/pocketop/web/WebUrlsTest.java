package io.github.gjaku1031.pocketop.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 게스트 Chrome 에 넘길 수 있는 주소 (#137, #355). 게스트 프로그램·터미널 글은 남도 만들 수 있다 */
class WebUrlsTest {
    @Test
    void 웹_주소만_넘긴다() {
        assertTrue(WebUrls.allowed("http://127.0.0.1:8000/"));
        assertTrue(WebUrls.allowed("https://example.com/a?b=c"));
        assertTrue(WebUrls.allowed("HTTP://devbox:8123/"), "스킴은 대소문자를 가리지 않는다");
    }

    @Test
    void 게스트_파일이나_Chrome_내부를_여는_주소는_거절한다() {
        assertFalse(WebUrls.allowed("file:///home/ubuntu/.ssh/id_ed25519"));
        assertFalse(WebUrls.allowed("file:///android_asset/x"));
        assertFalse(WebUrls.allowed("content://com.android.contacts/contacts"));
        assertFalse(WebUrls.allowed("javascript:alert(1)"));
        assertFalse(WebUrls.allowed("about:blank"));
        assertFalse(WebUrls.allowed("chrome://crash"));
        assertFalse(WebUrls.allowed("--remote-debugging-port=9222"), "Chrome 플래그로 읽힐 글");
        assertFalse(WebUrls.allowed(""));
        assertFalse(WebUrls.allowed(null));
    }

    @Test
    void 로그에는_사용자_정보와_query_fragment_를_지운다() {
        assertEquals("http://devbox:3000/app?…", WebUrls.forLog("http://devbox:3000/app?token=abc#x"));
        assertEquals("https://example.com/a", WebUrls.forLog("https://user:pw@example.com/a"));
        assertEquals("https://example.com?…", WebUrls.forLog("https://u@example.com#frag"));
        assertEquals("https://example.com/", WebUrls.forLog("https://example.com/"));
        assertEquals("null", WebUrls.forLog(null));
    }

    @Test
    void 짧은_이름은_호스트와_포트() {
        assertEquals("devbox:8123", WebUrls.host("http://devbox:8123/a/b?c#d"));
        assertEquals("example.com", WebUrls.host("https://user:pw@example.com/"), "사용자 정보는 보이지 않는다");
        assertEquals("", WebUrls.host(null));
    }
}
