package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** 게스트 /etc/hosts 에 자기 이름 줄 채우기 */
class GuestHostsTest {
    /** 줄마다 끝에 줄바꿈 */
    private static String lines(String... l) { return String.join("\n", l) + "\n"; }

    @Test void 빈_파일은_localhost_와_제_이름으로_채운다() {
        assertEquals(lines("127.0.0.1\tlocalhost", "::1\tlocalhost ip6-localhost ip6-loopback", "127.0.1.1\tpocketop"), GuestHosts.fill("", "pocketop"));
    }

    @Test void 사람이_적은_줄은_그대로_두고_없는_것만_덧붙인다() {
        String mine = String.join("\n", "127.0.0.1 localhost", "192.0.2.7 nas.example.com nas");
        assertEquals(lines("127.0.0.1 localhost", "192.0.2.7 nas.example.com nas", "127.0.1.1\tpocketop"), GuestHosts.fill(mine, "pocketop"));
    }

    @Test void 다_있으면_고치지_않는다() {
        assertNull(GuestHosts.fill(lines("127.0.0.1 localhost", "127.0.1.1 Pocketop"), "pocketop"));
    }

    @Test void 주석_속의_이름은_세지_않는다() {
        assertEquals(lines("# 127.0.1.1 pocketop", "127.0.0.1 localhost", "127.0.1.1\tpocketop"),
                GuestHosts.fill(lines("# 127.0.1.1 pocketop", "127.0.0.1 localhost"), "pocketop"));
    }
}
