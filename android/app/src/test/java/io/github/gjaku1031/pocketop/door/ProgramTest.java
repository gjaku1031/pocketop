package io.github.gjaku1031.pocketop.door;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

/** 셸 프로그램 하나를 시한 안에: 종료 값, 섞인 출력, 서 있는 프로그램 끊기 */
class ProgramTest {
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    private int run(long ms, String... argv) throws IOException {
        return Program.run(new ProcessBuilder(argv), ms, in -> { for (int b; (b = in.read()) >= 0; ) out.write(b); });
    }

    @Test void 종료_값과_표준_오류까지_섞인_출력() throws IOException {
        assertEquals(3, run(10_000, "/bin/sh", "-c", "echo 하나; echo 둘 >&2; exit 3"));
        assertEquals("하나\n둘\n", out.toString("UTF-8"));
    }

    @Test void 시한을_넘기면_죽이고_그때까지의_출력은_남는다() throws IOException {
        long from = System.nanoTime();
        assertEquals(Program.TIMED_OUT, run(300, "/bin/sh", "-c", "echo 시작; exec sleep 30"));
        assertTrue(System.nanoTime() - from < 10_000_000_000L, "프로그램이 끝날 때까지 기다리지 않는다");
        assertEquals("시작\n", out.toString("UTF-8"));
    }

    @Test void 출력을_닫고_더_도는_프로그램도_시한에_끊는다() throws IOException {
        long from = System.nanoTime();
        assertEquals(Program.TIMED_OUT, run(300, "/bin/sh", "-c", "exec sleep 30 >/dev/null 2>&1"));
        assertTrue(System.nanoTime() - from < 10_000_000_000L);
    }

    @Test void 없는_프로그램은_띄우지_못했다고_던진다() {
        assertThrows(IOException.class, () -> run(1_000, "/없는/프로그램"));
    }
}
