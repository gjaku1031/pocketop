package io.github.gjaku1031.pocketop.guest;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import io.github.gjaku1031.pocketop.BuildConfig;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup.Job;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 폰 없이 {@link GuestInstall} 의 일을 끝까지 돌려 보는 시험대. 데스크톱이 깔린 우분투를 흉내 낸 폴더 위에서, 우분투 스크립트는
 * 끝 코드만 내는 셸로, 데스크톱을 붙잡는 쪽과 망·시계는 가짜로 돈다. 일어난 차례는 {@link #events} 에 쌓인다.
 * 일의 스레드는 {@link #worker} 에 쌓였다가 {@link #drain} 에서 돈다
 */
final class InstallBench implements InstallPort, GuestInstall.DesktopGate {
    static final String KWIN = "pocketop-kwin-install", WINE = "pocketop-wine-install", SETUP = "pocketop-guest-setup";
    /** 해 본 수의 열쇠 (앱의 판마다) */
    static final String TRIES = "tries-" + BuildConfig.VERSION_CODE;
    static final String OLD_DRIVER = "DD-Turnip-v1.4.0";
    private static final String KWIN_PACK = "4:" + KwinUpdate.PACK, KWIN_FIXED = "4:" + KwinUpdate.FIXED;

    final File files, root;
    /** 일어난 차례. 설치 일이 도는 동안(active) 일어난 것은 끝에 " *" 가 붙는다 */
    final List<String> events = new ArrayList<>();
    final ArrayDeque<Runnable> worker = new ArrayDeque<>();
    /** 새 스레드로 시킨 일 (이름은 events 에) */
    final ArrayDeque<Runnable> threads = new ArrayDeque<>();
    /** 뒤로 미룬 일 */
    final ArrayDeque<Runnable> later = new ArrayDeque<>();
    /** 스크립트마다의 끝 코드. 없으면 0 */
    final Map<String, Integer> codes = new HashMap<>();
    /** 스크립트가 도는 때 할 일 */
    final Map<String, Runnable> during = new HashMap<>();
    /** 저장소 이름 → 값들. 프로세스가 죽어도 남는다 ({@link #restart}) */
    final Map<String, Map<String, Object>> stores = new HashMap<>();
    boolean online = true, metered;
    /** 영상 하드웨어 해독이 켜져 있다 */
    boolean videoDecode;
    /** 이어지는 소켓. 없으면 null */
    File listening;
    /** 소켓에 잇기가 돌아오지 않는다: 듣는 쪽이 멈췄다 */
    boolean linkHangs;
    /** 데스크톱이 돌고 있다고 답할 남은 횟수 */
    int desktopLooks;
    long clock, slept, laterMs;
    /** 일을 쌓지 않고 그 자리에서 돌린다 */
    boolean inline;

    GuestWork work;
    GuestInstall gi;
    private boolean kwinFixed = true, hangover = true;

    private final Context app = new ContextWrapper(null) {
        @Override public File getFilesDir() { return files; }
        @Override public Context getApplicationContext() { return this; }
        @Override public SharedPreferences getSharedPreferences(String name, int mode) { return prefs(stores.computeIfAbsent(name, n -> new HashMap<>())); }
    };

    /** 다 맞춰진 데스크톱이 깔린 우분투로 시작한다 */
    InstallBench(File files) throws IOException {
        this.files = files;
        root = new File(files, LinuxRuntime.DIR);
        for (String f : new String[]{LinuxRuntime.HOOK, LinuxRuntime.LOADER, "usr/bin/bash", "usr/bin/startplasma-wayland"}) put(f, "x");
        driver(GuestManifest.TURNIP.name);
        dpkg();
        wineDone();
        Guest.use(new HookGuest(app));
        GuestInstall.desktopGate(this);
        restart();
    }

    /** 프로세스가 죽었다 다시 떴다: 디스크와 설정만 남는다 */
    void restart() {
        worker.clear();
        threads.clear();
        later.clear();
        events.clear();
        work = new GuestWork();
        gi = new GuestInstall(app, () -> { }, r -> { if (inline) r.run(); else worker.add(r); }, work, () -> { }, this);
        work.addObserver(() -> mark(work.now() == null ? "free" + (work.failed() == null ? "" : " 실패") : "take " + jobNow()));
    }

    /** 다음 시험에 남지 않게 */
    static void close() {
        GuestInstall.desktopGate(new GuestInstall.DesktopGate() {
            @Override public void close(Job why) { }
            @Override public void open(Job why) { }
            @Override public void deferToDesktop() { }
        });
        // 우분투가 없는 처음 상태로
        LinuxRuntime.init(new ContextWrapper(null));
        Guest.use(new NoGuest());
    }

    private String jobNow() {
        for (Job j : Job.values()) if (j.title().equals(work.now())) return j.name();
        return work.now();
    }

    private void mark(String s) { events.add(s + (gi.running() ? " *" : "")); }

    /** 쌓인 일을 다 돌린다 (돌며 새로 쌓인 것까지) */
    void drain() { for (Runnable r; (r = worker.poll()) != null; ) r.run(); }

    /** 지금까지의 차례를 꺼내고 비운다 */
    List<String> take() {
        List<String> out = List.copyOf(events);
        events.clear();
        return out;
    }

    /** 스크립트를 부른 차례만 */
    List<String> scripts() { return events.stream().filter(e -> e.startsWith("run ")).map(e -> e.substring(4).replace(" *", "")).toList(); }

    // ---- 우분투의 상태 ----
    void put(String rel, String text) throws IOException {
        Path p = root.toPath().resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, text);
    }

    void driver(String version) throws IOException { put(TurnipUpdate.META, "{\"driverVersion\": \"" + version + "\"}"); }

    /** 드라이버가 옛 판이고, 새 판은 받아 두었다 */
    void oldDriver() throws IOException {
        driver(OLD_DRIVER);
        driverZip(new File(files, "guest-dl/driver"));
    }

    /** 고정값과 크기가 같은 zip: 받기가 이미 받은 것으로 본다 */
    void driverZip(File dir) throws IOException {
        File zip = Fetch.file(dir, GuestManifest.TURNIP, ".zip");
        Files.createDirectories(dir.toPath());
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
            for (String[] e : new String[][]{{"linux/meta.json", "{\"driverVersion\": \"" + GuestManifest.TURNIP.name + "\"}"}, {"linux/libvulkan_freedreno.so", "so"}}) {
                out.putNextEntry(new ZipEntry(e[0]));
                out.write(e[1].getBytes(StandardCharsets.UTF_8));
            }
        }
        fill(zip, GuestManifest.TURNIP.size);
    }

    /** 데스크톱 설치가 받는 큰 것 둘(팩과 Mesa 묶음)을 받아 두었다 */
    void desktopFiles() throws IOException {
        for (GuestManifest.Pin p : new GuestManifest.Pin[]{GuestManifest.DESKTOP, GuestManifest.DEBS}) fill(Fetch.file(new File(files, "guest-dl"), p, ".tar.zst"), p.size);
    }

    /** 파일을 그 크기까지 빈 것으로 늘린다 (자리는 차지하지 않는다) */
    static void fill(File f, long size) throws IOException {
        Files.createDirectories(f.getParentFile().toPath());
        try (RandomAccessFile r = new RandomAccessFile(f, "rw")) { r.setLength(size); }
    }

    /** KWin 이 화면 버퍼를 잃어버리는 판이고, 고친 것은 받아 두었다 */
    void oldKwin() throws IOException {
        kwinFixed = false;
        dpkg();
        fill(kwinDeb(), GuestManifest.KWIN[0].size);
    }

    File kwinDeb() { return Fetch.file(new File(files, "guest-dl/kwin"), GuestManifest.KWIN[0], ".deb"); }

    /** Hangover 는 있는데 감싸개가 없다: --finish 로 마저 깐다 */
    void halfWine() throws IOException { Files.delete(new File(root, "usr/local/bin/wine").toPath()); }

    private void wineDone() throws IOException {
        hangover = true;
        dpkg();
        put("var/lib/pocketop/wine-installed", "1");
        put("var/lib/pocketop/wine-fex", "fex-emu-wine 1");
        put("usr/local/bin/wine", "x");
    }

    private void dpkg() throws IOException {
        StringBuilder s = new StringBuilder();
        for (GuestManifest.Pin p : GuestManifest.KWIN) {
            String name = p.name.substring(0, p.name.indexOf('_'));
            s.append(entry(name, name.equals("libkwin6") && kwinFixed ? KWIN_FIXED : KWIN_PACK));
        }
        if (hangover) s.append(entry("hangover-wine", "10"));
        put("var/lib/dpkg/status", s.toString());
    }

    private static String entry(String name, String version) { return "Package: " + name + "\nStatus: install ok installed\nVersion: " + version + "\n\n"; }

    /** 저장된 값. 없으면 null */
    Object stored(String store, String key) { return stores.getOrDefault(store, Map.of()).get(key); }

    // ---- InstallPort ----
    @Override public boolean online() { return online; }
    @Override public boolean metered() { return metered; }
    @Override public long installedAt() { return 0; }
    @Override public InputStream asset(String path) { return new ByteArrayInputStream(path.getBytes(StandardCharsets.UTF_8)); }

    @Override public ProcessBuilder script(String... argv) {
        String name = argv[0].substring(argv[0].lastIndexOf('/') + 1);
        mark("run " + name + (argv.length > 1 && argv[1].startsWith("--") ? " " + argv[1] : ""));
        during.getOrDefault(name, () -> { }).run();
        int code = codes.getOrDefault(name, 0);
        try {
            if (code == 0 && name.equals(KWIN)) { kwinFixed = true; dpkg(); }
            if (code == 0 && name.equals(WINE)) wineDone();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new ProcessBuilder("/bin/sh", "-c", "exit " + code);
    }

    /** 빈 tar */
    @Override public ProcessBuilder unzstd(File packed) { return new ProcessBuilder("/bin/sh", "-c", "head -c 1024 /dev/zero"); }

    @Override public boolean videoDecode() { return videoDecode; }
    @Override public boolean connects(File socket) { return socket.equals(listening); }
    @Override public boolean desktopRunning() { return desktopLooks > 0 && desktopLooks-- > 0; }
    @Override public long now() { return clock; }
    @Override public void sleep(long ms) { slept += ms; }
    @Override public void later(Runnable r, long ms) { laterMs = ms; later.add(r); }
    @Override public void thread(Runnable r, String name) {
        // 잇기는 부른 쪽이 기다린다: 쌓아 두면 기한까지 멈춘다
        if (name.equals("pocketop-video-link")) {
            if (!linkHangs) r.run();
            return;
        }
        mark("thread " + name);
        threads.add(r);
    }

    // ---- DesktopGate ----
    @Override public void close(Job why) { mark("close " + why); }
    @Override public void open(Job why) { mark("open " + why); }
    @Override public void deferToDesktop() { mark("defer"); }

    private static SharedPreferences prefs(Map<String, Object> stored) {
        ClassLoader l = InstallBench.class.getClassLoader();
        Object edit = Proxy.newProxyInstance(l, new Class<?>[]{SharedPreferences.Editor.class}, (self, m, a) -> {
            switch (m.getName()) {
                case "putInt": case "putBoolean": stored.put((String) a[0], a[1]); return self;
                case "remove": stored.remove((String) a[0]); return self;
                case "apply": return null;
                default: throw new AssertionError(m.getName());
            }
        });
        return (SharedPreferences) Proxy.newProxyInstance(l, new Class<?>[]{SharedPreferences.class}, (self, m, a) -> switch (m.getName()) {
            case "edit" -> edit;
            case "getInt", "getBoolean" -> stored.getOrDefault((String) a[0], a[1]);
            default -> throw new AssertionError(m.getName());
        });
    }
}
