package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 앱이 게스트 밖에서 glibc 짝을 바로잡는 길 (ADR-0004): 판이 다른 ld.so 와 libc 를 함께 두면 모든 프로그램이 죽어
 * 게스트의 pocketop-glibc-patch 가 돌 수 없다. 게스트 쪽은 tools/rootfs/glibc-pair-test.sh 가 같은 자리를 본다.
 */
class GlibcPatchTest {
    @TempDir Path root;

    private static final String LD = GlibcPatch.FILES[0], LIBC = GlibcPatch.FILES[1];

    /**
     * aarch64 ELF 꼴의 작은 파일: 규칙이 고치는 자리(mov x8,#99 … svc)와, miss 면 규칙이 못 알아보는 같은 뜻의 꼴(mov w8,#99 … svc)도.
     * 판 글자는 코드 밖에 glibc 처럼 둔다.
     */
    private static byte[] elf(String version, boolean miss) {
        int[] ok = {0xd2800c68, 0xd503201f, 0xd4000001, 0xd65f03c0, 0xd28024a8, 0xd4000001, 0xd65f03c0};
        int[] bad = {0x52800c68, 0xd503201f, 0xd4000001, 0xd65f03c0};
        int words = ok.length + (miss ? bad.length : 0);
        byte[] tail = ("\0GNU C Library (Ubuntu GLIBC " + version + ") stable release version 2.43.\0").getBytes(StandardCharsets.US_ASCII);
        ByteBuffer b = ByteBuffer.allocate(120 + words * 4 + tail.length).order(ByteOrder.LITTLE_ENDIAN);
        b.put(new byte[]{0x7f, 'E', 'L', 'F', 2, 1});
        b.putShort(18, (short) 183).putLong(32, 64).putShort(54, (short) 56).putShort(56, (short) 1);
        b.position(64);
        b.putInt(1).putInt(5).putLong(120).putLong(0).putLong(0).putLong(words * 4L).putLong(words * 4L).putLong(4);
        for (int w : ok) b.putInt(w);
        if (miss) for (int w : bad) b.putInt(w);
        b.put(tail);
        return b.array();
    }

    private static byte[] patched(String version) {
        byte[] d = elf(version, false);
        GlibcPatch.patch(d);
        return d;
    }

    private void put(String rel, byte[] data) throws IOException {
        Files.createDirectories(root.resolve(rel).getParent());
        Files.write(root.resolve(rel), data);
    }

    private byte[] get(String rel) throws IOException { return Files.readAllBytes(root.resolve(rel)); }

    private boolean has(String rel) { return Files.exists(root.resolve(rel)); }

    @Test void 판_글자를_읽는다() {
        assertEquals("Ubuntu GLIBC 2.43-2ubuntu2.8 2.43", GlibcPatch.version(elf("2.43-2ubuntu2.8", false)));
        byte[] ld = "x\0ld.so (Ubuntu GLIBC 2.43-2ubuntu2.8) stable release version 2.43, by Roland\0".getBytes(StandardCharsets.US_ASCII);
        assertEquals("Ubuntu GLIBC 2.43-2ubuntu2.8 2.43", GlibcPatch.version(ld));
        assertNull(GlibcPatch.version("stable release version 2.43".getBytes(StandardCharsets.US_ASCII)));
    }

    @Test void 규칙이_못_고친_자리를_찾는다() {
        assertTrue(GlibcPatch.residual(patched("a")).isEmpty());
        byte[] miss = elf("a", true);
        GlibcPatch.patch(miss);
        assertEquals(1, GlibcPatch.residual(miss).size());
    }

    @Test void 표시가_있으면_끊긴_바꿔_넣기를_마저_한다() throws IOException {
        put(LD, patched("2.8"));
        put(LIBC, patched("2.3"));
        put(LIBC + GlibcPatch.PAIR, patched("2.8"));
        put(GlibcPatch.SWAP_MARK, ("/" + LD + "\n/" + LIBC + "\n").getBytes(StandardCharsets.UTF_8));
        assertTrue(GlibcPatch.recover(root.toFile()));
        assertArrayEquals(patched("2.8"), get(LIBC));
        assertFalse(has(LIBC + GlibcPatch.PAIR));
        assertFalse(has(GlibcPatch.SWAP_MARK));
    }

