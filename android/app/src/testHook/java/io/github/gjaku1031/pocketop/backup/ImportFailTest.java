package io.github.gjaku1031.pocketop.backup;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.ImportSwap;
import io.github.gjaku1031.pocketop.text.TestTexts;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

/** 안 된 가져오기: 풀던 수 GB 를 남기지 않고, 쓰던 우분투는 건드리지 않고, 까닭을 바로 말한다 */
class ImportFailTest {
    private static final int SIZE = 4 << 20;

    @TempDir File files;

    @BeforeEach void korean() { TestTexts.use("ko"); }

    private void put(String rel) throws IOException {
        File f = new File(files, rel);
        Files.createDirectories(f.getParentFile().toPath());
        Files.writeString(f.toPath(), rel);
    }

    /** 앱 파일 하나와 우분투의 4MiB 파일 하나가 든 백업 tar */
    private static byte[] tar() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Backup.Writer w = new Backup.Writer(out, BackupWriterTest.JVM);
        w.bytes("files/moonlight/client.key", "키".getBytes(StandardCharsets.UTF_8), 0);
        w.bytes("linuxfs/big", new byte[SIZE], 0);
        w.finish();
        return out.toByteArray();
    }

    /** 가져오기가 하는 대로 import/ 에 풀다 실패한다 */
    private String fail(byte[] tar, Backup.GuestSink sink) {
        File stage = new File(files, ImportSwap.STAGE);
        return assertThrows(ShownFailure.class, () -> Backup.orClear(new File(files, ImportSwap.STAGE), () -> ImportSwap.trash(files), () -> {
            assertTrue(stage.mkdirs());
            try {
                Backup.unpack(new ByteArrayInputStream(tar), stage, sink, t -> { });
            } finally {
                assertTrue(new File(stage, "files/moonlight/client.key").isFile(), "치우기 전에는 풀던 것이 있다");
            }
            return null;
        })).getMessage();
    }

    private static GuestTar.Command script(String body) { return args -> new ProcessBuilder("bash", "-c", body); }

    private Backup.GuestSink tar(GuestTar.Command cmd) { return GuestTar.extractor(new File(files, ImportSwap.STAGE), new File(files, "x.log"), cmd); }

    @Test void 풀던_tar_가_자리가_없어_죽으면_그_까닭을_말하고_풀던_것을_치운다() throws IOException {
        put("linuxfs/home/ubuntu/work.txt");
        put("linuxfs.old/home/ubuntu/work.txt");
        String why = fail(tar(), tar(script("head -c 4096 > /dev/null; echo 'tar: big: No space left on device'; exit 1")));
        assertEquals("우분투를 풀 수 없습니다: 폰 저장 공간이 부족합니다", why);
        assertFalse(new File(files, ImportSwap.STAGE).exists());
        assertTrue(new File(files, "linuxfs/home/ubuntu/work.txt").isFile());
        assertTrue(new File(files, "linuxfs.old/home/ubuntu/work.txt").isFile(), "되돌리지 못한 예전 우분투일 수 있다");
    }

    @Test void 로그도_못_쓸_만큼_꽉_찼으면_남은_자리로_까닭을_안다() throws IOException {
        long[] free = {0};
        Backup.GuestSink sink = GuestTar.extractor(new File(files, ImportSwap.STAGE), new File(files, "x.log"), script("head -c 4096 > /dev/null; exit 1"), () -> free[0]);
        assertEquals("우분투를 풀 수 없습니다: 폰 저장 공간이 부족합니다", fail(tar(), sink));
        free[0] = 1L << 30;
        assertTrue(fail(tar(), sink).startsWith("우분투를 풀 수 없습니다: tar 종료 코드 1"));
    }

    @Test void 다른_까닭으로_죽은_tar_는_끝_코드를_말한다() throws IOException {
        assertTrue(fail(tar(), tar(script("head -c 4096 > /dev/null; exit 3"))).startsWith("우분투를 풀 수 없습니다: tar 종료 코드 3"));
    }

    @Test void 잘린_백업이면_tar_를_끝낸_뒤에_치운다() throws IOException {
        boolean[] stopped = {false};
        String why = fail(Arrays.copyOf(tar(), SIZE / 2), new Backup.GuestSink() {
            @Override public OutputStream begin() { return new ByteArrayOutputStream(); }
            @Override public void end() { throw new AssertionError("끝까지 넘기지 않았다"); }
            @Override public void stop() {
                assertTrue(new File(files, ImportSwap.STAGE).exists(), "tar 가 살아 있는 동안에는 치우지 않는다");
                stopped[0] = true;
            }
        });
        assertEquals("백업 파일이 잘림", why);
        assertTrue(stopped[0]);
        assertFalse(new File(files, ImportSwap.STAGE).exists());
    }

    @Test void 입력을_기다리는_tar_를_끝낸다() throws Exception {
        File pid = new File(files, "pid");
        Backup.GuestSink sink = tar(script("echo $$ > '" + pid + "'; exec cat > /dev/null"));
        sink.stop();   // 열지 않았으면 아무 일도 없다
        sink.begin();
        while (!pid.isFile() || pid.length() == 0) Thread.sleep(10);
        File proc = new File("/proc/" + Files.readString(pid.toPath()).trim());
        assertTrue(proc.exists());
        sink.stop();
        assertFalse(proc.exists(), "기다려 거둬들인 뒤에 돌아온다");
    }

    @Test void 되돌리며_치워_둔_것도_지운다() throws IOException {
        put("linuxfs/etc/a");
        put("linuxfs.trash-failed-1/etc/a");
        assertThrows(ShownFailure.class, () -> Backup.orClear(new File(files, ImportSwap.STAGE), () -> ImportSwap.trash(files), () -> { throw new ShownFailure("남음"); }));
        assertEquals(List.of("linuxfs"), List.of(files.list()));
    }

    @Test void 됐으면_아무것도_치우지_않는다() throws IOException {
        put("import/linuxfs/a");
        assertEquals("남은 일", Backup.orClear(new File(files, ImportSwap.STAGE), () -> ImportSwap.trash(files), () -> () -> "남은 일").get());
        assertTrue(new File(files, "import/linuxfs/a").isFile(), "시험 풀기의 결과");
    }

    @Test void 빈자리가_백업_파일보다도_적을_때만_시작_전에_막는다() {
        long gb = 1L << 30;
        assertEquals("폰 저장 공간 부족: 9971 MB 이상 필요, 5120 MB 남음",
                assertThrows(ShownFailure.class, () -> Backup.needRoom(10 * gb, 5 * gb)).getMessage());
        assertDoesNotThrow(() -> Backup.needRoom(10 * gb, 10 * gb), "풀면 더 커질 테지만 얼마일지 모른다");
        assertDoesNotThrow(() -> Backup.needRoom(-1, 0), "크기를 모르는 파일");
        assertDoesNotThrow(() -> Backup.needRoom(50 << 20, 10 << 20), "작은 백업은 셈의 오차 안이다");
    }

    @Test void 앞_가져오기가_남긴_것이_있으면_빈자리를_믿지_않는다() throws IOException {
        put("linuxfs/a");
        assertFalse(ImportSwap.leftovers(files));
        for (String rel : new String[] {"import/a", "linuxfs.old/a", "linuxfs.trash-import-1/a"}) {
            put(rel);
            assertTrue(ImportSwap.leftovers(files), rel);
            io.github.gjaku1031.pocketop.guest.Trees.removeTree(new File(files, rel).getParentFile());
        }
        assertFalse(ImportSwap.leftovers(files));
    }
}
