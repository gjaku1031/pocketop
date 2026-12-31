package io.github.gjaku1031.pocketop.door;

import io.github.gjaku1031.pocketop.BuildConfig;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * 상주 프로세스 찾기와 "하나만 돈다" 규칙. 상주가 받는 것은 클립보드 문 하나뿐이고 "비켜라" 같은 명령은 받지 않는다 (ADR-0030 결정 2·2-1):
 * 새로 뜨는 쪽이 {@code /proc} 에서 상주를 찾아 스스로 비키거나 옛것을 내린다.
 * <p>
 * <b>상주로 세는 것</b>은 셸 uid({@value #SHELL_UID})가 {@code app_process} 로 띄운 프로세스뿐이다 ({@link #parse}).
 * 셸은 모든 프로세스의 명령 줄을 읽을 수 있어서(readproc), 명령 줄만 보면 폰의 다른 앱이 같은 명령 줄의 프로세스를 띄워
 * 진짜 상주를 물러나게 할 수 있다. uid 는 커널이 적는 {@code /proc/<pid>/status} 에서 읽는다 — 앱이 꾸밀 수 없다.
 * run·stop·status 가 모두 이 목록({@link #running})을 쓴다.
 * <ul>
 * <li>인자(목표·폴링·APK 경로)가 같은 상주가 먼저 떠 있으면 새것이 물러난다 — Pocketop 이 "떠 있게 해 달라"를 되풀이해도 하나다.</li>
 * <li>인자가 다르면(목표를 바꿨거나 APK 가 새로 깔렸다) 나중에 뜬 쪽이 먼저 뜬 쪽을 내린다.</li>
 * </ul>
 * 먼저·나중은 {@code /proc/<pid>/stat} 의 시작 시각으로 본다 (pid 는 돌아서 다시 쓰인다).
 * <p>
 * 상주는 셋이다: 연결 순간 경주({@code connectrace.ConnectRaceMain}), 입력({@code shellinput.ShellInputMain}, ADR-0037), 일꾼({@code shellworker.ShellWorkerMain}, ADR-0073).
 * 종류마다 따로 하나씩 돈다: 찾을 때 진입 클래스 이름을 준다.
 * <p>
 * 지금 판과 avf 판은 진입 클래스의 이름이 같다. 한 폰에 둘이 깔려 있으면 명령 줄에 적힌 앱 ID 로 제 앱의 상주만 센다 ({@link #ours}): 서로 내리지 않는다.
 */
public final class Residents {
    private Residents() { }

    /** 셸 uid (AID_SHELL): 상주는 Pocketop 의 셸 권한(adb)으로만 뜬다 */
    static final int SHELL_UID = 2000;

    /** 지금 판의 앱 ID 이고 다른 판의 앱 ID 의 앞부분: 코드의 패키지와 같다 (build.gradle 의 namespace) */
    private static final String FIRST_ID = BuildConfig.class.getPackage().getName();

    /** 상주 하나: args = 명령 줄에서 상주의 main 클래스 이름 뒤 ("run", 목표, 폴링, APK) */
    public record Proc(int pid, long startTicks, List<String> args) {
        boolean olderThan(Proc o) { return startTicks < o.startTicks || (startTicks == o.startTicks && pid < o.pid); }
    }

    /** 새로 뜬 내가 할 일: quit 이면 물러난다 (twin = 남는 상주의 pid), 아니면 kill 을 내리고 돈다 */
    public record Plan(boolean quit, int twin, List<Integer> kill) { }

    /**
     * 새로 뜬 상주가 물러날지, 누구를 내릴지 정한다 (상주의 {@code run} 이 시작할 때, 셸 uid 프로세스).
     *
     * @param self   나 ({@link #read} 로 읽은 것)
     * @param others 나를 뺀 지금 도는 상주들 ({@link #running})
     * @return 물러나면 {@code quit} 과 남는 쪽 pid, 아니면 내릴 pid 목록
     */
    public static Plan plan(Proc self, List<Proc> others) {
        List<Integer> kill = new ArrayList<>();
        Proc twin = null;
        for (Proc o : others) {
            boolean same = o.args().equals(self.args());
            // 나보다 나중에 뜬 다른 인자의 상주가 나를 갈아 치운다
            if (!same && self.olderThan(o)) return new Plan(true, o.pid(), List.of());
            if (!same) kill.add(o.pid());
            else if (o.olderThan(self) && (twin == null || o.olderThan(twin))) twin = o;
            // 인자가 같고 나보다 나중에 뜬 것은 스스로 물러난다
        }
        return twin != null ? new Plan(true, twin.pid(), kill) : new Plan(false, 0, kill);
    }

    /**
     * 제 앱이 띄운 상주인가. 다른 판의 앱 ID 가 인자에 있으면 남의 것이다. 앱 ID 를 적지 않던 옛 판의 상주는 제 것으로 센다: 덮어 깐 뒤에 내려야 한다.
     *
     * @param args 상주의 인자
     * @param own  제 앱 ID
     * @return 제 것이다
     */
    static boolean ours(List<String> args, String own) {
        for (String a : args) if ((a.equals(FIRST_ID) || a.startsWith(FIRST_ID + ".")) && !a.equals(own)) return false;
        return true;
    }

    /** 명령 줄(NUL 로 나뉜 인자)에서 mainClass 뒤의 인자들. 그 클래스가 없으면 null */
    static List<String> argsAfter(byte[] cmdline, String mainClass) {
        String[] parts = new String(cmdline, StandardCharsets.UTF_8).split("\0");
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].equals(mainClass)) return List.of(parts).subList(i + 1, parts.length);
        }
        return null;
    }

    /** {@code /proc/<pid>/stat} 의 22번째 칸 (부팅 뒤 시작 시각, 틱). 이름 칸에 공백·괄호가 들 수 있어 마지막 ')' 뒤부터 센다. 못 읽으면 -1 */
    static long startTicks(String stat) {
        int close = stat.lastIndexOf(')');
        if (close < 0) return -1;
        String[] f = stat.substring(close + 1).trim().split("\\s+");
        // ')' 뒤 첫 칸이 3번째(state) → 22번째는 [19]
        if (f.length < 20) return -1;
        try { return Long.parseLong(f[19]); } catch (NumberFormatException e) { return -1; }
    }

    /** {@code /proc/<pid>/status} 의 Uid 줄에서 실제·유효 uid 가 둘 다 uid 인가 (줄이 없거나 모양이 다르면 아니다) */
    static boolean ownedBy(String status, int uid) {
        for (String line : status.split("\n")) {
            if (!line.startsWith("Uid:")) continue;
            String[] f = line.substring(4).trim().split("\\s+");
            String want = Integer.toString(uid);
            return f.length >= 2 && f[0].equals(want) && f[1].equals(want);
        }
        return false;
    }

    /** 명령 줄의 첫 인자가 app_process 인가 (경로가 붙었거나 {@code app_process64}·{@code 32} 여도 된다) */
    static boolean isAppProcess(byte[] cmdline) {
        int end = 0;
        while (end < cmdline.length && cmdline[end] != 0) end++;
        String argv0 = new String(cmdline, 0, end, StandardCharsets.UTF_8);
        String name = argv0.substring(argv0.lastIndexOf('/') + 1);
        return name.equals("app_process") || name.equals("app_process64") || name.equals("app_process32");
    }

    /**
     * {@code /proc/<pid>} 에서 읽은 것으로 판정한다: 셸 uid 가 app_process 로 띄웠고 명령 줄에 mainClass 가 있으면
     * 그 정보, 아니면 null.
     */
    static Proc parse(int pid, byte[] cmdline, String status, String stat, String mainClass) {
        if (!ownedBy(status, SHELL_UID) || !isAppProcess(cmdline)) return null;
        List<String> args = argsAfter(cmdline, mainClass);
        return args == null ? null : new Proc(pid, startTicks(stat), args);
    }

    /**
     * 지금 도는 mainClass 의 상주들 (첫 인자가 runVerb 인 것만, self 와 다른 판의 앱이 띄운 것은 뺀다). 셸 uid 가 app_process 로 띄운 것만 센다 ({@link #parse}).
     * {@code /proc} 을 모두 훑으므로 메인 스레드에서 부르지 않는다.
     *
     * @param self      뺄 pid (보통 제 pid)
     * @param mainClass 상주의 main 클래스 이름 (명령 줄에서 찾는다)
     * @param runVerb   상주로 도는 것의 첫 인자 ({@code run}). stop·status 로 뜬 것은 뺀다
     * @return 찾은 상주들, 없으면 빈 목록
     */
    public static List<Proc> running(int self, String mainClass, String runVerb) {
        List<Proc> out = new ArrayList<>();
        String[] names = new File("/proc").list();
        if (names == null) return out;
        for (String name : names) {
            int pid;
            try { pid = Integer.parseInt(name); } catch (NumberFormatException e) { continue; }
            if (pid == self) continue;
            Proc p = read(pid, mainClass);
            if (p != null && !p.args().isEmpty() && p.args().get(0).equals(runVerb) && ours(p.args(), BuildConfig.APPLICATION_ID)) out.add(p);
        }
        return out;
    }

    /**
     * 한 프로세스를 읽어 셸이 mainClass 로 띄운 것(상주·stop·status)인지 본다.
     *
     * @param pid       볼 프로세스
     * @param mainClass 상주의 main 클래스 이름
     * @return 그 프로세스의 정보, 아니거나 그새 끝나 못 읽으면 null
     */
    public static Proc read(int pid, String mainClass) {
        try {
            String dir = "/proc/" + pid + "/";
            byte[] cmdline = Files.readAllBytes(new File(dir + "cmdline").toPath());
            // 싼 것부터: 거의 모든 프로세스가 여기서 빠진다
            if (argsAfter(cmdline, mainClass) == null) return null;
            String status = new String(Files.readAllBytes(new File(dir + "status").toPath()), StandardCharsets.UTF_8);
            String stat = new String(Files.readAllBytes(new File(dir + "stat").toPath()), StandardCharsets.UTF_8);
            return parse(pid, cmdline, status, stat, mainClass);
        } catch (IOException | RuntimeException e) {
            return null;   // 그새 끝났거나 읽지 못하는 프로세스
        }
    }
}
