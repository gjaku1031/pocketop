package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;

import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.guest.VideoDecode;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 영상 해독 (ADR-0085): 켜져 있고 부품이 있을 때만 데스크톱의 환경에 넣고 데몬을 띄우며, 데스크톱과 함께 끝낸다 */
class DesktopVideoTest {
    @TempDir File files;
    private final BlockingQueue<List<String>> started = new LinkedBlockingQueue<>();
    private final BlockingQueue<Process> daemons = new LinkedBlockingQueue<>();
    private boolean on = true;
    private File parts;
    private DesktopVideo video;

    @BeforeEach void ubuntu() throws IOException {
        LinuxRuntime.init(new ContextWrapper(null) {
            @Override public File getFilesDir() { return files; }
            @Override public Context getApplicationContext() { return this; }
        });
        parts = new File(VideoDecode.command(LinuxRuntime.root()).get(0)).getParentFile();
        Files.createDirectories(parts.toPath());
        Files.createDirectories(new File(files, "gui").toPath());
        for (String f : List.of("termuxva_drv_video.so", "termux-va")) Files.writeString(new File(parts, f).toPath(), "x");
        video = new DesktopVideo(new DesktopVideo.Port() {
            @Override public File files() { return files; }
            @Override public boolean on() { return on; }
            @Override public Process start(List<String> command, File log) throws IOException {
                Process p = new ProcessBuilder("sleep", "60").start();
                daemons.add(p);
                started.add(command);
                return p;
            }
            @Override public void kill() { daemons.forEach(Process::destroyForcibly); }
        });
    }

    @AfterEach void clean() {
        video.running(false);
        LinuxRuntime.init(new ContextWrapper(null));
    }

    private Map<String, String> desktop() {
        Map<String, String> env = new HashMap<>();
        video.beforeDesktop(env);
        video.running(true);
        return env;
    }

    private File state() { return new File(files, "gui/video-decode.state"); }

    @Test void 켜져_있으면_같은_소켓으로_데몬을_띄우고_데스크톱과_함께_끝낸다() throws Exception {
        Map<String, String> env = desktop();
        assertEquals(VideoDecode.command(LinuxRuntime.root()), started.poll(5, TimeUnit.SECONDS));
        assertEquals("/run/pocketop/" + VideoDecode.socket().getName(), env.get("TERMUX_VA_SOCKET"));
        assertTrue(state().isFile());
        video.running(false);
        assertTrue(daemons.peek().waitFor(5, TimeUnit.SECONDS));
        assertFalse(state().exists());
    }

    private void nothing() throws InterruptedException {
        assertEquals(Map.of(), desktop());
        assertEquals(null, started.poll(300, TimeUnit.MILLISECONDS));
        assertFalse(state().exists());
    }

    @Test void 꺼져_있으면_환경도_데몬도_그대로고_부품을_치운다() throws Exception {
        on = false;
        nothing();
        assertFalse(parts.getParentFile().exists());
    }

    @Test void 켜져_있어도_부품이_없으면_띄우지_않는다() throws Exception {
        Files.delete(new File(parts, "termux-va").toPath());
        nothing();
    }

    @Test void 도는_사이에_끄면_다음_데스크톱은_부품_없이_뜨고_앞의_데몬은_없다() throws Exception {
        desktop();
        started.poll(5, TimeUnit.SECONDS);
        Process old = daemons.peek();
        on = false;
        video.running(false);
        assertTrue(old.waitFor(5, TimeUnit.SECONDS));
        nothing();
    }
}
