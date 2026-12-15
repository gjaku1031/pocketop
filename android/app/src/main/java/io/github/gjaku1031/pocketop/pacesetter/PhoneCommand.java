package io.github.gjaku1031.pocketop.pacesetter;

import android.content.Context;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;
import java.util.ArrayList;

/**
 * Pocketop 의 셸 권한으로 폰에서 셸 명령 하나를 끝까지 돌린다 (#312 메모리 몰아주기의 {@code am kill-all}).
 * 길은 {@link PhoneShell} 과 같다 (ADR-0025): 게스트 adb → 이 폰의 무선 디버깅. 막는 까닭({@link PhoneShell#blocked})도 같다.
 * <p>
 * 연결은 다른 일과 하나를 나눠 쓴다 ({@link PhoneLink}, #72). 그래서 메인 프로세스에서만 쓴다. 막히며 돈다: 뒷 스레드에서만 부른다.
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

    private static Result run(Context c, String command, long timeoutMs, boolean cleanUp) {
        Context app = c.getApplicationContext();
        PhoneLinkFeed phone = PhoneLinkFeed.of(app);
        PairingRecord record = new PairingRecord(new PairingPrefs(app.getSharedPreferences(MonitorPacesetter.PREFS, Context.MODE_PRIVATE)));
        String why = cleanUp ? PhoneShell.unable(app, record, phone.adb) : PhoneShell.blocked(app, record, phone.adb);
        if (why != null) return new Result("", why);
        try (PhoneLink.Use use = phone.link.use()) {
            PhoneLink.Reached reached = use.connect(new ArrayList<>());
            if (!reached.ready()) {
                // 모니터가 없으면 기준 화면 일꾼은 스스로 붙지 않는다: 여기서 본 거절을 알려야 다시 페어링하라는 알림이 뜬다 (#72)
                if (reached.rejected()) MonitorPacesetter.of(app).recheckPairing();
                return new Result("", Texts.get(reached.rejected() ? R.string.shell_unpaired
                        : reached.sawPort() ? R.string.shell_port_dropped : R.string.shell_no_port));
            }
            PhoneLink.Run r = use.shell(command, timeoutMs);
            if (r.timedOut()) return new Result(r.out(), Texts.get(R.string.shell_timeout, timeoutMs / 1000));
            return new Result(r.out(), null);
        } catch (IOException e) {
            return new Result("", FailureText.of(MonitorPacesetter.TAG, Texts.get(R.string.shell_no_server), e));
        }
    }
}
