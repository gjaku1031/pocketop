package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** 우분투의 시간대 파일 (#61) */
class GuestTimeZoneTest {
    @TempDir Path root;

    @BeforeEach void rootfs() throws IOException {
        Files.createDirectories(root.resolve("etc"));
        for (String id : new String[]{"Asia/Seoul", "America/New_York"}) {
            Path f = root.resolve("usr/share/zoneinfo/" + id);
            Files.createDirectories(f.getParent());
            Files.write(f, id.getBytes());
        }
    }

    private String name() throws IOException { return new String(Files.readAllBytes(root.resolve("etc/timezone"))); }

    /** 링크를 따라가 읽는다: 폰 쪽에서 보아도 rootfs 안을 가리켜야 한다 */
    private String localtime() throws IOException { return new String(Files.readAllBytes(root.resolve("etc/localtime"))); }

    @Test void 이름과_링크를_맞추고_같으면_쓰지_않는다() throws IOException {
        assertTrue(GuestTimeZone.sync(root.toFile(), "Asia/Seoul"));
        assertEquals("Asia/Seoul\n", name());
        assertEquals("Asia/Seoul", localtime());
        assertFalse(GuestTimeZone.sync(root.toFile(), "Asia/Seoul"));
        assertTrue(GuestTimeZone.sync(root.toFile(), "America/New_York"));
        assertEquals("America/New_York\n", name());
        assertEquals("America/New_York", localtime());
    }

    @Test void 우분투가_만든_절대_링크도_바꾼다() throws IOException {
        Files.createSymbolicLink(root.resolve("etc/localtime"), Path.of("/usr/share/zoneinfo/Etc/UTC"));
        assertTrue(GuestTimeZone.sync(root.toFile(), "Asia/Seoul"));
        assertEquals("Asia/Seoul", localtime());
    }

    @Test void 우분투가_모르는_시간대면_링크는_그대로() throws IOException {
        GuestTimeZone.sync(root.toFile(), "Asia/Seoul");
        assertTrue(GuestTimeZone.sync(root.toFile(), "GMT+03:00"));
        assertEquals("GMT+03:00\n", name());
        assertEquals("Asia/Seoul", localtime());
    }
}
