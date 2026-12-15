package io.github.gjaku1031.pocketop.guest;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

/**
 * 우분투의 시간대 파일을 폰의 시간대로 맞춘다 (#61): {@code /etc/timezone} 의 이름과 {@code /etc/localtime} 링크.
 * 켜 둔 셸은 명령마다 앞의 파일을 다시 읽는다 (guest/assets/linux/pocketop-timezone). 안드로이드 API 를 쓰지 않는다 (GuestTimeZoneTest).
 */
final class GuestTimeZone {
    private GuestTimeZone() { }

    /** id = 폰의 시간대 이름 (예: America/New_York). 바꾼 것이 있으면 true */
    static boolean sync(File root, String id) throws IOException {
        Path etc = new File(root, "etc").toPath();
        boolean changed = false;
        byte[] want = (id + "\n").getBytes(StandardCharsets.UTF_8);
        Path name = etc.resolve("timezone");
        if (!Files.isRegularFile(name) || !java.util.Arrays.equals(Files.readAllBytes(name), want)) {
            Path tmp = etc.resolve(".timezone.pocketop-new");
            Files.write(tmp, want);
            Files.move(tmp, name, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            changed = true;
        }
        // tzdata 가 아직 없거나(1단계 앞부분) 우분투가 모르는 이름이면 끊긴 링크를 만들지 않는다
        if (!new File(root, "usr/share/zoneinfo/" + id).isFile()) return changed;
        Path link = etc.resolve("localtime"), target = Paths.get("../usr/share/zoneinfo/" + id);
        if (!Files.isSymbolicLink(link) || !Files.readSymbolicLink(link).equals(target)) {
            Path tmp = etc.resolve(".localtime.pocketop-new");
            Files.deleteIfExists(tmp);
            Files.createSymbolicLink(tmp, target);
            Files.move(tmp, link, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            changed = true;
        }
        return changed;
    }
}
