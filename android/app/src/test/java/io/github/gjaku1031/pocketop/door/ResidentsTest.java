package io.github.gjaku1031.pocketop.door;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** 상주가 하나만 돌게 하는 규칙과 /proc 읽기 (#271) */
class ResidentsTest {
    static final String MAIN = "io.github.gjaku1031.pocketop.connectrace.ConnectRaceMain";
    static final List<String> A = List.of("run", "120", "1000", "/data/app/~~a==/io.github.gjaku1031.pocketop-b==/base.apk"),
            OTHER_HZ = List.of("run", "144", "1000", "/data/app/~~a==/io.github.gjaku1031.pocketop-b==/base.apk"),
            NEW_APK = List.of("run", "120", "1000", "/data/app/~~c==/io.github.gjaku1031.pocketop-d==/base.apk");

    static Residents.Proc proc(int pid, long start, List<String> args) { return new Residents.Proc(pid, start, args); }

    @Test void 아무도_없으면_돈다() {
        Residents.Plan p = Residents.plan(proc(500, 9000, A), List.of());
        assertFalse(p.quit());
        assertTrue(p.kill().isEmpty());
    }

    @Test void 같은_인자의_상주가_먼저_떠_있으면_물러난다() {
        Residents.Plan p = Residents.plan(proc(500, 9000, A), List.of(proc(300, 100, A)));
        assertTrue(p.quit());
        assertEquals(300, p.twin());
        assertTrue(p.kill().isEmpty());
    }

    @Test void 먼저는_pid_가_아니라_시작_시각으로_본다() {
        // pid 가 한 바퀴 돌아 옛 상주의 pid 가 더 크다
        Residents.Plan p = Residents.plan(proc(500, 9000, A), List.of(proc(31000, 100, A)));
        assertTrue(p.quit());
        assertEquals(31000, p.twin());
    }

    @Test void 인자가_다른_옛_상주는_내리고_돈다() {
        // 목표를 바꿔 켰거나 Pocketop 을 새로 깔았다 (APK 경로가 달라진다)
        Residents.Plan hz = Residents.plan(proc(500, 9000, A), List.of(proc(300, 100, OTHER_HZ)));
        assertFalse(hz.quit());
        assertEquals(List.of(300), hz.kill());
        Residents.Plan apk = Residents.plan(proc(500, 9000, NEW_APK), List.of(proc(300, 100, A)));
        assertFalse(apk.quit());
        assertEquals(List.of(300), apk.kill());
    }

    @Test void 같은_인자로_둘이_한꺼번에_뜨면_먼저_뜬_쪽만_남는다() {
        Residents.Proc first = proc(500, 9000, A), second = proc(501, 9001, A);
        assertFalse(Residents.plan(first, List.of(second)).quit());
        assertTrue(Residents.plan(first, List.of(second)).kill().isEmpty(), "나중 것은 스스로 물러난다");
        assertTrue(Residents.plan(second, List.of(first)).quit());
        // 시작 시각이 같으면 pid 가 작은 쪽
        Residents.Proc a = proc(500, 9000, A), b = proc(501, 9000, A);
        assertFalse(Residents.plan(a, List.of(b)).quit());
        assertTrue(Residents.plan(b, List.of(a)).quit());
    }

    @Test void 인자가_다른_둘이_한꺼번에_뜨면_나중_것만_남는다() {
        Residents.Proc first = proc(500, 9000, A), second = proc(501, 9001, OTHER_HZ);
        assertTrue(Residents.plan(first, List.of(second)).quit(), "나중에 뜬 쪽이 갈아 치운다: 서로 죽이지 않는다");
        Residents.Plan p = Residents.plan(second, List.of(first));
        assertFalse(p.quit());
        assertEquals(List.of(500), p.kill());
    }

    @Test void 같은_인자의_옛_상주가_있어도_인자가_다른_옛_상주는_내린다() {
        Residents.Plan p = Residents.plan(proc(500, 9000, A), List.of(proc(300, 100, A), proc(310, 200, OTHER_HZ)));
        assertTrue(p.quit());
        assertEquals(300, p.twin());
        assertEquals(List.of(310), p.kill());
    }

    /** 지금 판과 avf 판은 진입 클래스가 같다: 가르지 않으면 나중에 켠 쪽이 먼저 켠 쪽의 상주를 내린다 */
    @Test void 다른_판의_상주는_세지_않는다() {
        String hook = "io.github.gjaku1031.pocketop", avf = hook + ".avf";
        List<String> theirs = List.of("run", "/data/app/~~a==/" + avf + "-b==/base.apk", avf, "10321"),
                mine = List.of("run", "/data/app/~~a==/" + hook + "-b==/base.apk", hook, "10320");
        assertTrue(Residents.ours(mine, hook));
        assertFalse(Residents.ours(theirs, hook));
        assertTrue(Residents.ours(theirs, avf));
        assertFalse(Residents.ours(mine, avf));
        // 앱 ID 를 적지 않던 옛 판의 상주는 덮어 깐 뒤에 내려야 한다
        assertTrue(Residents.ours(A, hook));
    }

    static byte[] cmdline(String... args) { return (String.join("\0", args) + "\0").getBytes(StandardCharsets.UTF_8); }

    @Test void 명령_줄에서_클래스_이름_뒤의_인자() {
        assertEquals(A, Residents.argsAfter(cmdline("app_process", "/system/bin", MAIN, "run", "120", "1000", A.get(3)), MAIN));
        assertEquals(List.of("status"), Residents.argsAfter(cmdline("app_process", "/system/bin", MAIN, "status"), MAIN));
        assertEquals(List.of(), Residents.argsAfter(cmdline("app_process", "/system/bin", MAIN), MAIN));
    }

    @Test void 띄운_셸은_상주가_아니다() {
        // sh -c "<명령 줄 전체>" 에는 클래스 이름이 글자로만 들어 있다 (인자 하나가 그 이름인 것이 아니다)
        assertNull(Residents.argsAfter(cmdline("sh", "-c", "CLASSPATH='x' app_process /system/bin " + MAIN + " run 120 1000 'x' &"), MAIN));
        assertNull(Residents.argsAfter(cmdline("/system/bin/surfaceflinger"), MAIN));
        assertNull(Residents.argsAfter(new byte[0], MAIN));
    }

    @Test void stat_의_시작_시각은_22번째_칸() {
        String stat = "4321 (app_process) S 1 4321 4321 0 -1 4194560 2103 0 0 0 12 7 0 0 12 -8 14 0 987654 15000000000 9000 "
                + "18446744073709551615 1 1 0 0 0 0 4612 1 1073775864 0 0 0 17 5 0 0 0 0 0";
        assertEquals(987654, Residents.startTicks(stat));
        // 이름에 공백·괄호가 들어도 마지막 ')' 뒤부터 센다
        assertEquals(987654, Residents.startTicks(stat.replace("(app_process)", "(a b) c)")));
        assertEquals(-1, Residents.startTicks("4321 (x) S 1 2"));
        assertEquals(-1, Residents.startTicks(""));
    }

    // ================= 셸이 app_process 로 띄운 것만 상주다 =================
    static final String STAT = "4321 (app_process) S 1 4321 4321 0 -1 4194560 2103 0 0 0 12 7 0 0 12 -8 14 0 987654 15000000000 9000 "
            + "18446744073709551615 1 1 0 0 0 0 4612 1 1073775864 0 0 0 17 5 0 0 0 0 0";

    static String status(int real, int effective) {
        return "Name:\tapp_process\nUmask:\t0000\nState:\tS (sleeping)\nTgid:\t4321\nPid:\t4321\nPPid:\t1\n"
                + "Uid:\t" + real + "\t" + effective + "\t" + effective + "\t" + effective + "\nGid:\t2000\t2000\t2000\t2000\n";
    }

    static byte[] resident(String argv0) { return cmdline(argv0, "/system/bin", MAIN, "run", "120", "1000", A.get(3)); }

    @Test void 셸이_app_process_로_띄운_것은_상주다() {
        assertEquals(proc(4321, 987654, A), Residents.parse(4321, resident("app_process"), status(2000, 2000), STAT, MAIN));
        assertEquals(A, Residents.parse(4321, resident("/system/bin/app_process64"), status(2000, 2000), STAT, MAIN).args());
        assertEquals(List.of("status"), Residents.parse(7, cmdline("app_process", "/system/bin", MAIN, "status"), status(2000, 2000), STAT, MAIN).args());
    }

    @Test void 남의_uid_가_같은_명령_줄로_띄운_것은_세지_않는다() {
        // 폰의 다른 앱(uid 10xxx)이 상주와 똑같은 명령 줄로 프로세스를 띄웠다: 진짜 상주가 이것 때문에 물러나면 안 된다
        assertNull(Residents.parse(4321, resident("app_process"), status(10234, 10234), STAT, MAIN));
        assertNull(Residents.parse(4321, resident("app_process"), status(0, 0), STAT, MAIN));
        assertNull(Residents.parse(4321, resident("app_process"), status(10234, 2000), STAT, MAIN), "실제 uid 도 셸이어야");
        assertNull(Residents.parse(4321, resident("app_process"), status(2000, 10234), STAT, MAIN));
    }

    @Test void status_를_못_읽었으면_세지_않는다() {
        assertNull(Residents.parse(4321, resident("app_process"), "", STAT, MAIN));
        assertNull(Residents.parse(4321, resident("app_process"), "Name:\tapp_process\nUid:\t2000\n", STAT, MAIN));
        assertFalse(Residents.ownedBy("Uid:\t20000\t20000\t20000\t20000\n", 2000), "앞자리만 같은 uid");
        assertTrue(Residents.ownedBy("Uid:\t2000\t2000\t2000\t2000\n", 2000));
    }

    @Test void app_process_로_띄운_것이_아니면_세지_않는다() {
        assertNull(Residents.parse(4321, resident("sh"), status(2000, 2000), STAT, MAIN));
        assertNull(Residents.parse(4321, resident("/data/local/tmp/app_process_fake"), status(2000, 2000), STAT, MAIN));
        assertNull(Residents.parse(4321, cmdline("app_process", "/system/bin", "com.other.Main", "run"), status(2000, 2000), STAT, MAIN));
        assertNull(Residents.parse(4321, new byte[0], status(2000, 2000), STAT, MAIN));
        assertTrue(Residents.isAppProcess(cmdline("app_process32")));
        assertFalse(Residents.isAppProcess(cmdline(MAIN, "app_process")));
    }
}
