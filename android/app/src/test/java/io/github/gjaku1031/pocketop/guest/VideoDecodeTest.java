package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.guest.GuestInstall.Job;
import io.github.gjaku1031.pocketop.text.Texts;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 영상 해독 부품 (ADR-0085): 스위치를 따라 놓이고 지워지며, 도는 데스크톱의 것을 건드리지 않고, 끄면 남는 것이 없다 */
class VideoDecodeTest {
    @TempDir File files;
    private InstallBench b;

    @BeforeEach void ubuntu() throws IOException { b = new InstallBench(files); }

    @AfterEach void clean() { InstallBench.close(); }

    private File dir() { return new File(b.root, VideoDecode.DIR); }

    private static void zip(File to, String... names) throws IOException {
        Files.createDirectories(to.getParentFile().toPath());
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(to))) {
            for (String n : names) {
                out.putNextEntry(new ZipEntry(n));
                out.write(n.getBytes());
            }
        }
    }

    /** 다 받아 둔 것으로 */
    private File downloaded() throws IOException {
        File zip = Fetch.file(new File(files, "guest-dl/video-decode"), GuestManifest.VIDEO_DECODE, ".zip");
        zip(zip, "termuxva_drv_video.so", "termux-va", "NOTICE", "LICENSES/GPL-3.0.txt");
        InstallBench.fill(zip, GuestManifest.VIDEO_DECODE.size);
        return zip;
    }

    /** 뒤에서 확인할 것까지 마친 글 */
    private String note() {
        VideoDecode.Note n = b.gi.videoDecodeNote(true);
        return n == null ? null : n.text();
    }

    private void check() {
        b.gi.checksAfterStart();
        b.drain();
    }

    private void on() throws IOException {
        b.videoDecode = true;
        downloaded();
        check();
        assertTrue(VideoDecode.installed(b.root));
        b.take();
    }

    @Test void 꺼져_있으면_아무것도_받거나_놓지_않는다() {
        check();
        assertEquals(List.of(), b.events);
        assertFalse(dir().exists());
    }

    @Test void 켜면_데스크톱이_돌아도_놓고_받은_것은_지운다() throws IOException {
        b.videoDecode = true;
        b.desktopLooks = Integer.MAX_VALUE;
        File zip = downloaded();
        check();
        assertEquals(List.of("take VIDEO_DECODE", "free"), b.events);
        assertTrue(VideoDecode.installed(b.root) && VideoDecode.daemon(b.root).canExecute());
        assertFalse(zip.getParentFile().exists());
        assertNull(note());
        b.take();
        check();
        assertEquals(List.of(), b.events, "이미 있으면 다시 하지 않는다");
    }

    @Test void 끄면_폴더째_지우고_데스크톱이_돌면_다시_띄울_때까지_둔다() throws IOException {
        on();
        b.videoDecode = false;
        b.desktopLooks = 1;
        check();
        assertEquals(List.of(), b.events);
        assertTrue(dir().exists());
        check();
        assertEquals(List.of("take VIDEO_DECODE", "free"), b.events);
        assertFalse(dir().exists());
    }

    @Test void 다른_일이_돌면_그_일이_끝난_뒤에_놓는다() throws IOException {
        b.videoDecode = true;
        downloaded();
        assertTrue(b.gi.start(Job.DESKTOP_REMOVE, false));
        Runnable other = b.worker.poll();
        check();
        assertEquals(Texts.get(R.string.video_decode_busy), note());
        other.run();
        started();
        assertTrue(VideoDecode.installed(b.root));
        assertNull(note());
    }

    @Test void 줄을_기다리는_사이에_끄면_놓지_않는다() throws IOException {
        b.videoDecode = true;
        downloaded();
        b.gi.checksAfterStart();
        b.worker.poll().run();   // 다 받아 줄에 세움
        b.videoDecode = false;
        b.drain();
        assertFalse(dir().exists());
    }

    @Test void 모자란_zip_은_놓지_않는다() throws IOException {
        File zip = new File(files, "bad.zip");
        zip(zip, "termux-va");
        assertThrows(IOException.class, () -> VideoDecode.install(zip, b.root));
        assertFalse(VideoDecode.installed(b.root));
        assertFalse(VideoDecode.folder(b.root).exists());
        assertEquals(0, dir().list().length, "풀다 만 것도 남기지 않는다");
    }

    @Test void 데스크톱을_띄우기_전에_옛_판만_치우고_풀고_있는_새_판은_둔다() throws IOException {
        on();
        String fresh = "." + GuestManifest.VIDEO_DECODE.name + ".new";
        for (String d : List.of("video-decode-0", ".video-decode-0.new", fresh)) Files.createDirectories(new File(dir(), d).toPath());
        VideoDecode.tidy(b.root, true);
        assertEquals(List.of(fresh, GuestManifest.VIDEO_DECODE.name), java.util.Arrays.stream(dir().list()).sorted().toList());
        VideoDecode.tidy(b.root, false);
        assertFalse(dir().exists());
    }

    @Test void 도는_데스크톱의_데몬에_이어질_때만_된다고_한다() throws IOException {
        on();
        Files.createDirectories(new File(files, "gui").toPath());
        assertNull(note(), "데스크톱이 꺼져 있다");
        VideoDecode.desktopState(files, VideoDecode.IN_USE);
        b.listening = new File(files, ".wayland-rt/video-decode");   // 데몬은 살아 있는데 드라이버가 여는 곳이 아니다
        assertEquals(Texts.get(R.string.video_decode_no_answer), note());
        b.listening = VideoDecode.socket();
        assertNull(note());
        b.listening = null;
        VideoDecode.desktopState(files, "126");
        assertEquals(Texts.get(R.string.video_decode_failing, "126"), note());
        b.videoDecode = false;
        assertNull(note());
        b.videoDecode = true;
        VideoDecode.desktopState(files, null);
        assertNull(note());
    }

    @Test void 켜_둔_채_데스크톱을_깔면_그_일이_끝난_뒤에_놓는다() throws IOException {
        Path desktop = b.root.toPath().resolve("usr/bin/startplasma-wayland");
        Files.delete(desktop);
        b.videoDecode = true;
        check();
        assertEquals(List.of(), b.events, "데스크톱이 없으면 아직 할 일이 없다");
        assertTrue(b.gi.start(Job.DESKTOP_REMOVE, false));   // 우분투 일 아무것이나: 도는 사이에 데스크톱이 생긴다
        Runnable other = b.worker.poll();
        b.put("usr/bin/startplasma-wayland", "x");
        downloaded();
        assertEquals(Texts.get(R.string.video_decode_missing), note());
        other.run();
        started();
        assertTrue(VideoDecode.installed(b.root));
        assertNull(note());
    }

    @Test void 받는_중에_껐다_켜도_받던_것을_지우지_않고_놓는다() throws IOException {
        b.videoDecode = true;
        File zip = downloaded();
        b.gi.checksAfterStart();   // 받기가 줄에 섰다
        b.videoDecode = false;
        b.gi.videoDecodeChanged();
        while (!b.threads.isEmpty()) b.threads.poll().run();
        assertTrue(zip.isFile(), "도는 받기의 폴더를 건드리지 않는다");
        b.videoDecode = true;
        b.gi.videoDecodeChanged();
        started();
        assertTrue(VideoDecode.installed(b.root));
        assertNull(note());
    }

    @Test void 놓다_실패해도_바로_되풀이하지_않고_다른_일이_끝나면_다시_한다() throws IOException {
        b.videoDecode = true;
        File zip = downloaded();
        zip(zip, "termux-va");   // 드라이버가 없다
        InstallBench.fill(zip, GuestManifest.VIDEO_DECODE.size);
        b.gi.checksAfterStart();
        started();
        assertFalse(VideoDecode.installed(b.root));
        assertTrue(note() != null);
        downloaded();
        assertTrue(b.gi.start(Job.DESKTOP_REMOVE, false));
        started();
        assertTrue(VideoDecode.installed(b.root));
    }

    /** 뒤로 시킨 일을 걸음마다 세며 돌린다. 끝나지 않으면 진다. @return 부품 일을 시작한 수 */
    private long started() {
        for (int steps = 0; !b.threads.isEmpty() || !b.worker.isEmpty(); steps++) {
            assertTrue(steps < 50, "쉬지 않고 되풀이한다: " + b.events);
            (b.threads.isEmpty() ? b.worker : b.threads).poll().run();
        }
        return b.take().stream().filter("take VIDEO_DECODE"::equals).count();
    }

    /** 일의 기록을 쓰지 못한다 (저장 공간이 0 일 때처럼): 부품 일의 몸통에 오지도 못하고 실패한다 */
    private Path unwritable() throws IOException {
        Path record = files.toPath().resolve("guest-install.job.new");
        Files.createDirectories(record.resolve("x"));
        return record;
    }

    private static void writable(Path record) throws IOException {
        Files.delete(record.resolve("x"));
        Files.delete(record);
    }

    @Test void 기록을_쓰지_못해_실패해도_되풀이하지_않고_앱이_다시_뜨면_한다() throws IOException {
        b.videoDecode = true;
        downloaded();
        Path record = unwritable();
        b.gi.checksAfterStart();
        assertEquals(1, started());
        assertTrue(note().startsWith("영상 해독 부품을 설치하지 못함"), note());
        writable(record);
        b.restart();
        b.gi.checksAfterStart();
        assertEquals(1, started());
        assertTrue(VideoDecode.installed(b.root));
    }

    @Test void 실패한_뒤_다른_일이_끝나면_한_번만_다시_한다() throws IOException {
        b.videoDecode = true;
        downloaded();
        Path record = unwritable();
        b.oldKwin();   // KWin 도 할 일이 남아 서로 부르기 쉬운 때
        b.gi.checksAfterStart();
        started();
        assertTrue(b.gi.start(Job.DESKTOP_REMOVE, false));
        assertEquals(1, started());
        writable(record);
        assertTrue(b.gi.start(Job.DESKTOP_REMOVE, false));
        assertEquals(1, started());
        assertTrue(VideoDecode.installed(b.root));
    }

    @Test void 끈_뒤_지우지_못해도_되풀이하지_않고_스위치를_다시_만지면_한다() throws IOException {
        on();
        b.videoDecode = false;
        File kept = dir().getParentFile();   // 지우는 쪽은 제 안의 권한은 고치고 지운다: 그 위를 막는다
        assertTrue(kept.setWritable(false));
        try {
            org.junit.jupiter.api.Assumptions.assumeFalse(kept.canWrite(), "root 로 돌면 막을 수 없다");
            b.gi.videoDecodeChanged();
            assertEquals(1, started());
            assertTrue(dir().exists());
            assertTrue(b.work.failed() != null, "설정에 실패가 보인다");
        } finally {
            kept.setWritable(true);
        }
        b.gi.videoDecodeChanged();
        assertEquals(1, started());
        assertFalse(dir().exists());
    }

    @Test void 실패하는_일이_도는_동안_스위치를_만졌으면_그_뜻대로_한_번_더_본다() throws IOException {
        b.videoDecode = true;
        downloaded();
        Path record = unwritable();
        b.gi.checksAfterStart();
        b.worker.poll().run();   // 받았고 일이 줄에 섰다
        b.gi.videoDecodeChanged();
        while (!b.threads.isEmpty()) b.threads.poll().run();
        Runnable failing = b.worker.poll();
        b.worker.poll().run();   // 다시 만진 것의 확인: 줄이 차 있다
        failing.run();
        writable(record);
        started();
        assertTrue(VideoDecode.installed(b.root));
    }

    @Test void 화면은_기다리지_않고_답이_오기_전에는_확인하는_중이라고_한다() throws IOException {
        on();
        Files.createDirectories(new File(files, "gui").toPath());
        VideoDecode.desktopState(files, VideoDecode.IN_USE);
        File state = new File(files, "gui/video-decode.state");
        assertTrue(state.setLastModified(1_000_000));
        int[] told = {0};
        b.gi.addListener(() -> told[0]++);
        b.listening = VideoDecode.socket();
        assertTrue(b.gi.videoDecodeNote().checking());
        assertEquals(Texts.get(R.string.video_decode_checking), b.gi.videoDecodeNote().text());
        assertEquals(1, b.threads.size(), "한 번에 하나만 묻는다");
        b.threads.poll().run();
        assertEquals(1, told[0], "답이 왔다고 알린다");
        assertNull(b.gi.videoDecodeNote());
        assertTrue(b.threads.isEmpty(), "방금 안 답은 다시 묻지 않는다");
        b.listening = null;
        b.clock += VideoDecodeLink.FRESH_MS;
        b.gi.videoDecodeNote();
        b.threads.poll().run();
        assertEquals(2, told[0]);
        assertEquals(new VideoDecode.Note(Texts.get(R.string.video_decode_no_answer), false), b.gi.videoDecodeNote());
        assertTrue(state.setLastModified(2_000_000));
        assertTrue(b.gi.videoDecodeNote().checking(), "새로 뜬 데스크톱에 앞의 답을 쓰지 않는다");
    }

    @Test void 데몬이_멈춰_이어지기가_돌아오지_않아도_기한_뒤에_답한다() throws IOException {
        on();
        Files.createDirectories(new File(files, "gui").toPath());
        VideoDecode.desktopState(files, VideoDecode.IN_USE);
        b.linkHangs = true;
        assertEquals(Texts.get(R.string.video_decode_no_answer), org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(20), this::note));
    }

    @Test void 드라이버는_데몬이_듣는_그_소켓을_연다() {
        Map<String, String> env = new HashMap<>();
        VideoDecode.environment(env);
        List<String> command = VideoDecode.command(b.root);
        String listens = command.get(command.indexOf("--sock") + 1), opens = env.get("TERMUX_VA_SOCKET");
        assertTrue(opens.startsWith("/run/pocketop/"));
        assertEquals(LinuxRuntime.guestRun(opens.substring("/run/pocketop/".length())).getPath(), listens);
        assertTrue(listens.endsWith(".sock"), "아니면 데몬은 폴더로 읽고 그 안에 연다");
        assertTrue(VideoDecode.isDaemon(command));
    }

    /** 진짜 데몬과 드라이버로 보는 시험(link-test.sh)이 읽는 파일이 앱이 만드는 것과 같은지: 다르면 그 시험은 앱을 보지 않는 것이다 */
    @Test void 이어_보는_시험의_인자와_환경이_앱의_것과_같다() throws IOException {
        List<String> want = new java.util.ArrayList<>();
        for (String a : VideoDecode.command(b.root))
            want.add("exec " + a.replace(b.root.getPath(), "@ROOT@").replace(LinuxRuntime.guestRun("x").getParent(), "@RUN@"));
        Map<String, String> env = new java.util.TreeMap<>();
        VideoDecode.environment(env);
        env.forEach((k, v) -> want.add("env " + k + "=" + v));
        Path f = Path.of("../../tools/video-decode-test/app-launch.txt");
        assertEquals(want, Files.readAllLines(f).stream().filter(l -> !l.startsWith("#")).toList());
    }
}
