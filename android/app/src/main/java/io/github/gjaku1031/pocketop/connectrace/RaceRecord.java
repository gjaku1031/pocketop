package io.github.gjaku1031.pocketop.connectrace;

import io.github.gjaku1031.pocketop.door.ShellFile;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.File;
import java.io.IOException;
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
     * 한 줄을 시각과 함께 갈아 쓴다. 앱도 읽는다.
     *
     * @param file 쓸 파일
     * @param line 결과 한 줄
     * @param now  적을 시각
     * @throws IOException 쓰지 못했다
     */
    static void write(File file, String line, Date now) throws IOException {
        String text = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.ROOT).format(now) + " " + line + "\n";
        ShellFile.write(file, text, ShellFile.ALL_READ);
    }

    /**
     * 마지막 한 줄을 읽는다.
     *
     * @param file 읽을 파일
     * @return 줄 (앞뒤 빈칸 뺌), 없거나 읽지 못하면(앞 판 상주가 앱이 못 읽게 썼다) null
     */
    static String read(File file) {
        String s = ShellFile.read(file);
        return s == null || s.isEmpty() ? null : s;
    }
}
