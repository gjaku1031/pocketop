package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.vm.VmDisks.Fresh;
import io.github.gjaku1031.pocketop.vm.VmDisks.Setup;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

/** 새 디스크의 꼴 (vm/system/README.md "앱이 주는 것")과, 있던 디스크를 지키는 것 */
class VmDisksTest {
    private static final int SYSTEM = 1 << 20, HOME = 2 << 20;
    @TempDir File dir;
    private VmDisks disks;

    @BeforeEach void setUp() { disks = new VmDisks(dir, SYSTEM, HOME); }

    /** 설치가 하듯 표시를 적고 허락을 건넨다 */
    private void renew(Fresh f) throws IOException {
        if (disks.setup() == null) disks.write(new Setup(false, 0, false, false, f != Fresh.MISSING));
        disks.renew(() -> f);
    }

    private static void assertNew(File disk, int size) throws IOException {
        byte[] b = Files.readAllBytes(disk.toPath());
        assertEquals(size, b.length);
        byte[] want = Arrays.copyOf(("pocketop: new disk " + size).getBytes(StandardCharsets.US_ASCII), 4096);
        assertArrayEquals(want, Arrays.copyOfRange(b, size - 4096, size));
        for (int i = 0; i < size - 4096; i++) assertEquals(0, b[i]);
    }

    /** 쓰던 디스크: 우연히 새것이라는 글과 비슷한 것이 들어 있어도 우리는 손대지 않는다 */
    private static byte[] used(File disk) throws IOException {
        byte[] b = new byte[8192];
        Arrays.fill(b, (byte) 7);
        Files.write(disk.toPath(), b);
        return b;
    }

    @Test void 처음이면_둘_다_새것이고_한_번만_만든다() throws Exception {
        assertNull(disks.setup());
        renew(Fresh.SYSTEM);
        assertNew(disks.system(), SYSTEM);
        assertNew(disks.home(), HOME);
        assertFalse(disks.setup().replacing());
        assertFalse(disks.installed());

        byte[] formatted = used(disks.system());
        renew(Fresh.MISSING);
        assertArrayEquals(formatted, Files.readAllBytes(disks.system().toPath()), "이어서 할 때는 만들지 않는다");
        disks.done();
        assertTrue(disks.installed());
        assertNull(disks.setup());
    }

    @Test void 다시_깔아도_홈은_한_글자도_바뀌지_않는다() throws Exception {
        used(disks.system());
        byte[] home = used(disks.home());
        renew(Fresh.SYSTEM);
        assertNew(disks.system(), SYSTEM);
        assertArrayEquals(home, Files.readAllBytes(disks.home().toPath()));
    }

    @Test void 홈까지_지우라고_할_때만_홈을_새로_만든다() throws Exception {
        used(disks.system());
        used(disks.home());
        renew(Fresh.ALL);
        assertNew(disks.home(), HOME);
        assertNew(disks.system(), SYSTEM);
    }

    @Test void 앞의_것이_만들다_끊겼어도_쥐고_있던_디스크에_적지_않는다() throws Exception {
        used(disks.system());
        File held = new File(dir, "held");
        Files.createLink(held.toPath(), disks.system().toPath());
        Files.write(new File(dir, "system.img.new").toPath(), new byte[] {1, 2});
        renew(Fresh.SYSTEM);
        assertNew(disks.system(), SYSTEM);
        assertEquals(8192, held.length(), "옛 파일은 이름만 잃는다");
        assertEquals(7, Files.readAllBytes(held.toPath())[8191]);
        assertFalse(new File(dir, "system.img.new").exists());
    }

    @Test void 표시를_읽지_못하면_디스크를_새로_만들지_않는다() throws Exception {
        byte[] was = used(disks.system());
        used(disks.home());
        Files.write(new File(dir, "installing").toPath(), "{".getBytes(StandardCharsets.US_ASCII));
        renew(Fresh.MISSING);
        assertArrayEquals(was, Files.readAllBytes(disks.system().toPath()));
        assertTrue(disks.setup().paused());
        assertFalse(disks.installed());
    }

    @Test void 표시나_허락이_없으면_아무것도_만들지_않는다() throws Exception {
        assertEquals(VmWhy.Kind.UNFINISHED, assertThrows(VmWhy.Refused.class, () -> disks.renew(() -> Fresh.ALL)).why.kind());
        assertEquals(0, dir.list().length);
        byte[] system = used(disks.system()), home = used(disks.home());
        disks.write(new Setup(false, 0, false, true, true));
        assertThrows(VmWhy.Refused.class, () -> disks.renew(() -> null));
        assertArrayEquals(system, Files.readAllBytes(disks.system().toPath()));
        assertArrayEquals(home, Files.readAllBytes(disks.home().toPath()));
        assertTrue(disks.setup().old());
        assertFalse(Files.readString(new File(dir, "installing").toPath()).contains("ALL"), "허락은 디스크에 남지 않는다");
    }

    /** 표시를 쓰지 못하면 아무것도 바꾸지 않고, 바꾸다 끊기면 쓰던 것이 그대로라고 하지 않는다 */
    @Test void 디스크를_하나라도_바꿨으면_쓰던_것이_그대로라고_하지_않는다() throws Exception {
        byte[] system = used(disks.system()), home = used(disks.home());
        disks.write(new Setup(false, 0, false, true, true));
        File part = new File(dir, "installing.part");
        assertTrue(part.mkdir());
        assertThrows(IOException.class, () -> renew(Fresh.ALL));
        assertArrayEquals(system, Files.readAllBytes(disks.system().toPath()));
        assertArrayEquals(home, Files.readAllBytes(disks.home().toPath()));
        assertTrue(disks.setup().old());

        assertTrue(part.delete());
        File block = new File(dir, "home.img.new");
        assertTrue(block.mkdir() && new File(block, "x").createNewFile());   // 홈 디스크를 만들지 못한다
        assertThrows(IOException.class, () -> renew(Fresh.ALL));
        assertNew(disks.system(), SYSTEM);
        assertArrayEquals(home, Files.readAllBytes(disks.home().toPath()), "우분투를 먼저 바꾼다: 여기서 끊기면 홈은 그대로다");
        assertFalse(disks.setup().old(), "우분투는 이미 새것이다");
        assertTrue(disks.setup().replacing());
    }

    @Test void 없어지는_것은_표시가_아니라_있는_파일로_답한다() throws Exception {
        for (Fresh f : Fresh.values()) assertFalse(disks.losesHome(f) || disks.losesSystem(f));
        used(disks.home());
        disks.write(new Setup(false, 0, false, false, false));
        assertTrue(disks.losesHome(Fresh.ALL));
        assertFalse(disks.losesHome(Fresh.SYSTEM) || disks.losesSystem(Fresh.SYSTEM));
        used(disks.system());
        assertTrue(disks.losesSystem(Fresh.SYSTEM));
        assertFalse(disks.losesSystem(Fresh.MISSING) || disks.losesHome(Fresh.MISSING));
    }
}
