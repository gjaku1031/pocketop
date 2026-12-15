package io.github.gjaku1031.pocketop.extension;

import android.content.Context;
import android.graphics.BitmapFactory;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.StatFs;
import android.util.Log;

import io.github.gjaku1031.pocketop.BuildConfig;
import io.github.gjaku1031.pocketop.PocketopApp;
import io.github.gjaku1031.pocketop.capability.Capabilities;
import io.github.gjaku1031.pocketop.capability.Capability;
import io.github.gjaku1031.pocketop.capability.Verdict;
import io.github.gjaku1031.pocketop.catalog.Catalog;
import io.github.gjaku1031.pocketop.catalog.Catalogs;
import io.github.gjaku1031.pocketop.guest.Backup;
import io.github.gjaku1031.pocketop.guest.Fetch;
import io.github.gjaku1031.pocketop.guest.GuestFiles;
import io.github.gjaku1031.pocketop.guest.GuestState;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.gui.GuiService;
import io.github.gjaku1031.pocketop.pacesetter.AndroidWirelessReturn;
import io.github.gjaku1031.pocketop.text.GuestLanguage;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

/** {@link Extensions} 의 폰 쪽: 게스트의 파이썬, 능력표, 깔린 우분투 */
public final class AndroidExtensionPort implements Extensions.Port {
    /** 규격 3.2 의 이름 → 능력표. 무선 디버깅은 능력이 아니라 페어링이라 따로 본다 */
    private static final Map<String, Capability> CAPABILITIES = Map.of("reference-display", Capability.MONITOR_PACING,
            "high-refresh-connect", Capability.PLUG_HZ, "key-grab", Capability.KEY_GRAB, "gpu-accel", Capability.GPU);

    private static final String RUN_TAG = "PocketopExtRun";
    private static final int LOG_CHARS = 2000;
    /** 자산을 받다 끊긴 뒤 다시 붙기까지. 거듭하면 그만큼씩 는다 */
    private static final long RETRY_MS = 2_000;

    private final Context app;
    private final Supplier<String> otherWork;
    private final Services services;
    private final Themes.Phone pocketop;

    /** @param otherWork {@link Extensions.Port#otherWork} */
    public AndroidExtensionPort(Context app, Supplier<String> otherWork, Services services, AndroidThemePhone pocketop) {
        this.app = app.getApplicationContext();
        this.otherWork = otherWork;
        this.services = services;
        this.pocketop = pocketop;
    }

    static Fit.Ubuntu ubuntu() {
        GuestState g = GuestState.read();
        return !g.stage1Done() ? Fit.Ubuntu.NONE : g.desktopUsable() ? Fit.Ubuntu.DESKTOP : Fit.Ubuntu.BASE;
    }

    /** 엔진을 부르는 명령. 환경은 규격 4.2 의 표. 나머지(확장마다 다른 것)는 엔진이 채운다 */
    static ProcessBuilder engine(List<String> args) {
        List<String> all = new ArrayList<>(args);
        all.add(0, GuestEngine.PROGRAM);
        ProcessBuilder pb = LinuxRuntime.process("/usr/bin/python3", all.toArray(new String[0]));
        Map<String, String> env = pb.environment();
        env.put("LANG", GuestLanguage.lang());   // 확장의 스크립트가 받는 언어. 엔진은 apt·dpkg 를 제 로캘로 돌린다
        phone(env);
        return pb;
    }

    /**
     * 엔진의 {@code run} 으로 확장의 프로그램 하나를 띄운다: 확장의 환경(규격 4.2)을 만드는 곳이 하나다. 끝나면 ended 에 끝 코드를 준다 (딴 스레드에서)
     *
     * @param mark 실행 표시. 엔진도 넣지만, 파이썬이 뜨는 동안에 내려도 찾을 수 있게 여기서도 넣는다
     * @param more 더할 환경 변수
     */
    static void launch(Context app, List<String> args, String mark, Actions.Screen screen, Map<String, String> more, IntConsumer ended) throws IOException {
        ProcessBuilder pb = run(args, mark, screen);
        pb.environment().putAll(more);
        // 프로그램의 출력은 엔진이 상태 폴더의 log/ 로 돌린다. 여기 남는 것은 그 전에 안 된 까닭뿐이다
        File out = File.createTempFile("ext-run-", ".out", app.getCacheDir());
        Process p;
        try {
            p = pb.redirectErrorStream(true).redirectInput(new File("/dev/null")).redirectOutput(out).start();
        } catch (IOException e) {
            Files.deleteIfExists(out.toPath());
            throw e;
        }
        new Thread(() -> {
            int code = -1;
            try {
                code = p.waitFor();
                String text = new String(Files.readAllBytes(out.toPath()), StandardCharsets.UTF_8).strip();
                if (!text.isEmpty()) Log.w(RUN_TAG, mark + ": " + text.substring(Math.max(0, text.length() - LOG_CHARS)));
                Files.deleteIfExists(out.toPath());
            } catch (IOException | InterruptedException e) {
                Log.w(RUN_TAG, mark + " 의 끝을 보지 못함", e);
            }
            ended.accept(code);
        }, "pocketop-ext-run").start();
    }

