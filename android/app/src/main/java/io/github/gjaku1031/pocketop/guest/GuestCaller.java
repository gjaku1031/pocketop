package io.github.gjaku1031.pocketop.guest;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 소켓에 붙은 게스트 프로그램을 어느 확장이 띄웠는지 (ADR-0048). 스스로 밝힌 이름 대신, 커널이 알려 준 pid 에서 부모를 따라 올라가며
 * 프로세스가 시작할 때의 환경({@code /proc/<pid>/environ})에 있는 {@value #VARIABLE} 를 읽는다. 환경은 확장을 띄우는 쪽(엔진, 내놓은 명령)이 준다.
 * <p>
 * 모르고 부르는 확장을 가려낼 뿐 경계가 아니다: 환경에서 이 이름을 지우고 exec 하면 같은 pid 에서도 사라지고, 사람의 셸이나 앱이 바로 띄운 것이면 조상에도 없다.
 * 제 환경을 못 읽게 할 수도 있고(dumpable 끄기), 같은 uid 라 남의 프로세스 안에서 돌 수도 있다. 부모에게서 떨어져 나가기만 한 것은 환경이 남아 가려낸다.
 * 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
public final class GuestCaller {
    static final String VARIABLE = "POCKETOP_EXT_ID";
    /** 확장의 명령을 부른 확장들. 명령은 {@value #VARIABLE} 를 제 것으로 바꾸므로, 부른 쪽은 여기 남는다 (ext_engine.py 의 offer_commands) */
    static final String BY = "POCKETOP_EXT_BY";
    /** 부모를 따라가는 한도. 앱에서 게스트 셸까지 스무 걸음이 안 된다. 따라가는 사이 pid 가 다시 쓰여 고리가 되어도 끝나게 */
    private static final int DEPTH = 128;

    private GuestCaller() { }

    /**
     * 붙은 프로그램을 띄운 확장들.
     *
     * @param extensions 가까운 조상(자신 포함)부터, 겹치는 것은 하나로. 확장이 띄운 것이 아니면 비어 있다
     * @param terminal   사람이 그 안에서 띄웠다고 볼 터미널. 아니면 null
     * @param whole      앱이나 init 까지 조상을 모두 읽었다. 아니면 바깥에 다른 확장이 있을 수 있다
     */
    public record Callers(List<String> extensions, Terminal terminal, boolean whole) { }

    /**
     * 확장의 프로그램이 연 터미널(pty)이고, 그 안에서 붙은 프로그램까지는 다른 확장이 없다. 확장의 서비스·위젯·타일의 명령에는 터미널이 없고,
     * 폰 터미널은 앱이 연 것이라 여기 들지 않는다.
     *
     * @param openedBy 이 확장에게 터미널을 열게 한 다른 확장들 (런처의 단축키)
     */
    public record Terminal(String extension, List<String> openedBy) { }

    /** {@link #callers} 의 확장들만 */
    public static List<String> extensions(File proc, int pid, int self) throws IOException { return callers(proc, pid, self).extensions; }

    /**
     * @param self 앱의 pid: 여기서 멈춘다
     * @throws IOException 붙은 프로그램의 환경을 읽지 못했다: 누구인지 모른다
     */
    public static Callers callers(File proc, int pid, int self) throws IOException {
        Set<String> found = new LinkedHashSet<>(), within = new HashSet<>();   // within: 바로 아래 자식까지 프로세스의 id
        Set<String> byWithin = new HashSet<>();   // 그들의 BY
        String opener = null;
        int at = pid;
        long inside = 0;   // 바로 아래 자식의 터미널
        for (int n = 0; n < DEPTH && at > 1 && at != self; n++) {
            File dir = new File(proc, String.valueOf(at));
            try {
                byte[] environ = Files.readAllBytes(new File(dir, "environ").toPath());
                String id = variable(environ, VARIABLE), by = variable(environ, BY);
                Set<String> callers = new LinkedHashSet<>(by == null ? List.of() : List.of(by.trim().split(" +")));
                long terminal = terminal(dir);
                // 겹겹이면 맨 바깥의 것이 남는다: 그 안에 다른 확장이 끼어 있으면 안 된다
                if (id != null && inside != 0 && terminal != UNKNOWN && terminal != inside) {
                    Set<String> others = new HashSet<>(byWithin);
                    others.removeAll(callers);   // 터미널을 열 때 이미 있던 것은 안의 모두가 물려받는다
                    others.addAll(within);
                    others.remove(id);
                    opener = others.isEmpty() ? id : null;
                }
                if (id != null) { found.add(id); within.add(id); }
                found.addAll(callers);
                byWithin.addAll(callers);
                inside = terminal == UNKNOWN ? 0 : terminal;
                at = parent(new String(Files.readAllBytes(new File(dir, "status").toPath()), StandardCharsets.UTF_8));
            } catch (IOException e) {
                if (at == pid) throw e;
                break;   // 조상이 그 사이 끝났거나 앱의 것이 아니다 (zygote)
            }
        }
        List<String> all = new ArrayList<>(found);
        boolean whole = at <= 1 || at == self;
        if (opener == null || !whole) return new Callers(all, null, whole);   // 다 읽지 못했으면 바깥에 무엇이 있는지 모른다
        List<String> openedBy = new ArrayList<>(all);
        openedBy.remove(opener);
        return new Callers(all, new Terminal(opener, openedBy), true);
    }

    /** 이름이 두 번 있으면 앞의 것: 셸과 파이썬이 읽는 것과 같다 */
    private static String variable(byte[] environ, String name) {
        for (String kv : new String(environ, StandardCharsets.UTF_8).split("\0"))
            if (kv.startsWith(name + "=")) return kv.length() > name.length() + 1 ? kv.substring(name.length() + 1) : null;
        return null;
    }

    private static final long UNKNOWN = -1;

    /** 프로세스가 붙어 있는 터미널의 장치 번호 ({@code /proc/<pid>/stat} 의 tty_nr). 없으면 0, 읽지 못하면 {@link #UNKNOWN} */
    private static long terminal(File dir) {
        try {
            String stat = new String(Files.readAllBytes(new File(dir, "stat").toPath()), StandardCharsets.UTF_8);
            return Long.parseLong(stat.substring(stat.lastIndexOf(')') + 2).split(" ")[4]);   // 괄호 안의 프로그램 이름에는 빈칸과 괄호도 든다
        } catch (IOException | RuntimeException e) {
            return UNKNOWN;
        }
    }

    private static int parent(String status) throws IOException {
        for (String line : status.split("\n"))
            if (line.startsWith("PPid:")) return Integer.parseInt(line.substring(5).trim());
        throw new IOException("PPid 가 없음");
    }
}
