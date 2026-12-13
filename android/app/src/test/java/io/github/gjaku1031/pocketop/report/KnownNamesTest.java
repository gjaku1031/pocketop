package io.github.gjaku1031.pocketop.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

/** 이 폰이 아는 이름 모으기 (#23). 이름은 모두 지어낸 것이다 */
class KnownNamesTest {
    private static Map<String, KnownNames.Source> sources(KnownNames.Source middle) {
        Map<String, KnownNames.Source> s = new LinkedHashMap<>();
        s.put("display", to -> { to.add("FAKE U2799X"); to.add(null); });
        s.put("middle", middle);
        s.put("pc", to -> to.add("fakebox"));
        return s;
    }

    @Test void 자리마다의_이름을_모두_지운다() {
        Redactor r = KnownNames.redactor(sources(to -> to.add("지어낸 이어폰")), 5_000);
        assertTrue(r.complete());
        assertEquals("<가림> <가림> <가림>", r.clean("FAKE U2799X 지어낸 이어폰 fakebox"));
    }

    @Test void 자리_하나가_실패해도_던지지_않고_나머지를_지운다() {
        for (KnownNames.Source bad : List.<KnownNames.Source>of(to -> { throw new SecurityException("지어낸 글"); }, to -> { throw new NoSuchMethodError(); }, to -> { throw new IOException(); })) {
            Redactor r = KnownNames.redactor(sources(bad), 5_000);
            assertFalse(r.complete());
            assertFalse(r.and(List.of("다른 이름")).complete(), "이름을 더해도 다 모은 것이 되지 않는다");
            assertEquals("<가림> <가림>", r.clean("FAKE U2799X fakebox"));
        }
    }

    @Test void 답이_없는_자리를_끝없이_기다리지_않는다() {
        CountDownLatch never = new CountDownLatch(1);
        Redactor r = KnownNames.redactor(sources(to -> never.await()), 100);
        never.countDown();
        assertFalse(r.complete());
        assertEquals("<가림>", r.clean("FAKE U2799X"));
    }

    /** 우분투의 설정 파일은 다른 폴더에 두고 링크로 잇는 사람이 많다. 링크는 우분투의 뿌리에서 본다 */
    @Test void 우분투의_파일은_링크를_따라_읽고_못_읽으면_던진다(@TempDir Path root) throws IOException {
        Path home = Files.createDirectories(root.resolve("srv/fake")), ssh = Files.createDirectories(home.resolve(".ssh")), dots = Files.createDirectories(home.resolve("dots"));
        java.io.File config = ssh.resolve("config").toFile();
        assertEquals(List.of(), AndroidNames.lines(root.toFile(), config), "없는 파일");
        Files.writeString(dots.resolve("ssh"), "Host fakebox\nUser fakeuser\n");
        for (String to : new String[]{"/srv/fake/dots/ssh", "../dots/ssh"}) {
            Files.deleteIfExists(config.toPath());
            Files.createSymbolicLink(config.toPath(), Path.of(to));
            assertEquals(List.of("Host fakebox", "User fakeuser"), AndroidNames.lines(root.toFile(), config), to);
        }
        Files.write(dots.resolve("ssh"), new byte[(1 << 20) + 1]);
        assertThrows(IOException.class, () -> AndroidNames.lines(root.toFile(), config));
    }
}
