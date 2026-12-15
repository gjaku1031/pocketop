package io.github.gjaku1031.pocketop;

import android.util.Log;

import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.ui.DesktopBar;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 데스크탑 메뉴 막대(#418)의 값을 게스트 {@code /run/pocketop/}{@value DesktopBar#FILE} 에 쓴다 (글은 {@link DesktopBar}).
 * 상단 바 값이 바뀔 때마다(사용량 30초, 붙은 머신 10초, 머신 목록 45초, 창이 열린 동안 2초) {@link DesktopBarFeed#changed} 가 부른다.
 * 값({@link DesktopBar#body}, 쓴 때 {@code "at"} 를 뺀 글)이 같으면 다시 쓰지 않는다 (#421 B11). 다만 {@value #ALIVE_MS}ms 마다는 쓴다: 위젯은 오래된 값을
 * Pocketop 이 꺼진 것으로 보고 흐리게 그린다. 위젯이 반쯤 쓴 파일을 읽지 않게 옆 이름에 쓰고 바꿔 단다.
 * 파일 쓰기는 뒷 스레드 하나에서 (메인 스레드를 막지 않는다).
 */
final class DesktopBarFile {
    private static final String TAG = "PocketopDesktopBar";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pocketop-desktop-bar");
        t.setDaemon(true);
        return t;
    });
    /** 값이 같아도 이만큼 지나면 다시 쓴다 (위젯의 오래됨 문턱 100초보다 짧게) */
    static final long ALIVE_MS = 30_000;
    /** 마지막으로 쓴 글과 그 때 (메인 스레드). 디버그 gui desktop-bar 가 읽는다 */
    private String last = "", lastKey = "";
    private long lastAt;
    /** 같은 실패를 10초마다 되풀이해 로그에 남기지 않게 (뒷 스레드에서만 만진다) */
    private boolean warned;

    /** 메인 스레드에서: 값(body)에 쓴 때(wallMs)를 넣어 뒤에서 쓴다. 게스트가 아직 없으면(앱이 막 켜짐) 버린다 */
    void write(String body, long wallMs) {
        if (LinuxRuntime.context() == null) return;
        String key = body;
        long now = android.os.SystemClock.elapsedRealtime();
        if (key.equals(lastKey) && now - lastAt < ALIVE_MS) return;
        String json = DesktopBar.stamp(body, wallMs);
        last = json;
        lastKey = key;
        lastAt = now;
        IO.execute(() -> {
            File f = LinuxRuntime.guestRun(DesktopBar.FILE), tmp = new File(f.getPath() + ".new");
            File dir = f.getParentFile();
            if (dir == null || !dir.isDirectory()) return;   // 게스트를 아직 한 번도 띄우지 않았다 (LinuxRuntime 이 만든다)
            try {
                // 옆 이름은 새로 만든다: 남아 있던 것(심링크 포함)은 링크째 지우고, CREATE_NEW 는 그 자리에 무엇이 있으면 따라가지 않고 실패한다
                Files.deleteIfExists(tmp.toPath());
                Files.write(tmp.toPath(), json.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                if (!tmp.renameTo(f)) throw new IOException("이름 바꾸기 실패");
                warned = false;
            } catch (IOException e) {
                if (!warned) Log.w(TAG, "데스크탑 막대 값을 쓰지 못함", e);
                warned = true;
            }
        });
    }

    /** 마지막으로 쓴 글 (아직 없으면 "") */
    String last() { return last; }

    /** 마지막으로 쓴 때 (elapsedRealtime ms, 아직이면 0) */
    long lastAt() { return lastAt; }
}
