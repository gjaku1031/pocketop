package io.github.gjaku1031.pocketop.guest;

import android.util.Log;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * 앱이 띄운 게스트 프로그램(확장의 것, 즐겨찾기의 명령)과 그것이 낳은 프로세스 찾기. 부모를 죽여도 자식은 init 으로 옮겨 살아남으므로 (ADR-0003) 가족 관계가 아니라
 * 환경에 남은 표시로 찾는다. 스스로 환경을 비우고 띄운 것은 찾지 못한다.
 */
public final class MarkedProcesses {
    /** 엔진의 launch 와 {@code extension.AndroidExtensionPort#launch} 가 넣는 변수 */
    public static final String VARIABLE = "POCKETOP_RUN";

    /** TERM 을 보내고 KILL 까지 (종료 타일의 PocketopQuit.GUEST_GRACE_MS 와 같은 값), KILL 뒤에 기다리는 상한, 그동안 다시 보는 간격 */
    public static final long GRACE_MS = 3_000, KILL_MS = 2_000, LOOK_MS = 100;

    /** 폰의 프로세스 */
    public interface Phone {
        /** 표시가 이 조건에 맞는 프로세스들 */
        List<Integer> marked(Predicate<String> mark);
        void signal(int pid, boolean kill);
        /** 부른 스레드에서 기다린다 */
        void pause(long ms);
    }

    private MarkedProcesses() { }

    /** 표시가 맞는 프로세스 모두에 TERM, 잠깐 뒤에 남은 것은 KILL. 부모가 먼저 끝나도 표시는 환경에 남아 있어 찾는다. 다 내려가거나 상한이 지나면 돌아온다 */
    public static void end(Phone phone, Predicate<String> mark) {
        List<Integer> left = phone.marked(mark);
        for (int pid : left) phone.signal(pid, false);
        for (long t = 0; t < GRACE_MS + KILL_MS && !left.isEmpty(); t += LOOK_MS) {
            phone.pause(LOOK_MS);
            left = phone.marked(mark);
            if (t >= GRACE_MS) for (int pid : left) phone.signal(pid, true);
        }
        if (!left.isEmpty()) Log.w("PocketopExtRun", "내리지 못한 프로세스 " + left.size() + "개");
    }

    /** 표시의 값이 조건에 맞는 것의 pid. 읽을 수 없는 프로세스(남의 uid, 그새 끝남)는 건너뛴다 */
    public static List<Integer> find(Path proc, Predicate<String> mark) { return find(proc, VARIABLE, mark); }

    /** @param variable 표시를 든 환경 변수. 확장 밖의 것(즐겨찾기의 명령)은 다른 이름을 쓴다: 서비스를 걷을 때 함께 내려가지 않게 */
    public static List<Integer> find(Path proc, String variable, Predicate<String> mark) {
        List<Integer> found = new ArrayList<>();
        try (DirectoryStream<Path> all = Files.newDirectoryStream(proc, "[0-9]*")) {
            for (Path p : all) {
                try {
                    for (String v : new String(Files.readAllBytes(p.resolve("environ")), StandardCharsets.UTF_8).split("\0"))
                        if (v.startsWith(variable + "=") && mark.test(v.substring(variable.length() + 1))) {
                            found.add(Integer.parseInt(p.getFileName().toString()));
                            break;
                        }
                } catch (IOException | NumberFormatException ignored) { }
            }
        } catch (IOException | DirectoryIteratorException ignored) { }
        return found;
    }
}