    @Test void 표시와_임시_파일_둘이면_둘_다_옮긴다() throws IOException {
        put(LD, patched("2.3"));
        put(LIBC, patched("2.3"));
        put(LD + GlibcPatch.PAIR, patched("2.8"));
        put(LIBC + GlibcPatch.PAIR, patched("2.8"));
        put(GlibcPatch.SWAP_MARK, new byte[0]);
        assertTrue(GlibcPatch.recover(root.toFile()));
        assertArrayEquals(patched("2.8"), get(LD));
        assertArrayEquals(patched("2.8"), get(LIBC));
        assertFalse(has(GlibcPatch.SWAP_MARK));
    }

    @Test void 옮긴_뒤의_짝의_판이_다르면_옮기지_않고_버린다() throws IOException {
        // 게스트와 겹쳐 libc 의 새 파일 하나만 남은 꼴: 옮기면 ld 2.3 + libc 2.8 이 된다
        put(LD, patched("2.3"));
        put(LIBC, patched("2.3"));
        put(LIBC + GlibcPatch.PAIR, patched("2.8"));
        put(GlibcPatch.SWAP_MARK, new byte[0]);
        assertFalse(GlibcPatch.recover(root.toFile()));
        assertArrayEquals(patched("2.3"), get(LIBC));
        assertFalse(has(LIBC + GlibcPatch.PAIR));
        assertFalse(has(GlibcPatch.SWAP_MARK));
    }

    @Test void 게스트가_잠금을_쥐고_있으면_건너뛴다() throws Exception {
        // 게스트의 pocketop-glibc-patch 처럼 다른 프로세스가 fcntl 잠금을 쥔다 (같은 JVM 의 잠금은 프로세스 사이 잠금을 흉내 내지 못한다)
        put(LD, patched("2.8"));
        put(LIBC, patched("2.3"));
        put(LD + ".distrib", elf("2.8", false));
        put(LIBC + ".distrib", elf("2.8", false));
        Files.createDirectories(root.resolve(GlibcPatch.SWAP_LOCK).getParent());
        Path held = root.resolve("held");
        Process p;
        try {
            p = new ProcessBuilder("python3", "-c",
                    "import fcntl, sys, time; f = open(sys.argv[1], 'w'); fcntl.lockf(f, fcntl.LOCK_EX); open(sys.argv[2], 'w').close(); time.sleep(5)",
                    root.resolve(GlibcPatch.SWAP_LOCK).toString(), held.toString()).start();
        } catch (IOException e) {
            Assumptions.assumeTrue(false, "python3 이 없다");
            return;
        }
        try {
            for (int i = 0; i < 100 && !Files.exists(held); i++) Thread.sleep(50);
            Assumptions.assumeTrue(Files.exists(held), "잠금을 쥐는 프로세스가 뜨지 않았다");
            assertEquals(0, GlibcPatch.check(root.toFile()));
            assertArrayEquals(patched("2.3"), get(LIBC), "게스트가 바꾸는 중에는 건드리지 않는다");
        } finally {
            p.destroy();
            p.waitFor();
        }
        // 잠금이 풀리면 바로잡는다
        GlibcPatch.check(root.toFile());
        assertArrayEquals(patched("2.8"), get(LIBC));
    }

