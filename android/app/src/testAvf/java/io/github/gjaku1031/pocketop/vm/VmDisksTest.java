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

    // ================= 디스크의 꼴 =================

    private void formats(String json) throws IOException { Files.writeString(new File(dir, "format.json").toPath(), json); }

    private VmWhy.Kind unfit(Fresh f) {
        try {
            disks.fits(f);
            return null;
        } catch (VmWhy.Refused e) {
            return e.why.kind();
        }
    }

    @Test void 번호가_없는_디스크는_1_이고_디스크가_없으면_잃을_것도_없다() throws Exception {
        assertFalse(disks.olderThan(2));
        used(disks.home());
        assertTrue(disks.olderThan(2));
        assertFalse(disks.olderThan(1));
        assertNull(unfit(null));
    }

    @Test void 더_새_앱의_디스크나_읽지_못하는_번호면_쓰지_않는다() throws Exception {
        used(disks.system());
        used(disks.home());
        formats("{\"home.img\": " + (VmDisks.FORMAT + 1) + "}");
        assertEquals(VmWhy.Kind.DISK_NEWER, unfit(null));
        assertEquals(VmWhy.Kind.DISK_NEWER, unfit(Fresh.MISSING));
        assertEquals(VmWhy.Kind.DISK_NEWER, unfit(Fresh.SYSTEM), "홈은 그대로 남는다");
        assertNull(unfit(Fresh.ALL));
        formats("{\"home.img\": " + (VmDisks.OLDEST - 1) + "}");
        assertEquals(VmWhy.Kind.DISK_OLDER, unfit(null));
        formats("{");
        assertEquals(VmWhy.Kind.DISK_NEWER, unfit(null));
    }

    @Test void 남을_홈을_쓰지_못하면_아무것도_새로_만들지_않는다() throws Exception {
        byte[] system = used(disks.system()), home = used(disks.home());
        formats("{\"system.img\": 9, \"home.img\": 9}");
        assertThrows(VmWhy.Refused.class, () -> renew(Fresh.SYSTEM));
        assertArrayEquals(system, Files.readAllBytes(disks.system().toPath()));
        assertArrayEquals(home, Files.readAllBytes(disks.home().toPath()));
    }

    /** 어디서 끊겨도 있는 디스크의 번호는 맞다: 옛 디스크를 새것으로 적거나 새 디스크를 옛것으로 적지 않는다 */
    @Test void 새로_만든_디스크의_번호는_어디서_끊겨도_맞다() throws Exception {
        for (String was : new String[] {"{\"system.img\": 9, \"home.img\": 9}", "{"}) for (int cut = 0; ; cut++) {
            used(disks.system());
            used(disks.home());
            formats(was);
            int[] left = {cut};
            disks.between = () -> { if (left[0]-- == 0) throw new IllegalStateException("끊김"); };
            boolean done = true;
            try {
                renew(Fresh.ALL);
            } catch (IllegalStateException e) {
                done = false;
            }
            disks.between = () -> { };
            String at = was + " " + cut;
            for (File d : disks.all()) if (d.exists()) assertEquals(Files.readAllBytes(d.toPath())[0] == 7, disks.format(d) != VmDisks.FORMAT, at + ": " + d.getName());
            if (!done) renew(Fresh.ALL);
            assertNull(unfit(null), at);
            disks.done();
            if (done) break;
        }
    }

    /** 앱은 깔기 전에 매니페스트의 값을 읽고, 켤 때는 코드의 값을 본다 */
    @Test void 매니페스트에_적은_가장_옛_꼴이_코드와_같다() throws Exception {
        String manifest = Files.readString(new File("src/avf/AndroidManifest.xml").toPath());
        assertTrue(manifest.contains("android:name=\"io.github.gjaku1031.pocketop.OLDEST_DISK\" android:value=\"" + VmDisks.OLDEST + "\""));
    }
}