    /** 아직 띄우지 않은 {@link #launch} */
    static ProcessBuilder run(List<String> args, String mark, Actions.Screen screen) throws IOException {
        ProcessBuilder pb = engine(args);
        Map<String, String> env = pb.environment();
        env.put(MarkedProcesses.VARIABLE, mark);
        if (screen != Actions.Screen.NONE) {
            env.put("XDG_RUNTIME_DIR", "/run/pocketop");
            env.put("XDG_SESSION_TYPE", "wayland");
            env.put("WAYLAND_DISPLAY", screen == Actions.Screen.DESKTOP ? "wayland-1" : "wayland-0");
            env.put("PULSE_SERVER", "unix:/run/pocketop/pulse-native");
        }
        if (screen == Actions.Screen.DESKTOP) {
            env.put("XDG_CURRENT_DESKTOP", "KDE");
            // 데스크탑이 뜰 때마다 달라진다 (guest/assets/linux/pocketop-desktop.sh 가 적는다)
            env.put("DBUS_SESSION_BUS_ADDRESS", new String(Files.readAllBytes(LinuxRuntime.guestRun("pocketop-session-bus").toPath()), StandardCharsets.UTF_8).strip());
        }
        return pb;
    }

    /** 규격 4.2 의 환경 가운데 폰만 아는 것 */
    public static void phone(Map<String, String> env) {
        env.put("POCKETOP_APP_VERSION", BuildConfig.VERSION_NAME);
        env.put("POCKETOP_UBUNTU", ubuntu().name().toLowerCase(Locale.ROOT));
        env.put("POCKETOP_DESKTOP_UP", GuiService.desktopListening() ? "1" : "0");
    }

    @Override public Process start(List<String> args, File out) throws IOException {
        return engine(args).redirectErrorStream(true).redirectInput(new File("/dev/null")).redirectOutput(out).start();
    }

    @Override public byte[] schema() throws IOException {
        try (InputStream in = app.getAssets().open("extensions/extension-v1.schema.json")) { return GuestFiles.readAll(in); }
    }

    @Override public Fit.Device device() {
        return new Fit.Device() {
            @Override public String appVersion() { return BuildConfig.VERSION_NAME; }
            @Override public List<String> abis() { return List.of(Build.SUPPORTED_ABIS); }
            @Override public Fit.Ubuntu ubuntu() { return AndroidExtensionPort.ubuntu(); }
            @Override public boolean has(String name) {
                if (name.equals("wireless-debugging")) return AndroidWirelessReturn.paired(app);
                Capability c = CAPABILITIES.get(name);
                Verdict v = c == null ? null : Capabilities.of(app).table().get(c);
                return v != null && !v.no();   // 아직 모르는 것은 막지 않는다 (Verdict.State.MAYBE)
            }
            @Override public Set<String> builtins() { return AppFeatures.Feature.ids(); }
            @Override public boolean debug() { return BuildConfig.DEBUG; }
        };
    }

    @Override public Bundle.Images images() {
        return f -> {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            return o.outWidth < 0 ? null : new int[] {o.outWidth, o.outHeight};
        };
    }

    /** files 는 게스트에서도 같은 경로다 ({@link LinuxRuntime} 의 binds) */
    @Override public File work() { return new File(app.getFilesDir(), "ext-install"); }
    @Override public Assets.Source assets() { return (pin, to, stop) -> Fetch.download(pin, to, null, stop, RETRY_MS); }
    @Override public long free() { return new StatFs(app.getFilesDir().getPath()).getAvailableBytes(); }
    @Override public boolean listed(String id, String version, String digest) {
        return Catalogs.catalog(app).view().official().stream().anyMatch(e -> e.id.equals(id) && e.version.toString().equals(version) && e.sha256.equals(digest));
    }
    @Override public File phone() { return new File(app.getFilesDir(), PhoneRecords.DIR); }
    @Override public File guestRoot() { return LinuxRuntime.root(); }
    @Override public File guestHome() { return new File(LinuxRuntime.hostHome()); }
    @Override public String otherWork() { return otherWork.get(); }
    @Override public void writeOwnedFiles() throws IOException { LinuxRuntime.writeOwnedFiles(); }

    @Override public Runnable awake() {
        PowerManager.WakeLock w = Backup.awake(app, "extension");
        return w::release;
    }

    @Override public Runnable hold(Collection<String> ids) { return services.hold(ids); }
    @Override public Themes.Phone pocketop() { return pocketop; }
    @Override public List<String> open(Collection<String> ids) {
        return ids.stream().filter(id -> !MarkedProcesses.find(java.nio.file.Paths.get("/proc"), m -> ExtensionRun.opened(m) && ExtensionRun.ext(m).equals(id)).isEmpty()).collect(java.util.stream.Collectors.toList());
    }
    @Override public boolean broken(String id) { return services.broken().contains(id); }
    @Override public boolean carried(AppFeatures.Feature f) { return ((PocketopApp) app).features().installed(f); }
    @Override public Catalog.View catalog(boolean fresh) {
        Catalog list = Catalogs.catalog(app);
        return fresh ? list.refresh() : list.view();
    }
    @Override public void erase(AppFeatures.Feature f) { new Handler(Looper.getMainLooper()).post(() -> ((PocketopApp) app).features().usersErased(f)); }
    @Override public void removed(List<String> ids) { io.github.gjaku1031.pocketop.TileIconFiles.dropExtensions(app, ids); }
}
