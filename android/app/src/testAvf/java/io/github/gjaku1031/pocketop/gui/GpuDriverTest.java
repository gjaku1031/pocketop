package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/** 고른 것이 프로세스를 넘어 남는지, 탈이 나면 폰의 드라이버로 돌아가고 다시 고르면 풀리는지 */
class GpuDriverTest {
    @TempDir File dir;

    /** 다른 프로세스가 보는 것 */
    private GpuDriver driver() { return new GpuDriver(dir); }

    @Test void 정하지_않으면_폰의_것이고_탈이_나도_적지_않는다() {
        assertEquals(GpuDriver.Choice.SYSTEM, driver().now());
        driver().failed(GpuDriver.Why.ENDED);
        assertEquals(0, dir.list().length);
    }

    @Test void 탈이_나면_폰의_것으로_돌아가고_다시_고르면_풀린다() throws IOException {
        for (GpuDriver.Why why : GpuDriver.Why.values()) {
            driver().choose("radv");
            assertEquals(GpuDriver.Choice.RADV, driver().now());
            assertTrue(driver().choose(null).startsWith("radv"));
            driver().failed(why);
            assertEquals(GpuDriver.Choice.SYSTEM, driver().now());
            assertTrue(driver().choose(null).startsWith("system"));
        }
        driver().choose("radv");
        driver().choose("system");
        assertEquals(GpuDriver.Choice.SYSTEM, driver().now());
    }

    @Test void 틀린_파일이면_폰의_것이다() throws IOException {
        for (String s : new String[] {"", " ", "other", "radv ", "radv x y"}) {
            Files.write(new File(dir, "gpu-driver").toPath(), s.getBytes());
            assertEquals(s.equals("radv ") ? GpuDriver.Choice.RADV : GpuDriver.Choice.SYSTEM, driver().now(), s);
            driver().choose(null);
        }
    }
}
