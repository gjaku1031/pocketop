package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** 메인이 죽었다 서비스만 되살아난 동안 컴포지터 붙잡기 (F-150) */
class CompositorHoldTest {
    private static final class FakePort implements CompositorHold.Port {
        boolean running;
        int binds, unbinds;
        Runnable gone;
        @Override public boolean running() { return running; }
        @Override public void bind(Runnable gone) { binds++; this.gone = gone; }
        @Override public void unbind() { unbinds++; }
    }

    private final FakePort port = new FakePort();
    private final CompositorHold hold = new CompositorHold(port);

    @Test void 돌고_있는_컴포지터를_한_번만_묶는다() {
        port.running = true;
        hold.holdIfRunning();
        hold.holdIfRunning();
        assertEquals(1, port.binds);
        assertEquals(0, port.unbinds);
    }

    @Test void 돌고_있지_않으면_띄우지_않는다() {
        hold.holdIfRunning();
        hold.release();
        assertEquals(0, port.binds);
        assertEquals(0, port.unbinds);
    }

    @Test void 컴포지터가_내려가면_풀어_다시_뜨지_않게_한다() {
        port.running = true;
        hold.holdIfRunning();
        port.gone.run();
        port.gone.run();   // 끊김과 묶음 죽음이 둘 다 올 수 있다
        hold.release();
        assertEquals(1, port.unbinds);
    }

    @Test void 푼_뒤_다시_묶을_수_있다() {
        port.running = true;
        hold.holdIfRunning();
        hold.release();
        hold.holdIfRunning();
        assertEquals(2, port.binds);
    }

    /** 메모리 정리가 먼저 돌 수 있으면 묶는 뜻이 없다 */
    @Test void 세션_서비스는_메모리_정리를_켜기_전에_묶는다() throws Exception {
        String s = new String(Files.readAllBytes(Path.of("src/main/java/io/github/gjaku1031/pocketop/PocketopService.java")), StandardCharsets.UTF_8);
        int hold = s.indexOf("compositor.holdIfRunning()"), trim = s.indexOf("MemoryKeeper.of(app).follow(");
        assertTrue(hold > 0 && trim > hold, "묶기 " + hold + ", 정리 " + trim);
    }

    /** 이름이 갈리면 돌고 있는 것을 못 알아본다 */
    @Test void 컴포지터_프로세스_이름은_매니페스트와_같다() throws Exception {
        String m = new String(Files.readAllBytes(Path.of("src/main/AndroidManifest.xml")), StandardCharsets.UTF_8);
        assertTrue(m.contains("android:name=\".gui.GuiService\" android:process=\":wayland\""));
    }
}
