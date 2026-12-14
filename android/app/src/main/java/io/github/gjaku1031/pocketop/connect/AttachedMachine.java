package io.github.gjaku1031.pocketop.connect;

import io.github.gjaku1031.pocketop.guest.LinuxRuntime;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.function.IntPredicate;

/**
 * 지금 붙은 머신 (#160 의 패널 목록 위젯). 붙은 표시를 남기는 곳이 둘이다: 앱이 준비해 주는 우분투의 {@link HerdrTarget} 과, 공식 확장 {@code ssh} 가
 * 셸마다 하나씩 쓰는 파일({@value #EXTENSION}, 이름이 셸의 pid, 내용이 "&lt;머신&gt; &lt;터미널&gt;", extensions/ssh/py/paths.py).
 * 읽기만 한다: 죽은 셸의 파일은 확장이 지운다
 */
public final class AttachedMachine {
    static final String EXTENSION = ".local/state/pocketop/ext/ssh/attached";

    private AttachedMachine() { }

    /** 머신 이름. 붙은 머신이 없으면 null. 파일을 읽는다: 메인 스레드 밖에서 */
    public static String now() {
        if (LinuxRuntime.context() == null || !LinuxRuntime.available()) return null;
        String own = HerdrTarget.machine(MachineWatch.readAttached());
        return own != null ? own : extension(new File(LinuxRuntime.hostHome()), pid -> new File("/proc/" + pid).exists());
    }

    /** 확장으로 붙은 머신: 살아 있는 셸의 표시 가운데 마지막에 쓴 것 */
    static String extension(File home, IntPredicate alive) {
        File[] marks = new File(home, EXTENSION).listFiles();
        if (marks == null) return null;
        String found = null;
        long at = Long.MIN_VALUE;
        for (File f : marks) {
            String a;
            // 꼴과 살아 있는지를 보는 규칙은 앱의 표시와 같다: "<머신> <pid>". 이름은 ssh 의 인자가 되므로 꼴이 틀리면 버린다
            try { a = HerdrTarget.parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).split("\\s", 2)[0] + " " + f.getName(), alive); }
            catch (IOException e) { continue; }   // 그사이 떨어졌다
            if (a == null || a.equals(HerdrTarget.STALE) || f.lastModified() <= at) continue;
            at = f.lastModified();
            found = a;
        }
        return HerdrTarget.machine(found);
    }
}
