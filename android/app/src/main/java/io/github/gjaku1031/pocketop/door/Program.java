package io.github.gjaku1031.pocketop.door;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;

/**
 * 상주가 셸 프로그램 하나를 시한 안에 돌린다. 출력 없이 서는 프로그램도 시한에 끊긴다. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
public final class Program {
    /** 시한을 넘겨 죽인 프로그램의 종료 값 (셸의 {@code timeout} 과 같다) */
    public static final int TIMED_OUT = 124;

    /** 프로그램의 출력을 끝까지 읽는 쪽 */
    public interface Reading {
        /**
         * 출력이 끝날 때까지 읽는다.
         *
         * @param in 프로그램의 출력 (표준 오류도 섞인다)
         * @throws IOException 읽다 끊겼다 (시한에 죽인 프로그램의 파이프가 닫혔다)
         */
        void from(InputStream in) throws IOException;
    }

    private Program() { }

    /**
     * 띄우고, 출력을 읽히고, 끝나기를 기다린다. 시한에 끊겼어도 그때까지의 출력은 reading 이 받았다.
     *
     * @param program 띄울 것 (셸을 거치지 않는 인자 배열)
     * @param ms      시한
     * @param reading 출력을 읽을 쪽 (부른 스레드에서)
     * @return 종료 값, 시한을 넘겼으면 {@link #TIMED_OUT}
     * @throws IOException 띄우지 못했다 (프로그램이 없다)
     */
    public static int run(ProcessBuilder program, long ms, Reading reading) throws IOException {
        Process p = program.redirectErrorStream(true).start();
        // 지킴 스레드가 죽이면 읽기가 끝난다
        boolean[] late = {false};
        Thread watch = new Thread(() -> {
            try { if (!p.waitFor(ms, TimeUnit.MILLISECONDS)) { late[0] = true; p.destroyForcibly(); } }
            catch (InterruptedException ignored) { /* 끝났다 */ }
        }, "pocketop-program");
        watch.setDaemon(true);
        watch.start();
        try (InputStream in = p.getInputStream()) {
            reading.from(in);
        } catch (IOException e) {
            // 죽인 프로세스의 파이프가 닫혔다
        }
        try {
            return p.waitFor(ms, TimeUnit.MILLISECONDS) && !late[0] ? p.exitValue() : TIMED_OUT;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return TIMED_OUT;
        } finally {
            watch.interrupt();
            p.destroy();
        }
    }
}
