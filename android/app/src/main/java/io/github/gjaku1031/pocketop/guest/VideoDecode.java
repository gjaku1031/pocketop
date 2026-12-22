package io.github.gjaku1031.pocketop.guest;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import io.github.gjaku1031.pocketop.capability.Gpu;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 우분투의 영상을 폰의 하드웨어 해독기로 푸는 부품 (ADR-0085): 우분투 프로그램이 여는 VA-API 드라이버와, 앱이 띄우는 데몬.
 * 부품은 판마다의 폴더에 놓고 놓은 뒤에는 고치지 않는다: 도는 데스크톱이 쥔 파일을 건드리지 않고 새 판을 깔 수 있다.
 * 옛 판은 데스크톱을 띄우기 직전에 지운다 ({@link #tidy}). 언제 받는지는 {@link VideoDecodeAfterInstall}, 데몬은 {@code gui.DesktopVideo}
 */
public final class VideoDecode {
    /** 부품을 두는 게스트 폴더 (rootfs 기준). 이 밖에는 아무것도 놓지 않는다 */
    static final String DIR = "usr/local/lib/pocketop-video";
    private static final String DRIVER = "termuxva_drv_video.so", DAEMON = "termux-va";
    /**
     * 데몬이 여는 소켓. 폴더는 앱만 들어가고 게스트에는 /run/pocketop 으로 보인다 ({@link LinuxRuntime#guestRun}).
     * 이름에 {@code .sock} 이 있어야 한다: 없으면 데몬은 폴더를 달라는 뜻으로 읽고 그 안에 제 이름으로 연다
     */
    private static final String SOCKET = "video-decode.sock";

    private VideoDecode() { }

    /**
     * 켜져 있고 이 폰에서 되는지. 스위치는 메인 프로세스가 바꾸고 데스크톱은 {@code :wayland} 가 띄우므로 파일이 바뀌었으면 다시 읽는다.
     *
     * @param c 아무 Context
     * @return 켜져 있으면 true. 확인하지 않은 기기에서는 값과 상관없이 false
     */
    @SuppressWarnings("deprecation")
    public static boolean on(Context c) {
        SharedPreferences p = c.getSharedPreferences("pocketop", Context.MODE_MULTI_PROCESS);
        return Gpu.videoDecode() && "on".equals(p.getString(PocketopSettings.VIDEO_DECODE, "off"));
    }

    /** 이 판을 푸는 동안의 자리 */
    private static File fresh(File root) { return new File(root, DIR + "/." + GuestManifest.VIDEO_DECODE.name + ".new"); }

    static File folder(File root) { return new File(root, DIR + "/" + GuestManifest.VIDEO_DECODE.name); }

    /**
     * 데몬 프로그램. 안드로이드의 프로그램이라 게스트의 로더를 거치지 않고 바로 띄운다.
     *
     * @param root rootfs
     * @return 이 판의 데몬의 폰 쪽 경로 (없을 수 있다: {@link #installed})
     */
    static File daemon(File root) { return new File(folder(root), DAEMON); }

    /** @return 데몬이 듣고 드라이버가 붙는 소켓의 폰 쪽 자리 */
    public static File socket() { return LinuxRuntime.guestRun(SOCKET); }

    /**
     * 데몬을 띄우는 명령. 드라이버에 주는 주소({@link #environment})와 여기서 함께 정한다: 어긋나면 영상은 조용히 늘 CPU 로 풀린다.
     *
     * @param root rootfs
     * @return 안드로이드에서 바로 띄울 인자들
     */
    public static List<String> command(File root) { return List.of(daemon(root).getPath(), "-t", "--sock", socket().getPath()); }

    /**
     * @param argv 프로세스의 인자들
     * @return 우리가 띄운 데몬이다 (어느 판이든)
     */
    public static boolean isDaemon(List<String> argv) {
        return !argv.isEmpty() && argv.get(0).contains("/" + DIR + "/") && argv.get(0).endsWith("/" + DAEMON);
    }

    /**
     * 이 앱이 바라는 판의 부품이 깔려 있는지. 폴더는 다 놓은 뒤에 이름을 얻으므로 있으면 온전하다.
     *
     * @param root rootfs
     * @return 깔려 있으면 true
     */
    public static boolean installed(File root) { return daemon(root).isFile() && new File(folder(root), DRIVER).isFile(); }

    /** @return 어느 판이든 놓은 것이 남아 있다 */
    static boolean present(File root) { return new File(root, DIR).exists(); }

    /**
     * 받은 zip 을 이 판의 폴더에 놓는다. 옆에 다 푼 뒤 이름을 바꾸므로 끊겨도 반쯤 놓인 판을 쓰지 않는다.
     *
     * @param zip  sha256 을 확인한 {@link GuestManifest#VIDEO_DECODE}
     * @param root rootfs
     * @throws IOException 풀지 못했거나, 드라이버나 데몬이 없는 zip 이다
     */
    static void install(File zip, File root) throws IOException {
        File to = folder(root), fresh = fresh(root);
        Trees.removeTree(fresh);
        try {
            unpack(zip, fresh);
            Trees.removeTree(to);
            if (!fresh.renameTo(to)) throw new IOException("넣지 못함: " + to);
        } finally {
            Trees.removeTree(fresh);   // 이름을 얻었으면 이미 없다
        }
    }

    private static void unpack(File zip, File fresh) throws IOException {
        GuestInstall.mkdirs(fresh);
        try (ZipInputStream z = new ZipInputStream(new FileInputStream(zip))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                if (e.isDirectory()) continue;
                File f = new File(fresh, TarExtract.clean(e.getName()));
                GuestInstall.mkdirs(f.getParentFile());
                try (OutputStream out = new FileOutputStream(f)) {
                    byte[] buf = new byte[1 << 16];
                    for (int n; (n = z.read(buf)) > 0; ) out.write(buf, 0, n);
                }
            }
        }
        for (String need : new String[]{DRIVER, DAEMON}) {
            File f = new File(fresh, need);
            if (!f.isFile() || !f.setExecutable(true, false)) throw new IOException("영상 해독 부품에 없음: " + need);
        }
    }

    /** {@link #desktopState} 의 값: 도는 데스크톱이 부품을 쓴다 */
    public static final String IN_USE = "on";

    private static File stateFile(File files) { return new File(files, "gui/video-decode.state"); }

    /**
     * 도는 데스크톱과 데몬의 형편을 적는다·지운다. 데몬은 {@code :wayland} 가 지키고 상태는 메인 프로세스가 보이므로 파일로 전한다.
     *
     * @param files 앱의 files 폴더
     * @param state {@link #IN_USE}, 데몬이 뜨자마자 죽기를 거듭하면 마지막 끝 코드, 데스크톱이 없거나 부품 없이 떴으면 null
     */
    public static void desktopState(File files, String state) {
        File f = stateFile(files);
        if (state == null) {
            f.delete();
            return;
        }
        try (OutputStream out = new FileOutputStream(f)) {
            out.write(state.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w("PocketopGuestInstall", "영상 해독 데몬의 상태를 적지 못함", e);
        }
    }

    /**
     * @param files 앱의 files 폴더
     * @return {@link #desktopState(File, String)} 로 적힌 것, 없으면 null
     */
    static String desktopState(File files) {
        try {
            return new String(Files.readAllBytes(stateFile(files).toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    /** @return 도는 데스크톱의 형편을 마지막으로 적은 때 (밀리초): 데스크톱이 새로 뜨면 달라진다. 없으면 0 */
    static long desktopStateAt(File files) { return stateFile(files).lastModified(); }

    /**
     * 켰지만 지금 하드웨어로 풀지 못하는 이유나 진행.
     *
     * @param text     사용자 글
     * @param checking 데몬에 이어지는지 확인하는 중이라 되는지 안 되는지 아직 모른다
     */
    public record Note(String text, boolean checking) { }

    /** 놓은 것을 모두 지운다: 끄면 남는 것이 없다 */
    static void remove(File root) throws IOException { Trees.removeTree(new File(root, DIR)); }

    /**
     * 쓰지 않는 것을 지운다. 데스크톱을 띄우기 직전에 부른다: 앞 데스크톱이 쥐고 있던 판이 여기서 풀린다.
     *
     * @param root rootfs
     * @param on   지금 켜져 있다 ({@link #on}). 꺼져 있으면 다 지우고, 켜져 있으면 옛 판만 지운다
     * @throws IOException 지우지 못했다. 쓰는 데는 상관없다
     */
    public static void tidy(File root, boolean on) throws IOException {
        if (!on) {
            if (present(root)) remove(root);
            return;
        }
        File[] all = new File(root, DIR).listFiles();
        // 이 판을 푸는 자리는 메인 프로세스가 지금 풀고 있을 수 있다. 끊겨 남은 것이면 다음에 풀 때 지운다
        if (all != null) for (File f : all) if (!f.equals(fresh(root)) && !f.equals(folder(root))) Trees.removeTree(f);
    }

    /**
     * 데스크톱의 프로그램이 드라이버를 찾는 환경 변수를 넣는다. 데몬이 없으면 드라이버는 스스로 물러나 프로그램이 CPU 로 푼다.
     *
     * @param env 데스크톱을 띄울 환경. 게스트의 경로로 적는다
     */
    public static void environment(Map<String, String> env) {
        env.put("LIBVA_DRIVERS_PATH", "/" + DIR + "/" + GuestManifest.VIDEO_DECODE.name);
        env.put("LIBVA_DRIVER_NAME", "termuxva");
        env.put("TERMUX_VA_BRIDGE", "1");
        env.put("TERMUX_VA_SOCKET", "/run/pocketop/" + SOCKET);
        env.put("TERMUX_VA_GPU_BACKEND", "kgsl");
    }
}
