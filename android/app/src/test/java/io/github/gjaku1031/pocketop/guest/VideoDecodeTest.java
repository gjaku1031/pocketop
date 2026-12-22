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
        assertNull(b.gi.videoDecodeNote());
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
        assertEquals(Texts.get(R.string.video_decode_busy), b.gi.videoDecodeNote());
        other.run();
        while (!b.threads.isEmpty()) b.threads.poll().run();
        b.drain();
        assertTrue(VideoDecode.installed(b.root));
        assertNull(b.gi.videoDecodeNote());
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
    }

    @Test void 데스크톱을_띄우기_전에_옛_판만_치우고_풀고_있는_새_판은_둔다() throws IOException {
        on();
        for (String d : List.of("video-decode-0", ".video-decode-9.new")) Files.createDirectories(new File(dir(), d).toPath());
        VideoDecode.tidy(b.root, true);
        assertEquals(List.of(".video-decode-9.new", GuestManifest.VIDEO_DECODE.name), java.util.Arrays.stream(dir().list()).sorted().toList());
        VideoDecode.tidy(b.root, false);
        assertFalse(dir().exists());
    }

    @Test void 데몬이_뜨자마자_죽기를_거듭하면_켠_동안_상태에_까닭이_보인다() throws IOException {
        on();
        b.videoDecode = true;
        Files.createDirectories(new File(files, "gui").toPath());
        VideoDecode.failing(files, 126);
        assertEquals(Texts.get(R.string.video_decode_failing, "126"), b.gi.videoDecodeNote());
        b.videoDecode = false;
        assertNull(b.gi.videoDecodeNote());
        b.videoDecode = true;
        VideoDecode.failing(files, null);
        assertNull(b.gi.videoDecodeNote());
    }

    @Test void 데스크톱의_환경은_놓은_폴더와_데몬의_소켓을_가리킨다() {
        Map<String, String> env = new HashMap<>();
        VideoDecode.environment(env);
        assertEquals(VideoDecode.folder(new File("/")).getPath(), env.get("LIBVA_DRIVERS_PATH"));
        assertEquals("/run/pocketop/video-decode", env.get("TERMUX_VA_SOCKET"));
    }
}
