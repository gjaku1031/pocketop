package io.github.gjaku1031.pocketop.widget;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** 게스트 명령을 띄우고 읽고 죽이기. 이 기계의 bash 를 진짜로 띄운다 (앱도 같은 리눅스 프로세스를 쓴다) */
@EnabledOnOs(OS.LINUX)
class CommandRunnerTest {
    @TempDir Path dir;
    private final BlockingQueue<WidgetEngine.Outcome> done = new LinkedBlockingQueue<>();
    private final CommandRunner runner = new CommandRunner(c -> {
        ProcessBuilder pb = new ProcessBuilder(c.argv());
        pb.environment().putAll(c.env());
        return pb;
    }, Runnable::run, Path.of("/proc"), CommandRunnerTest::kill);

    private static void kill(int pid) {
        try { new ProcessBuilder("kill", "-KILL", String.valueOf(pid)).start().waitFor(); }
        catch (IOException | InterruptedException e) { throw new AssertionError(e); }
    }

    private Runnable bash(String script) {
        return runner.run(new Widget.Command(List.of("bash", "-c", script), 5, Map.of("DIR", dir.toString())), done::add);
    }

    private WidgetEngine.Outcome outcome() throws InterruptedException {
        WidgetEngine.Outcome o = done.poll(10, TimeUnit.SECONDS);
        assertTrue(o != null, "명령이 끝나지 않음");
        return o;
    }

    private WidgetValue value() throws InterruptedException { return outcome().value(); }

    /** 스크립트가 적어 둔 pid 들 */
    private List<Long> pids(int count) throws Exception {
        Path f = dir.resolve("pids");
        for (int i = 0; i < 500; i++) {
            if (Files.exists(f) && Files.readAllLines(f).size() >= count) return Files.readAllLines(f).stream().map(Long::valueOf).toList();
            Thread.sleep(10);
        }
        throw new AssertionError("뜨지 않음");
    }

    private static boolean alive(long pid) throws IOException {
        // 거둘 부모가 없는 컨테이너에서는 죽은 것이 좀비로 남는다
        Path stat = Path.of("/proc/" + pid + "/stat");
        try { return !Files.readString(stat).replaceFirst("^.*\\) ", "").startsWith("Z"); } catch (IOException e) { return false; }
    }

    @Test void 출력이_값이_되고_환경_변수가_간다() throws Exception {
        bash("echo \"$DIR\" | wc -l; echo 둘째 줄");
        assertEquals("1", value().text());
    }

    @Test void 명령_뒤의_글자가_셸을_거치지_않는다() throws Exception {
        runner.run(new Widget.Command(List.of("printf", "%s", "$HOME; ls"), 5, Map.of()), done::add);
        assertEquals("$HOME; ls", value().text());
    }

    @Test void 실패는_까닭을_가른다() throws Exception {
        bash("echo 값; exit 3");
        assertEquals(WidgetEngine.Outcome.failed(WidgetEngine.Failure.EXIT), outcome());
        bash("echo '{\"value\": 7}'");
        assertEquals(WidgetEngine.Outcome.failed(WidgetEngine.Failure.OUTPUT), outcome());
        bash("true");
        assertEquals(WidgetEngine.Outcome.failed(WidgetEngine.Failure.OUTPUT), outcome());
        // 앱은 env 를 거쳐 띄운다: 없는 명령은 env 의 코드로 안다
        for (List<String> argv : List.of(List.of("/no/such/program"), List.of("env", "no-such-program"), List.of("env", dir.toString()))) {
            runner.run(new Widget.Command(argv, 5, Map.of()), done::add);
            assertEquals(WidgetEngine.Outcome.failed(WidgetEngine.Failure.MISSING), outcome(), argv.toString());
        }
    }

    @Test void 한도를_넘는_출력도_막히지_않고_끝까지_돈다() throws Exception {
        bash("echo 첫 줄; head -c 1000000 /dev/zero | tr '\\0' x; touch \"$DIR/end\"");
        assertEquals("첫 줄", value().text());
        assertTrue(Files.exists(dir.resolve("end")));
    }

    @Test void 죽이면_그것이_낳은_것까지_죽는다() throws Exception {
        // 앱이 띄운 것은 SIGTERM 이 막힌 채 뜨므로 스크립트가 TERM 을 흘려도 죽어야 한다. 하나는 세션까지 갈라져 나간다
        Runnable kill = bash("trap '' TERM; sleep 60 & echo $! >> \"$DIR/pids\"; setsid sleep 60 & echo $! >> \"$DIR/pids\"; echo $$ >> \"$DIR/pids\"; wait");
        List<Long> all = pids(3);
        for (long pid : all) assertTrue(alive(pid));
        kill.run();
        assertNull(value());
        for (int i = 0; i < 200 && (alive(all.get(0)) || alive(all.get(1)) || alive(all.get(2))); i++) Thread.sleep(10);
        for (long pid : all) assertFalse(alive(pid), all.indexOf(pid) + " 번째가 남음");
    }

    @Test void 다른_실행은_건드리지_않는다() throws Exception {
        Runnable first = bash("sleep 60");
        bash("echo $$ >> \"$DIR/pids\"; sleep 0.5; echo 살아 있음");
        pids(1);
        first.run();
        assertNull(value());
        assertEquals("살아 있음", value().text());
    }

    @Test void 띄우는_사이에_그만두라_해도_남지_않는다() throws Exception {
        for (int i = 0; i < 20; i++) bash("sleep 60").run();
        for (int i = 0; i < 20; i++) assertNull(value());
    }
}
