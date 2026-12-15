package io.github.gjaku1031.pocketop.connect;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

/** 게스트 ~/.ssh/config 에서 연결 목록의 머신 이름 고르기 (#349): pocketop-herdr-aliases 와 같은 규칙 */
class SshHostsTest {
    @Test void 한_줄의_여러_이름은_각각_나온_차례대로() {
        assertEquals(Arrays.asList("dev", "devbox", "mac"), SshHosts.parse("Host dev devbox\n  HostName 192.0.2.4\nHost mac\n"));
    }

    @Test void 와일드카드와_부정_패턴은_뺀다() {
        assertEquals(Arrays.asList("dev", "pi"), SshHosts.parse("Host *\n  ServerAliveInterval 30\nHost dev *.lan !bad gpu?\nHost pi\n"));
    }

    @Test void 주석과_Include_Match_는_무시() {
        String c = "# Host commented\nInclude ~/.ssh/config.d/*\nHost dev # 클라우드\nMatch host foo\n  User x\n";
        assertEquals(Collections.singletonList("dev"), SshHosts.parse(c));
    }

    @Test void 키워드는_대소문자_무관이고_등호_꼴도_읽는다() {
        assertEquals(Arrays.asList("a", "b", "c", "d"), SshHosts.parse("HOST a\nhost=b\n\tHost = c\r\nHost\td\n"));
    }

    @Test void HostName_같은_다른_키워드는_머신이_아니다() {
        assertEquals(Collections.singletonList("dev"), SshHosts.parse("Host dev\n  HostName example.com\n  Hostkeyalias foo\n"));
    }

    @Test void 셸에_그대로_못_치는_이름과_겹친_이름은_뺀다() {
        assertEquals(Collections.singletonList("ok_1.x"), SshHosts.parse("Host \"quoted name\" -x a;b ok_1.x\nHost ok_1.x\n"));
    }

    @Test void 빈_설정() {
        assertEquals(Collections.emptyList(), SshHosts.parse(""));
        assertEquals(Collections.emptyList(), SshHosts.parse(null));
        assertEquals(Collections.emptyList(), SshHosts.parse("Host\nHost =\n"));
    }

    /** 연결 창의 주소 (#372): ssh -G 가 푼 설정에서 hostname 줄 */
    @Test void ssh_G_의_hostname() {
        assertEquals("dev.example.com", SshHosts.resolvedHost("user ubuntu\nhostname dev.example.com\nport 22\n"));
        assertEquals("192.0.2.7", SshHosts.resolvedHost("hostname 192.0.2.7"));
        assertEquals(null, SshHosts.resolvedHost("user ubuntu\nport 22\n"));
        assertEquals(null, SshHosts.resolvedHost(null));
    }
}
