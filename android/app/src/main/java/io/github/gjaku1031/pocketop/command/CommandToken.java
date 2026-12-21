package io.github.gjaku1031.pocketop.command;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * 명령 소켓의 첫 줄 {@code pocketop 1 <토큰>}. 소켓 폴더가 앱 전용(0700)이라 붙는 것은 같은 uid(앱과 게스트 프로그램)뿐이지만,
 * 소켓이 ssh 로 다른 컴퓨터에 넘어가는 때(원격 통로)를 위해 앱이 뜰 때마다 새 토큰을 짓고 소켓 옆의 0600 파일로 준다.
 * 안드로이드 API 를 쓰지 않는다 (CommandTokenTest).
 */
final class CommandToken {
    /** 첫 줄의 앞 (판 1) */
    static final String HELLO = "pocketop 1 ";
    /** 받았다는 답 */
    static final String OK = "ok";

    private final String token;

    CommandToken() {
        byte[] b = new byte[32];
        new SecureRandom().nextBytes(b);
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x & 0xff));
        token = s.toString();
    }

    /**
     * 앱의 uid 만 읽는 파일로 쓴다. 소켓을 열기 전에 부른다: 붙은 쪽은 늘 이 프로세스의 토큰을 읽는다.
     * @param file 토큰 파일 (게스트의 {@code /run/pocketop/pocketop.token})
     * @throws IOException 쓰지 못함
     */
    void write(File file) throws IOException {
        Path tmp = new File(file.getPath() + ".new").toPath();
        Files.deleteIfExists(tmp);
        Files.createFile(tmp, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.write(tmp, (token + "\n").getBytes(StandardCharsets.US_ASCII));
        Files.move(tmp, file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /**
     * @param first 붙은 쪽이 보낸 첫 줄 (끝 줄바꿈 없음). null 이면 아무것도 안 보냄
     * @return 토큰이 맞으면 true. 걸린 시간으로 토큰을 알아내지 못하게 견준다
     */
    boolean check(String first) {
        byte[] want = (HELLO + token).getBytes(StandardCharsets.UTF_8);
        return first != null && MessageDigest.isEqual(want, first.getBytes(StandardCharsets.UTF_8));
    }
}
