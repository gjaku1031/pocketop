package io.github.gjaku1031.pocketop.connectrace;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 상주의 마지막 경주 결과 한 줄 ({@link ConnectRaceMain#STATUS_FILE}). 상주(셸 uid)가 쓰고, 앱이 꽂은 뒤 읽어 앱 로그에 옮긴다.
 * 상주의 logcat 줄은 셸 uid 라 앱 로그({@code pocketop log read app})에 나오지 않는다: 졌는지·느린 폴링이었는지를 앱 로그에서 보려면 이 길뿐이다.
 * 글에는 모드 번호·해상도·주사율·폴링 간격만 든다 (개인 값 없음). 그래서 모두 읽게(0644) 둔다: 앱 uid 가 셸 폴더의 파일을 읽는다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
@NotShown("셸 프로세스의 로그와 디버그 인텐트의 답")
final class RaceRecord {
    private RaceRecord() { }

    /**
     * 한 줄을 시각과 함께 갈아 쓴다. 옆 파일에 쓰고 이름을 바꿔 읽는 쪽이 반쪽을 읽지 않게, 앱이 읽게 rw-r--r-- 로.
     *
     * @param file 쓸 파일
     * @param line 결과 한 줄
     * @param now  적을 시각
     * @throws IOException 쓰지 못했다
     */
    static void write(File file, String line, Date now) throws IOException {
        String text = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.ROOT).format(now) + " " + line + "\n";
        File tmp = new File(file.getPath() + ".tmp");
        Files.write(tmp.toPath(), text.getBytes(StandardCharsets.UTF_8));
        try {
            Files.setPosixFilePermissions(tmp.toPath(), PosixFilePermissions.fromString("rw-r--r--"));
        } catch (UnsupportedOperationException e) {
            // POSIX 권한이 없는 파일 시스템: 그대로 둔다 (앱이 못 읽을 뿐 status 는 된다)
        }
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * 마지막 한 줄을 읽는다.
     *
     * @param file 읽을 파일
     * @return 줄 (앞뒤 빈칸 뺌), 없거나 읽지 못하면(앞 판 상주가 앱이 못 읽게 썼다) null
     */
    static String read(File file) {
        try {
            String s = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).trim();
            return s.isEmpty() ? null : s;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
