package io.github.gjaku1031.pocketop.pacesetter;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.nsd.NsdManager;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Deck 의 셸 권한으로 폰에서 셸 명령 하나를 끝까지 돌린다 (#312 메모리 몰아주기의 {@code am kill-all}).
 * 길은 {@link PhoneShell} 과 같다 (ADR-0025): 게스트 adb → 이 폰의 무선 디버깅. 막는 까닭({@link PhoneShell#blocked})도 같다.
 * <p>
 * adb 서버는 제 것을 띄우고 끝나면 내린다 (소켓 {@code command.sock}): 폰 셸·걸기의 서버와 섞이면 한쪽이 내릴 때 다른 쪽이 끊긴다.
 * 페어링 키·마지막 포트는 같이 쓴다. 막히며 돈다: 뒷 스레드에서만 부른다. 한 번에 하나 (소켓 파일이 하나).
 */
public final class PhoneCommand {
    /** 결과: 셸 출력, 또는 돌리지 못한 까닭 한 줄 (why 가 null 이면 돌았다) */
    public record Result(String out, String why) {
        public boolean ran() { return why == null; }
    }

    private PhoneCommand() { }

    public static Result run(Context c, String command, long timeoutMs) { return run(c, command, timeoutMs, false); }

    /** 설정 '무선 디버깅 쓰기' 를 끄면서 셸에 남긴 것을 치운다 (#18). 이것만 꺼진 뒤에도 한 번 붙는다 */
    public static Result cleanUp(Context c, String command, long timeoutMs) { return run(c, command, timeoutMs, true); }

    private static synchronized Result run(Context c, String command, long timeoutMs, boolean cleanUp) {
        Context app = c.getApplicationContext();
        SharedPreferences prefs = app.getSharedPreferences(MonitorPacesetter.PREFS, Context.MODE_PRIVATE);
        GuestAdb adb = new GuestAdb(new File(app.getFilesDir(), "pacesetter-adb"), "command.sock");
        PairingRecord record = new PairingRecord(new PairingPrefs(prefs));
        String why = cleanUp ? PhoneShell.unable(app, record, adb) : PhoneShell.blocked(app, record, adb);
        if (why != null) return new Result("", why);
        PacesetterFlow flow = new PacesetterFlow(adb.commands(), adb, new AdbPorts(app.getSystemService(NsdManager.class), prefs));
        try {
            adb.startServer();
        } catch (IOException e) {
            return new Result("", FailureText.of(MonitorPacesetter.TAG, Texts.get(R.string.shell_no_server), e));
        }
        try {
            List<String> trace = new ArrayList<>();
            Integer port = flow.connect(trace);
            // 거절을 봐도 기준 화면 일꾼(MonitorPacesetter.recheckPairing)에 알리지 않는다: 부르는 쪽(연결 순간 경주·메모리 몰아주기)이
            // 메인 프로세스가 아닐 수 있어 MonitorPacesetter.of 가 그 프로세스의 빈 객체다 (#342). 폰 셸·걸기·풀기가 같은 거절을 보고 가른다
            if (port == null) return new Result("", Texts.get(flow.sawNotPaired() ? R.string.shell_unpaired
                    : flow.sawPort() ? R.string.shell_port_dropped : R.string.shell_no_port));
            PacesetterFlow.Run r = adb.run(adb.commands().shell(port, command), timeoutMs);
            if (r.timedOut()) return new Result(r.out(), Texts.get(R.string.shell_timeout, timeoutMs / 1000));
            return new Result(r.out(), null);
        } finally {
            adb.stopServer();
        }
    }
}
