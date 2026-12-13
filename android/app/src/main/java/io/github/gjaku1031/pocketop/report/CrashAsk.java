package io.github.gjaku1031.pocketop.report;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/**
 * 쓰던 사람에게 크래시 자동 보고의 동의를 한 번 알린다 (#23): 설치 가이드가 뜨지 않아 물을 자리가 없었다. 알림 목록에만 넣는다.
 * 넣었거나 사람이 골랐다는 표시는 설정이 아니라 파일에 둔다: 백업을 복원하면 설정이 백업의 것으로 바뀌어 또 넣게 된다.
 * 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
final class CrashAsk {
    interface Port {
        /** 사람이 보낼지 말지를 골랐다 */
        boolean answered();
        /** 설치 가이드가 남았다: 거기서 묻는다 */
        boolean guided();
    }

    private final File done;
    private final Notices notices;
    private final Port port;

    CrashAsk(File done, Notices notices, Port port) {
        this.done = done;
        this.notices = notices;
        this.port = port;
    }

    void look() throws IOException {
        if (port.answered()) {
            notices.untell(Notices.Opens.CRASH_REPORTS);
            keep();
        } else if (!done.isFile() && !port.guided()) {
            keep();   // 먼저 적는다: 적지 못하면 앱을 켤 때마다 다시 넣게 된다
            notices.tell(Texts.get(R.string.crash_ask), Notices.Opens.CRASH_REPORTS);
        }
    }

    private void keep() throws IOException {
        if (done.isFile()) return;
        Files.createDirectories(done.getParentFile().toPath());
        Files.write(done.toPath(), new byte[0]);
    }
}
