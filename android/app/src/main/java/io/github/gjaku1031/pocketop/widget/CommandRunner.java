package io.github.gjaku1031.pocketop.widget;

import android.util.Log;

import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.widget.WidgetEngine.Failure;
import io.github.gjaku1031.pocketop.widget.WidgetEngine.Outcome;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;

/**
 * 위젯의 게스트 명령을 띄워 값을 읽고, 엔진이 그만두라 하면 죽인다. 언제 띄우고 얼마나 기다리는지는 {@link WidgetEngine} 이 정한다.
 * <p>
 * 죽일 때는 그 명령이 낳은 것까지 환경 변수의 표({@link #MARK})로 찾아 죽인다. 게스트의 {@code timeout} 에 맡기지 않는다:
 * 우분투 26.04 의 것(uutils 0.10)은 직접 띄운 프로세스만 죽여, 스크립트가 부른 명령이 남는다.
 */
public final class CommandRunner {
    private static final String TAG = "PocketopWidget";
    /** 그 실행에서 나온 프로세스의 표. 값은 띄울 때마다 다르다 */
    static final String MARK = "POCKETOP_WIDGET_RUN";
    /** 죽이는 사이에 새로 갈라져 나온 것까지 잡게 되풀이하는 수 */
    private static final int SWEEPS = 5;
    /** env 가 명령을 띄우지 못했을 때의 코드 (POSIX) */
    private static final int NOT_RUNNABLE = 126, NOT_FOUND = 127;

    private static final ExecutorService IO = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "pocketop-widget");
        t.setDaemon(true);
        return t;
    });

    private final Function<Widget.Command, ProcessBuilder> launch;
    private final Executor main;
    private final Path proc;
    private final IntConsumer kill;
    /** 앱이 다시 떠도 앞 실행과 겹치지 않게 시각에서 센다 */
    private final AtomicLong marks = new AtomicLong(System.currentTimeMillis() * 1000);

    /**
     * @param launch 명령 → 띄울 것 (환경 변수까지)
     * @param main   답을 부르는 스레드 (엔진의 스레드)
     * @param kill   그 pid 를 죽인다 (SIGKILL: 앱이 띄운 것은 SIGTERM 이 막힌 채 뜬다)
     */
    public CommandRunner(Function<Widget.Command, ProcessBuilder> launch, Executor main, Path proc, IntConsumer kill) {
        this.launch = launch;
        this.main = main;
        this.proc = proc;
        this.kill = kill;
    }

    /** {@link WidgetEngine.Guest#run} 의 일 */
    public Runnable run(Widget.Command command, Consumer<Outcome> done) {
        Run r = new Run(MARK + "=" + marks.incrementAndGet());
        IO.execute(() -> {
            Outcome o = r.read(command);
            main.execute(() -> done.accept(o));
        });
        return () -> { r.killed = true; IO.execute(r::sweep); };
    }

    private final class Run {
        private final String mark;
        private volatile boolean killed;
        private volatile Process process;

        Run(String mark) { this.mark = mark; }

        /** 죽였으면 무엇을 돌려주든 엔진이 버린다 */
        @NotShown("자세한 까닭은 로그에만")
        Outcome read(Widget.Command command) {
            String name = command.argv().get(0);
            Failure why = Failure.MISSING;
            try {
                ProcessBuilder pb = launch.apply(command);
                pb.environment().put(MARK, mark.substring(MARK.length() + 1));
                pb.redirectInput(ProcessBuilder.Redirect.from(new File("/dev/null")));
                pb.redirectError(ProcessBuilder.Redirect.to(new File("/dev/null")));
                if (killed) return Outcome.failed(why);
                process = pb.start();
                if (killed) sweep();   // 띄우는 사이에 그만두라 했다: 그때의 sweep 은 이것을 못 봤다
                String out = output(process.getInputStream());
                int code = process.waitFor();
                why = code == 0 ? Failure.OUTPUT : code == NOT_RUNNABLE || code == NOT_FOUND ? Failure.MISSING : Failure.EXIT;
                if (code == 0) return Outcome.of(GuestOutput.parse(out));
                if (!killed) Log.w(TAG, "위젯 명령 " + name + " 실패: 코드 " + code);
            } catch (GuestOutput.Unreadable | IOException | RuntimeException e) {
                if (!killed) Log.w(TAG, "위젯 명령 " + name + " 실패", e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (killed) Log.i(TAG, "위젯 명령 " + name + " 을 죽임 (시간 초과이거나 안 보임)");
            return Outcome.failed(why);
        }

        /** 한도까지만 쥐고 나머지는 읽어 버린다: 읽지 않으면 명령이 쓰다 막혀 시간 초과가 된다 */
        private String output(InputStream in) throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[4096];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, Math.min(n, GuestOutput.MAX_BYTES - out.size()));
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }

        private void sweep() {
            for (int i = 0; i < SWEEPS; i++) {
                List<Integer> left = marked(mark);
                if (left.isEmpty()) break;
                for (int pid : left) kill.accept(pid);
            }
            Process p = process;
            if (p == null) return;
            // 환경 변수를 비우고 떨어져 나간 것이 출력을 쥐고 있어도 읽는 스레드는 끝나게
            try { p.getInputStream().close(); } catch (IOException e) { Log.d(TAG, "출력 닫기", e); }
        }
    }

    /** 그 표가 있는 살아 있는 프로세스 */
    private List<Integer> marked(String mark) {
        List<Integer> out = new ArrayList<>();
        try (DirectoryStream<Path> all = Files.newDirectoryStream(proc, "[0-9]*")) {
            for (Path p : all) {
                try {
                    for (String kv : new String(Files.readAllBytes(p.resolve("environ")), StandardCharsets.UTF_8).split("\0"))
                        if (kv.equals(mark)) { out.add(Integer.parseInt(p.getFileName().toString())); break; }
                } catch (IOException | NumberFormatException e) {
                    // 남의 프로세스이거나 그새 끝났다 (끝난 것의 environ 은 비어 있다)
                }
            }
        } catch (IOException | DirectoryIteratorException e) {
            Log.w(TAG, "프로세스 목록을 읽지 못함", e);
        }
        return out;
    }
}