    @Test void 메인_스레드에서는_잠금을_기다리지_않고_뒷_스레드에_넘긴다() throws Exception {
        // 리뷰 권고: 기다림(최대 1초)이 폰 터미널을 여는 UI 스레드에서 돌면 화면이 멈춘다
        put(LD, patched("2.8"));
        put(LIBC, patched("2.3"));
        put(LD + ".distrib", elf("2.8", false));
        put(LIBC + ".distrib", elf("2.8", false));
        Files.createDirectories(root.resolve(GlibcPatch.SWAP_LOCK).getParent());
        Path held = root.resolve("held");
        Process p;
        try {
            p = new ProcessBuilder("python3", "-c",
                    "import fcntl, sys, time; f = open(sys.argv[1], 'w'); fcntl.lockf(f, fcntl.LOCK_EX); open(sys.argv[2], 'w').close(); time.sleep(5)",
                    root.resolve(GlibcPatch.SWAP_LOCK).toString(), held.toString()).start();
        } catch (IOException e) {
            Assumptions.assumeTrue(false, "python3 이 없다");
            return;
        }
        java.util.List<Runnable> later = new java.util.ArrayList<>();
        try {
            for (int i = 0; i < 100 && !Files.exists(held); i++) Thread.sleep(50);
            Assumptions.assumeTrue(Files.exists(held), "잠금을 쥐는 프로세스가 뜨지 않았다");
            long start = System.nanoTime();
            assertEquals(0, GlibcPatch.check(root.toFile(), true, later::add));
            assertTrue(System.nanoTime() - start < 500_000_000L, "기다리지 않는다");
            assertEquals(1, later.size(), "뒷 스레드에 넘김");
            assertArrayEquals(patched("2.3"), get(LIBC), "게스트가 바꾸는 중에는 건드리지 않는다");
        } finally {
            p.destroy();
            p.waitFor();
        }
        // 뒷 스레드가 잠금이 풀린 뒤 바로잡는다
        later.get(0).run();
        assertArrayEquals(patched("2.8"), get(LIBC));
    }

    @Test void 표시가_없으면_임시_파일은_쓰다_만_것이라_지운다() throws IOException {
        put(LIBC, patched("2.3"));
        put(LIBC + GlibcPatch.PAIR, new byte[10]);
        assertFalse(GlibcPatch.recover(root.toFile()));
        assertFalse(has(LIBC + GlibcPatch.PAIR));
        assertArrayEquals(patched("2.3"), get(LIBC));
    }

    @Test void 섞인_짝을_원본으로_바로잡는다() throws IOException {
        put(LD, patched("2.8"));
        put(LIBC, patched("2.3"));
        put(LD + ".distrib", elf("2.8", false));
        put(LIBC + ".distrib", elf("2.8", false));
        assertTrue(GlibcPatch.repairMixed(root.toFile()));
        assertArrayEquals(patched("2.8"), get(LD));
        assertArrayEquals(patched("2.8"), get(LIBC));
        assertFalse(has(GlibcPatch.SWAP_MARK));
        assertFalse(has(LIBC + GlibcPatch.PAIR));
    }

    @Test void 원본도_못_고치면_섞인_짝을_그대로_둔다() throws IOException {
        put(LD, patched("2.8"));
        put(LIBC, patched("2.3"));
        put(LD + ".distrib", elf("2.8", false));
        put(LIBC + ".distrib", elf("2.8", true));
        assertFalse(GlibcPatch.repairMixed(root.toFile()));
        assertArrayEquals(patched("2.3"), get(LIBC));
    }

    @Test void 원본이_없거나_판이_다르면_그대로_둔다() throws IOException {
        put(LD, patched("2.8"));
        put(LIBC, patched("2.3"));
        assertFalse(GlibcPatch.repairMixed(root.toFile()));
        put(LD + ".distrib", elf("2.8", false));
        put(LIBC + ".distrib", elf("2.9", false));
        assertFalse(GlibcPatch.repairMixed(root.toFile()));
        assertArrayEquals(patched("2.3"), get(LIBC));
    }

    @Test void 짝이_맞으면_아무것도_하지_않는다() throws IOException {
        put(LD, patched("2.8"));
        put(LIBC, patched("2.8"));
        put(LD + ".distrib", elf("2.9", false));
        put(LIBC + ".distrib", elf("2.9", false));
        assertFalse(GlibcPatch.repairMixed(root.toFile()));
        assertArrayEquals(patched("2.8"), get(LIBC));
        assertEquals(0, GlibcPatch.check(root.toFile()));
    }

    @Test void 우분투가_없어도_넘어간다() {
        assertEquals(0, GlibcPatch.check(root.toFile()));
    }
}
