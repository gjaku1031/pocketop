package io.github.gjaku1031.pocketop.extension;

import android.content.Context;
import android.graphics.BitmapFactory;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;

import io.github.gjaku1031.pocketop.BuildConfig;
import io.github.gjaku1031.pocketop.DeckApp;
import io.github.gjaku1031.pocketop.capability.Capabilities;
import io.github.gjaku1031.pocketop.capability.Capability;
import io.github.gjaku1031.pocketop.capability.Verdict;
import io.github.gjaku1031.pocketop.guest.Backup;
import io.github.gjaku1031.pocketop.guest.GuestFiles;
import io.github.gjaku1031.pocketop.guest.GuestState;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.gui.GuiService;
import io.github.gjaku1031.pocketop.pacesetter.AndroidWirelessReturn;
import io.github.gjaku1031.pocketop.text.GuestLanguage;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** {@link Extensions} 의 폰 쪽: 게스트의 파이썬, 능력표, 깔린 우분투 */
public final class AndroidExtensionPort implements Extensions.Port {
    /** 규격 3.2 의 이름 → 능력표. 무선 디버깅은 능력이 아니라 페어링이라 따로 본다 */
    private static final Map<String, Capability> CAPABILITIES = Map.of("reference-display", Capability.MONITOR_PACING,
            "high-refresh-connect", Capability.PLUG_HZ, "key-grab", Capability.KEY_GRAB, "gpu-accel", Capability.GPU);

    private final Context app;
    private final Supplier<String> otherWork;
    private final Services services;

    /** @param otherWork {@link Extensions.Port#otherWork} */
    public AndroidExtensionPort(Context app, Supplier<String> otherWork, Services services) {
        this.app = app.getApplicationContext();
        this.otherWork = otherWork;
        this.services = services;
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
    @Override public boolean broken(String id) { return services.broken().contains(id); }
    @Override public boolean carried(AppFeatures.Feature f) { return ((DeckApp) app).features().installed(f); }
    @Override public void erase(AppFeatures.Feature f) { new Handler(Looper.getMainLooper()).post(() -> ((DeckApp) app).features().usersErased(f)); }
}
