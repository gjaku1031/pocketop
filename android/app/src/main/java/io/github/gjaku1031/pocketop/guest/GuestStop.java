package io.github.gjaku1031.pocketop.guest;

import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;

/**
 * rootfs 를 갈아 끼우기 전에 그 안의 프로그램이 정말 끝났는지 본다. 시간만 기다리면 데스크탑이 남은 것을 치우는 사이(3초 넘게
 * 걸린다)에 rootfs 가 바뀌어, 지워진 파일을 쥔 프로그램이 새 홈에 설정을 덮어쓴다.
 * 게스트 프로그램은 실행 파일이 rootfs 안에 있는 프로세스다. 우리와 같은 uid 라 {@code /proc/<pid>/exe} 가 읽힌다
 */
final class GuestStop {
    /** 스스로 끝나기를 기다리는 시간: 컴포지터가 데스크탑을 끝내고(3초) 남은 것을 치우는(3초) 동안 */
    static final long GRACE_MS = 8_000;
    /** 끝내 달라고 한 뒤, 죽인 뒤 기다리는 시간 */
    private static final long TERM_MS = 3_000, KILL_MS = 2_000;
    private static final int STEP_MS = 100;

    interface Signals { void send(int pid, int signal); }

    interface Sleep { void ms(long ms) throws InterruptedException; }

    private final Path proc;
    private final String inside;
    private final Signals signals;
    private final Sleep sleep;

    GuestStop(Path proc, File root, Signals signals, Sleep sleep) {
        this.proc = proc;
        this.inside = inside(root);
        this.signals = signals;
        this.sleep = sleep;
    }

    /**
     * 실행 파일의 경로에 이것이 들어 있으면 게스트 프로그램이다. 앱 데이터는 /data/data 와 /data/user/0 두 이름으로 보여, 패키지 이름부터의 뒷부분으로 견준다
     * @param root rootfs
     * @return {@code /<패키지>/files/linuxfs/} 꼴
     */
    static String inside(File root) {
        Path r = root.toPath();
        return "/" + r.subpath(Math.max(0, r.getNameCount() - 3), r.getNameCount()) + "/";
    }

    /**
     * 모두 끝날 때까지 기다린다. 안 끝나면 끝내 달라고 하고, 그래도 안 끝나면 죽인다.
     * @return 처음에 돌던 것 가운데 끝내 남은 것. 그 사이 새로 뜬 짧은 명령(사용량 읽기 등)은 세지 않는다
     */
    Set<Integer> await() throws InterruptedException {
        Set<Integer> first = running();
        if (gone(GRACE_MS)) return Set.of();
        for (int pid : running()) signals.send(pid, 15);
        if (gone(TERM_MS)) return Set.of();
        for (int pid : running()) signals.send(pid, 9);
        if (gone(KILL_MS)) return Set.of();
        Set<Integer> left = running();
        left.retainAll(first);
        return left;
    }

    private boolean gone(long ms) throws InterruptedException {
        for (long t = 0; ; t += STEP_MS) {
            if (running().isEmpty()) return true;
            if (t >= ms) return false;
            sleep.ms(STEP_MS);
        }
    }

    Set<Integer> running() {
        Set<Integer> out = new TreeSet<>();
        try (DirectoryStream<Path> all = Files.newDirectoryStream(proc, "[0-9]*")) {
            for (Path p : all) {
                try {
                    if (Files.readSymbolicLink(p.resolve("exe")).toString().contains(inside)) out.add(Integer.parseInt(p.getFileName().toString()));
                } catch (IOException | NumberFormatException e) {
                    // 남의 프로세스이거나 그새 끝났다
                }
            }
        } catch (IOException | DirectoryIteratorException e) {
            android.util.Log.w("PocketopGuestInstall", "프로세스 목록을 읽지 못함", e);
        }
        return out;
    }
}
