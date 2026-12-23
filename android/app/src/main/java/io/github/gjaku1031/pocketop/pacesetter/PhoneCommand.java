package io.github.gjaku1031.pocketop.pacesetter;

import android.content.Context;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;
import java.util.ArrayList;

/**
 * Pocketop 의 셸 권한으로 폰에서 셸 명령 하나를 끝까지 돌린다 (예: 메모리 몰아주기의 {@code am kill-all}).
 * 길은 {@link PhoneShell} 과 같다 (ADR-0025): 게스트 adb → 이 폰의 무선 디버깅. 막는 까닭({@link PhoneShell#blocked})도 같다.
 * <p>
 * 연결은 다른 일과 하나를 나눠 쓴다 ({@link PhoneLink}). 그래서 메인 프로세스에서만 쓴다. 막히며 돈다: 뒷 스레드에서만 부른다.
 */
public final class PhoneCommand {
    /**
     * 결과: 셸 출력, 또는 돌리지 못한 까닭 한 줄.
     *
     * @param out 셸 출력 (돌리지 못했으면 빈 글)
     * @param why 돌리지 못한 까닭 (사용자 글). 돌았으면 null
     */
    public record Result(String out, String why) {
        /**
         * 명령이 돌았는지.
         *
         * @return why 가 null 이면 true
         */
        public boolean ran() { return why == null; }

        /**
         * 출력의 끝쪽만 (상태 줄이 없을 때 까닭을 보이려고).
         *
         * @param n 줄 수
         * @return 빈 줄이 아닌 마지막 n 줄을 한 줄로 이은 것
         */
        public String tail(int n) { return AdbCommands.tail(out, n); }
    }

    private PhoneCommand() { }

    /**
     * 명령 하나를 돌리고 끝날 때까지 기다린다 (뒷 스레드에서). 막혀 있으면(우분투·페어링·쓰기 꺼짐 등) 붙지 않는다.
     *
     * @param c         아무 Context
     * @param command   폰 셸 명령 한 줄
     * @param timeoutMs 기다리는 상한 (ms)
     * @return 출력이나 돌리지 못한 까닭
     */
    public static Result run(Context c, String command, long timeoutMs) { return run(c, command, timeoutMs, false, null); }

    /**
     * {@link #run(Context, String, long)} 인데, 붙은 뒤 명령을 보내기 바로 전에 한 번 더 묻는다 (붙기는 몇 초 걸린다: 그사이 바뀐 것을 본다).
     *
     * @param c         아무 Context
     * @param command   폰 셸 명령 한 줄
     * @param timeoutMs 기다리는 상한 (ms)
     * @param lastCheck 보내기 바로 전의 확인: 보내지 않을 까닭(사용자 글)이나 null
     * @return 출력이나 돌리지 못한 까닭 (lastCheck 가 막았으면 그 글)
     */
    public static Result run(Context c, String command, long timeoutMs, java.util.function.Supplier<String> lastCheck) {
        return run(c, command, timeoutMs, false, lastCheck);
    }

    /**
     * 설정 '무선 디버깅 쓰기' 를 끄면서 셸에 남긴 것을 치운다. 이것만 꺼진 뒤에도 한 번 붙는다.
     *
     * @param c         아무 Context
     * @param command   치우는 폰 셸 명령 한 줄
     * @param timeoutMs 기다리는 상한 (ms)
     * @return 출력이나 돌리지 못한 까닭
     */
    public static Result cleanUp(Context c, String command, long timeoutMs) { return run(c, command, timeoutMs, true, null); }

    private static Result run(Context c, String command, long timeoutMs, boolean cleanUp, java.util.function.Supplier<String> lastCheck) {
        Context app = c.getApplicationContext();
        PhoneLinkFeed phone = PhoneLinkFeed.of(app);
        PairingRecord record = new PairingRecord(new PairingPrefs(app.getSharedPreferences(MonitorPacesetter.PREFS, Context.MODE_PRIVATE)));
        String why = cleanUp ? PhoneShell.unable(app, record, phone.adb) : PhoneShell.blocked(app, record, phone.adb);
        if (why != null) return new Result("", why);
        try (PhoneLink.Use use = phone.link.use()) {
            PhoneLink.Reached reached = use.connect(new ArrayList<>());
            if (!reached.ready()) {
                // 모니터가 없으면 기준 화면 일꾼은 스스로 붙지 않는다: 여기서 본 거절을 알려야 다시 페어링하라는 알림이 뜬다
                if (reached.rejected()) MonitorPacesetter.of(app).recheckPairing();
                return new Result("", reached.rejected() ? Texts.get(R.string.shell_unpaired) : PhoneShell.unreached(app, reached));
            }
            String stop = lastCheck == null ? null : lastCheck.get();
            if (stop != null) return new Result("", stop);
            PhoneLink.Run r = use.shell(command, timeoutMs);
            if (r.timedOut()) return new Result(r.out(), Texts.get(R.string.shell_timeout, timeoutMs / 1000));
            return new Result(r.out(), null);
        } catch (IOException e) {
            return new Result("", FailureText.of(MonitorPacesetter.TAG, Texts.get(R.string.shell_no_server), e));
        }
    }
}
