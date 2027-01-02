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

    @Test void 정하지_않으면_RADV_이고_탈이_나면_폰의_것으로_돌아간다() throws IOException {
        assertEquals(GpuDriver.Choice.RADV, driver().use());
        assertTrue(driver().choose(null).startsWith("radv"));
        driver().failed(GpuDriver.Why.ENDED);
        assertEquals(GpuDriver.Choice.SYSTEM, driver().use());
        assertTrue(driver().choose(null).startsWith("system"));
    }

    @Test void 탈이_나면_폰의_것으로_돌아가고_다시_고르면_풀린다() throws IOException {
        for (GpuDriver.Why why : GpuDriver.Why.values()) {
            driver().choose("radv");
            assertEquals(GpuDriver.Choice.RADV, driver().use());
            assertTrue(driver().choose(null).startsWith("radv"));
            driver().failed(why);
            assertEquals(GpuDriver.Choice.SYSTEM, driver().now());
            assertTrue(driver().choose(null).startsWith("system"));
        }
        driver().choose("radv");
        driver().choose("system");
        assertEquals(GpuDriver.Choice.SYSTEM, driver().now());
    }

    /** 폰의 것으로 그리던 중에 골라 두기만 했다. 그러고 폰을 다시 켜거나 그 데스크탑이 죽는다 */
    @Test void 써_보지_않은_것은_탓하지_않는다() throws IOException {
        for (GpuDriver.Why why : new GpuDriver.Why[] {GpuDriver.Why.PHONE_RESTARTED, GpuDriver.Why.ENDED}) {
            driver().choose("system");
            driver().use();
            driver().choose("radv");
            driver().failed(why);
            assertTrue(driver().choose(null).startsWith("radv"), why.name());
            assertEquals(GpuDriver.Choice.RADV, driver().use());
            driver().failed(why);
            assertTrue(driver().choose(null).startsWith("system"), why.name());
        }
    }

    /** RADV 로 그리던 중에 폰의 것을 골라 두었다. 그 데스크탑이 죽어도 고른 대로다 */
    @Test void 폰의_것을_골라_두었으면_까닭을_적지_않는다() throws IOException {
        driver().choose("radv");
        driver().use();
        driver().choose("system");
        String chosen = driver().choose(null);
        driver().failed(GpuDriver.Why.ENDED);
        assertEquals(chosen, driver().choose(null));
        driver().use();
        driver().choose("radv");
        driver().failed(GpuDriver.Why.PHONE_RESTARTED);
        assertEquals(GpuDriver.Choice.RADV, driver().now());
    }

    @Test void 적을_수_없으면_폰의_것을_쓴다() throws IOException {
        driver().choose("radv");
        assertTrue(new File(dir, "gpu-driver-radv-ran").mkdir());
        assertEquals(GpuDriver.Choice.SYSTEM, driver().use());
    }

    @Test void 틀린_파일이면_폰의_것이다() throws IOException {
        for (String s : new String[] {"", " ", "other", "radv ", "radv x y"}) {
            Files.write(new File(dir, "gpu-driver").toPath(), s.getBytes());
            assertEquals(s.equals("radv ") ? GpuDriver.Choice.RADV : GpuDriver.Choice.SYSTEM, driver().now(), s);
            driver().choose(null);
        }
    }
}
