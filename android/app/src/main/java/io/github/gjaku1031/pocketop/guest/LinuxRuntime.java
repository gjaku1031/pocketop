package io.github.gjaku1031.pocketop.guest;

import android.content.Context;
import android.util.Log;

import io.github.gjaku1031.pocketop.text.GuestLanguage;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Ubuntu 26.04 rootfs (filesDir/linuxfs, {@link GuestInstall} 이 공식 base 로 만든다) 를 proot 없이 실행한다.
 * rootfs 의 glibc ld.so 가 프로그램을 직접 띄우고, LD_PRELOAD 훅(libddnatv-hook.so, DroidDeck 의
 * tools/nativeguest, Apache-2.0)이 절대 경로·exec·Android seccomp 가 막는 시스템 콜을 처리한다.
 * ld.so 와 libc 의 rseq/set_robust_list/clone3 호출 지점은 설치할 때 미리 패치해 둔다.
 */
public final class LinuxRuntime {
    static final String TAG = "PocketopLinux";
    public static final String HOOK = "usr/lib/libddnatv-hook.so";
    public static final String LOADER = "usr/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1";
    private static final String[] LIB_DIRS = {"usr/lib", "usr/lib/aarch64-linux-gnu", "usr/local/lib", "usr/lib/systemd"};
    public static final String HOSTNAME = "pocketop";
    public static final String USER = "ubuntu";
    public static final String PATH = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin";

    private static Context app;
    private static boolean prepared;

    private LinuxRuntime() { }

    public static void init(Context c) { app = c.getApplicationContext(); }

    public static Context context() { return app; }

    public static File root() { return new File(app.getFilesDir(), "linuxfs"); }

    /** rootfs 가 설치돼 있고 실행할 준비가 됐는지 */
    public static boolean available() {
        if (app == null) return false;
        File r = root();
        return new File(r, HOOK).isFile() && new File(r, LOADER).isFile() && new File(r, "usr/bin/bash").isFile();
    }

    /** 프로세스마다 한 번: 계정(root = 앱 uid), 공유 메모리 디렉터리 */
    static synchronized void prepare() {
        if (prepared) return;
        // rootfs 가 아직 없으면 할 일이 없다 (없는 폴더에 계정 파일·pocketop-open 을 만들어 두지 않는다). 깔린 뒤에 다시 온다
        if (!available()) return;
        File r = root();
        try {
            // 훅은 언제나 uid 0 으로 보인다: uid 0 (와 앱 uid) 의 첫 이름을 ubuntu 로 (보통 우분투 서버처럼 ubuntu@...),
            // root 는 이름으로 찾는 apt/dpkg 를 위해 그대로 둔다
            int uid = android.os.Process.myUid();
            String home = "/home/" + USER;
            merge(new File(r, "etc/passwd"), 2, uid, new String[]{
                    USER + ":x:0:0:" + USER + ":" + home + ":/bin/bash",
                    USER + ":x:" + uid + ":" + uid + ":" + USER + ":" + home + ":/bin/bash",
                    "root:x:0:0:root:/root:/bin/bash"});
            merge(new File(r, "etc/group"), 2, uid, new String[]{
                    USER + ":x:0:", USER + ":x:" + uid + ":", "root:x:0:"});
            new File(r, home.substring(1)).mkdirs();
        } catch (IOException e) {
            Log.w(TAG, "계정 파일", e);
        }
        new File(shmDir()).mkdirs();
        // apt 가 libc6 를 패치 없이 덮어썼을 때를 대비 (보통은 게스트의 pocketop-glibc-patch 가 처리)
        GlibcPatch.ensure(r);
        retireGuestFiles(r);
        renamedGuest(r);
        syncGuestFilesLater(r);
        // 호스트 이름: uname 은 훅이 DDNATV_HOSTNAME 으로, 정적 Go 프로그램(oh-my-posh 등)이 읽는
        // /proc/sys/kernel/hostname 은 이 파일을 마운트해서
        try {
            File h = new File(r, "etc/droiddeck/hostname");
            byte[] want = (HOSTNAME + "\n").getBytes(StandardCharsets.UTF_8);
            if (!h.isFile() || !java.util.Arrays.equals(Files.readAllBytes(h.toPath()), want)) Files.write(h.toPath(), want);
            File eh = new File(r, "etc/hostname");
            if (!eh.isFile() || !java.util.Arrays.equals(Files.readAllBytes(eh.toPath()), want)) Files.write(eh.toPath(), want);
        } catch (IOException e) {
            Log.w(TAG, "hostname", e);
        }
        syncTimeZone();
        for (GuestScripts.Script g : GuestScripts.BASE) installScript(r, g);
        boolean herdr = herdrHome();
        for (GuestScripts.Script g : GuestScripts.HERDR) {
            if (herdr) installScript(r, g);
            else removeScript(r, g);
        }
        // 붙은 표시(connect/HerdrTarget)에서 죽은 줄을 치우는 것은 pocketop-herdr 다. 그것을 치운 우분투에서는 남은 줄의 pid 를 다른 프로세스나
        // 스레드가 다시 쓰면 붙지도 않은 머신이 붙은 것으로 보인다
        if (!herdr) guestRun("herdr-target").delete();
        prepared = true;
    }

    /** 앱이 머신 붙기(herdr)를 준비해 주는 우분투인가 ({@link HerdrHome}, #144). 파일을 읽는다. 우분투가 없으면 false */
    public static boolean herdrHome() { return available() && HerdrHome.of(new File(hostHome())); }

    /** 우분투의 시간대 파일을 폰의 시간대로 ({@link GuestTimeZone}, #61). 우분투가 없으면 아무것도 하지 않는다 */
    public static synchronized void syncTimeZone() {
        if (!available()) return;
        String id = java.util.TimeZone.getDefault().getID();
        try {
            if (GuestTimeZone.sync(root(), id)) Log.i(TAG, "우분투 시간대 " + id);
        } catch (IOException e) {
            Log.w(TAG, "우분투 시간대", e);
        }
    }

    /** 게스트를 쓸 수 있고 준비({@link #prepare}: 계정·게스트 파일·pocketop-open·pocketop-mcp)가 됐는지. 안 됐으면 지금 준비한다 */
    public static synchronized boolean prepared() {
        prepare();
        return prepared;
    }

    /** 다음에 게스트를 띄울 때 준비(계정·게스트 파일·glibc 확인)를 다시 한다: rootfs 를 새로 넣었거나 게스트 설정이 바뀐 뒤 */
    static synchronized void reset() { prepared = false; }

    private static volatile int generation;

    /** rootfs 가 통째로 새것으로 바뀐 횟수. 세션이 이 값이 바뀐 것을 보고 로컬 터미널의 셸을 새 게스트로 다시 띄운다 (#230) */
    public static int generation() { return generation; }

    /** rootfs 를 새로 넣었다 (GuestInstall 의 1단계) */
    static synchronized void rootReplaced() { prepared = false; generation++; }

    private static final java.util.concurrent.atomic.AtomicBoolean syncingGuestFiles = new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * {@link #syncGuestFiles} 를 따로 도는 스레드에서. prepare 는 UI 스레드(로컬 터미널 띄우기)에서도 불리는데, 새 훅 시험이 15초까지 걸린다.
     * 맞추는 동안 뜨는 게스트 프로그램은 옛 파일을 쓴다: 파일마다 임시 이름으로 쓰고 바꿔 넣으므로 반쯤 쓰인 파일을 보지는 않는다
     */
    private static void syncGuestFilesLater(File r) {
        if (!syncingGuestFiles.compareAndSet(false, true)) return;
        Thread t = new Thread(() -> {
            try {
                syncGuestFiles(r);
            } finally {
                syncingGuestFiles.set(false);
            }
        }, "pocketop-guest-files");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Pocketop 게스트 파일(스크립트·훅·libpocketopgpu)을 APK 것으로 맞춘다 ({@link GuestFiles}, #230).
     * APK 가 바뀐 뒤 처음 한 번만: 표시 파일에 적힌 APK(versionCode·설치 시각)가 지금과 같으면 건너뛴다.
     * 훅은 돌고 있는 게스트 전부가 기대는 파일이라, 새 것으로 게스트 프로그램을 돌려 보고 될 때만 바꾼다.
     */
    private static void syncGuestFiles(File r) {
        File stamp = new File(r, "var/lib/pocketop/files-stamp");
        try {
            long updated = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).lastUpdateTime;
            byte[] want = (io.github.gjaku1031.pocketop.BuildConfig.VERSION_CODE + ":" + updated + "\n").getBytes(StandardCharsets.UTF_8);
            if (stamp.isFile() && java.util.Arrays.equals(Files.readAllBytes(stamp.toPath()), want)) return;
            List<String> changed = GuestFiles.sync(path -> app.getAssets().open(path), r, LinuxRuntime::hookWorks);
            if (!changed.isEmpty()) Log.i(TAG, "게스트 파일 맞춤: " + changed);
            // 글꼴을 못 넣었으면 표시(stamp)를 쓰지 않는다: 다음에 Pocketop 이 게스트를 띄울 때 다시 맞춘다
            if (!installFonts(r)) return;
            stamp.getParentFile().mkdirs();
            Files.write(stamp.toPath(), want);
        } catch (Exception e) {
            // 게스트 파일이 안 든 APK(로컬 빌드)이거나 쓰지 못함: 지금 있는 파일로 계속 간다
            Log.w(TAG, "게스트 파일 맞추기 실패", e);
        }
    }

    /**
     * 이름을 바꾸기 전(앱 0.5.4 전)의 우분투를 한 번 옮긴다 ({@link GuestRename}, #201). 옮긴 것이 있었으면 새 자리의 게스트 파일을 지금 놓는다:
     * 옛 자리의 것은 방금 {@link #retireGuestFiles} 가 치웠고, 뒷 스레드의 맞추기({@link #syncGuestFilesLater})를 기다리면 그새 뜬
     * 데스크탑과 확장 엔진이 새 자리에서 아무것도 찾지 못한다. 훅은 바꾸지 않는다 (새 훅의 시험은 뒷 스레드가 한다). 한 번이라 UI 스레드여도 된다
     */
    private static void renamedGuest(File r) {
        List<String> log = new java.util.ArrayList<>();
        try {
            boolean moved = GuestRename.run(r, USER, new File(app.getFilesDir(), ".wayland-rt"), log);
            if (!log.isEmpty()) Log.i(TAG, "이름 바꾸기 전의 우분투를 옮김: " + log);
            if (!moved) return;
            List<String> placed = GuestFiles.sync(path -> app.getAssets().open(path), r, staged -> false);
            Log.i(TAG, "새 자리의 게스트 파일을 놓음: " + placed.size() + "개");
            installFonts(r);
            retireGuestFiles(r);
        } catch (IOException e) {
            Log.w(TAG, "이름 바꾸기 전의 우분투 옮기기 실패: 다음에 다시 (" + log + ")", e);
        }
    }

    /**
     * 앱이 이제 놓지 않는 게스트 파일을 치운다 ({@link RetiredFiles}). 프로세스마다 한 번, 이 프로세스가 게스트 프로그램을 띄우기 전에:
     * 옛 자동 시작이 데스크탑보다 먼저 사라진다. 몇 개의 작은 파일만 보므로 UI 스레드에서 불려도 된다
     */
    private static void retireGuestFiles(File r) {
        try {
            RetiredFiles.Outcome o = RetiredFiles.sweep(path -> app.getAssets().open(path), r);
            if (!o.removed().isEmpty()) Log.i(TAG, "물러난 게스트 파일을 치움: " + o.removed());
            if (!o.kept().isEmpty()) Log.i(TAG, "물러난 게스트 파일이지만 우리가 놓은 그대로가 아니라 둠: " + o.kept());
        } catch (IOException e) {
            Log.w(TAG, "물러난 게스트 파일 치우기 실패", e);
        }
    }

    /**
     * 새 훅(아직 임시 이름)으로 게스트 bash 가 dpkg 를 띄워 보게 한다: 경로 바꾸기와 exec 가 되는지.
     * coreutils 는 쓰지 않는다 (1단계가 끊긴 rootfs 에서는 아직 uutils 라 훅과 상관없이 죽는다)
     */
    private static boolean hookWorks(File staged) {
        try {
            ProcessBuilder pb = new ProcessBuilder(argv0("/usr/bin/bash", "bash", "-c", "/usr/bin/dpkg --version"));
            pb.environment().clear();
            pb.environment().putAll(envMap0("/usr/bin/bash", "LD_PRELOAD=" + staged.getPath()));
            pb.redirectErrorStream(true);
            pb.redirectOutput(ProcessBuilder.Redirect.to(new File("/dev/null")));
            Process p = pb.start();
            if (!p.waitFor(15, java.util.concurrent.TimeUnit.SECONDS)) {
                p.destroyForcibly();
                Log.w(TAG, "새 훅 시험: 15초 안에 끝나지 않음 — 옛 훅을 둔다");
                return false;
            }
            if (p.exitValue() != 0) Log.w(TAG, "새 훅 시험 실패 (" + p.exitValue() + ") — 옛 훅을 둔다");
            return p.exitValue() == 0;
        } catch (Exception e) {
            Log.w(TAG, "새 훅 시험 실패 — 옛 훅을 둔다", e);
            return false;
        }
    }

    /** 앱의 파일의 목록을 게스트에 쓴다 ({@link GuestFiles#writeOwned}). 확장을 깔기 전에 부른다 */
    public static void writeOwnedFiles() throws IOException { GuestFiles.writeOwned(path -> app.getAssets().open(path), root(), herdrHome()); }

    /**
     * 앱이 켤 때마다 최신으로 쓰는 게스트 프로그램 하나 ({@link GuestScripts#BASE}).
     * 두 프로세스(메인·:wayland)가 함께 쓸 수 있어 다른 이름으로 쓴 뒤 바꿔 넣는다 (도는 스크립트가 반쯤 쓰인 파일을 읽지 않게)
     */
    private static void installScript(File r, GuestScripts.Script g) {
        String name = g.asset();
        File f = new File(r, g.at());
        try (java.io.InputStream in = app.getAssets().open("linux/" + name)) {
            byte[] want = readAll(in);
            if (f.isFile() && java.util.Arrays.equals(Files.readAllBytes(f.toPath()), want)) return;
            f.getParentFile().mkdirs();
            File tmp = new File(f.getParentFile(), "." + name + "." + android.os.Process.myPid());
            Files.write(tmp.toPath(), want);
            tmp.setExecutable(true, false);
            if (!tmp.renameTo(f)) throw new IOException("rename " + f);
        } catch (IOException e) {
            Log.w(TAG, name + " 설치 실패", e);
        }
    }

    /** 앱이 넣었던 게스트 프로그램을 치운다. 내용이 우리 것과 같을 때만: 사용자나 확장이 같은 자리에 둔 것은 그대로 둔다 */
    private static void removeScript(File r, GuestScripts.Script g) {
        if (!new File(r, g.at()).isFile()) return;
        try (java.io.InputStream in = app.getAssets().open("linux/" + g.asset())) {
            RetiredFiles.dropIfSame(r, g.at(), readAll(in));
        } catch (IOException e) {
            Log.w(TAG, g.at() + " 치우기 실패", e);
        }
    }

    /**
     * 화면 틀 글꼴 Pretendard 세 굵기를 게스트에 (#421): 데스크탑 위 막대가 모니터 상단 바와 같은 글꼴로 그린다.
     * APK 의 assets/fonts 것을 그대로 옮긴다 (rootfs 에 따로 묶으면 APK 에 4.7MB 가 두 번 든다). 크기가 같으면 건너뛴다.
     * APK 가 바뀐 뒤 한 번 ({@link #syncGuestFiles}, 뒷 스레드). 셋 다 있으면 true (하나라도 못 넣었으면 false)
     */
    private static boolean installFonts(File r) {
        boolean ok = true;
        for (String name : GuestScripts.FONT_FILES) {
            File f = new File(r, GuestScripts.FONTS + "/" + name);
            try (java.io.InputStream in = app.getAssets().open("fonts/" + name)) {
                byte[] want = readAll(in);
                if (f.isFile() && f.length() == want.length) continue;
                f.getParentFile().mkdirs();
                File tmp = new File(f.getParentFile(), "." + name + "." + android.os.Process.myPid());
                Files.write(tmp.toPath(), want);
                if (!tmp.renameTo(f)) throw new IOException("rename " + f);
            } catch (IOException e) {
                Log.w(TAG, name + " 게스트 글꼴 넣기 실패", e);
                ok = false;
            }
        }
        return ok;
    }

    private static byte[] readAll(java.io.InputStream in) throws IOException {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toByteArray();
    }

    private static String shmDir() { return new File(app.getFilesDir(), "live/shm").getPath(); }

    private static void merge(File file, int idField, int uid, String[] lines) throws IOException {
        String old = file.isFile() ? new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8) : "";
        StringBuilder out = new StringBuilder();
        for (String l : lines) out.append(l).append('\n');
        String ownId = Integer.toString(uid);
        for (String line : old.split("\n")) {
            if (line.trim().isEmpty()) continue;
            String[] f = line.split(":", -1);
            if (f.length <= idField) continue;
            if (f[0].equals("root") || f[0].equals(USER) || f[idField].equals("0") || f[idField].equals(ownId)) continue;
            out.append(line).append('\n');
        }
        if (out.toString().equals(old)) return;
        File tmp = new File(file.getParentFile(), "." + file.getName() + ".pocketop");
        Files.write(tmp.toPath(), out.toString().getBytes(StandardCharsets.UTF_8));
        if (!tmp.renameTo(file)) throw new IOException("rename " + file);
    }

    /** proot 가 해 주던 마운트: "호스트경로:게스트경로" 를 | 로 이은 것 */
    static String binds() {
        String r = root().getPath();
        List<String> b = new ArrayList<>();
        b.add("/dev:/dev");
        b.add("/proc:/proc");
        b.add("/sys:/sys");
        b.add("/dev/urandom:/dev/random");
        b.add("/proc/self/fd:/dev/fd");
        b.add("/proc/self/fd/0:/dev/stdin");
        b.add("/proc/self/fd/1:/dev/stdout");
        b.add("/proc/self/fd/2:/dev/stderr");
        b.add(r + "/etc/droiddeck/empty:/sys/fs/selinux");
        String files = app.getFilesDir().getPath();
        b.add(files + ":" + files);
        b.add(shmDir() + ":/dev/shm");
        // Wayland 컴포지터 소켓 (gui/GuiService): 게스트에서는 XDG_RUNTIME_DIR=/run/pocketop
        File wl = new File(app.getFilesDir(), ".wayland-rt");
        wl.mkdirs();
        b.add(wl.getPath() + ":/run/pocketop");
        if (new File("/storage/emulated/0").isDirectory()) b.add("/storage/emulated/0:/sdcard");
        b.add(r + "/etc/droiddeck/hostname:/proc/sys/kernel/hostname");
        gpuBinds(b);
        // 앱은 PCI 목록을 못 읽는다: libpci 가 그때 exit(1) 해서 Chrome 의 GPU 프로세스가 죽었다
        if (new File("/sys/bus/pci/devices").list() == null) b.add(r + "/etc/droiddeck/empty:/sys/bus/pci/devices");
        File pci = new File(r, "etc/droiddeck/proc/pci_devices");
        try { if (!pci.isFile()) pci.createNewFile(); } catch (IOException ignored) { }
        if (!new File("/proc/bus/pci/devices").canRead()) b.add(pci.getPath() + ":/proc/bus/pci/devices");
        // 앱이 못 읽는 /proc 파일은 rootfs 에 든 가짜로
        String[][] proc = {
                {"stat", "/proc/stat"}, {"version", "/proc/version"}, {"loadavg", "/proc/loadavg"},
                {"uptime", "/proc/uptime"}, {"vmstat", "/proc/vmstat"},
                {"cap_last_cap", "/proc/sys/kernel/cap_last_cap"},
                {"overflowuid", "/proc/sys/kernel/overflowuid"}, {"overflowgid", "/proc/sys/kernel/overflowgid"},
        };
        for (String[] p : proc) {
            File fake = new File(r, "etc/droiddeck/proc/" + p[0]);
            if (fake.isFile() && !new File(p[1]).canRead()) b.add(fake.getPath() + ":" + p[1]);
        }
        quietImConfigProfile(b);
        return String.join("|", b);
    }

    /** Ubuntu 26.04 im-config(0.62) 의 /etc/profile.d 훅에서 실제로 실행되는 줄 (나머지는 주석) */
    private static final java.util.Set<String> IM_CONFIG_PROFILE_LINES = new java.util.HashSet<>(java.util.Arrays.asList(
            "IMLAUNCH=/usr/bin/im-launch", "IM_CONFIG_ENTRY=\"profile\"", "export IM_CONFIG_ENTRY",
            ". /usr/share/im-config/initializer"));

    /**
     * 로그인 셸마다 'Failed to create stream fd: No such file or directory' 3줄 (F-21, #29).
     * im-config 의 profile 훅은 initializer 만 읽는데, initializer 가 IM_CONFIG_VERBOSE 를 "false"(빈 값 아님)로 채운 뒤
     * logger_debug 를 3번 불러 systemd-cat 을 띄운다. 게스트엔 journald(/run/systemd/journal/stdout)가 없어 systemd-cat 이
     * 매번 실패를 찍는다. 이 훅은 변수 몇 개만 정하고 하는 일이 없으니(설정 부분은 주석 처리됨) 빈 파일로 가린다.
     * 파일 내용이 알던 것과 다르면(im-config 업데이트로 일을 하게 됐을 수 있음) 가리지 않는다.
     */
    private static void quietImConfigProfile(List<String> b) {
        File r = root();
        File hook = new File(r, "etc/profile.d/im-config_wayland.sh");
        try {
            if (!hook.isFile()) return;
            for (String line : new String(Files.readAllBytes(hook.toPath()), StandardCharsets.UTF_8).split("\n")) {
                String t = line.trim();
                if (t.isEmpty() || t.startsWith("#")) continue;
                if (!IM_CONFIG_PROFILE_LINES.contains(t)) return;
            }
            File empty = new File(r, "etc/droiddeck/im-config_wayland.sh");
            @NotShown("게스트 파일에 적는 표식")
            byte[] want = "# Pocketop: im-config profile 훅 대신 (LinuxRuntime.quietImConfigProfile, F-21)\n".getBytes(StandardCharsets.UTF_8);
            if (!empty.isFile() || !java.util.Arrays.equals(Files.readAllBytes(empty.toPath()), want)) Files.write(empty.toPath(), want);
            b.add(empty.getPath() + ":/etc/profile.d/im-config_wayland.sh");
        } catch (IOException e) {
            Log.w(TAG, "im-config profile", e);
        }
    }

    /**
     * GPU: KGSL(/dev/kgsl-3d0)을 게스트에 가짜 DRM 렌더 노드 /dev/dri/renderD128 로 보인다 (DroidDeck bindGpuNode 와 같은
     * 방식, 이름만 Chrome 이 찾는 renderD128~143 범위로). sysfs(/sys/dev/char/M:m, /sys/class/drm)도 흉내 낸다.
     * Mesa(zink)·GBM·Chrome 이 이 노드로 GPU 버퍼(dmabuf)를 만들어 컴포지터에 바로 넘긴다.
     */
    private static void gpuBinds(List<String> b) {
        File kgsl = new File("/dev/kgsl-3d0");
        if (!kgsl.exists()) return;
        try {
            long dev = android.system.Os.stat(kgsl.getPath()).st_rdev;
            long major = ((dev >> 8) & 0xfff) | ((dev >> 32) & ~0xfffL);
            long minor = (dev & 0xff) | ((dev >> 12) & ~0xffL);
            String mm = major + ":" + minor, node = "renderD128";
            File base = new File(app.getFilesDir(), "live/drm");
            File dri = new File(base, "dri"), device = new File(base, "sys/" + mm + "/device"), drm = new File(device, "drm/" + node);
            dri.mkdirs();
            drm.mkdirs();
            new File(dri, node).createNewFile();
            // 여기는 게스트 프로그램을 띄울 때마다 지난다. 늘 새로 쓰면 다른 프로그램이 그새 빈 파일을 읽고 GPU 를 못 찾는다 (F-154)
            GuestFiles.put(new File(drm, "dev"), (mm + "\n").getBytes(StandardCharsets.UTF_8));
            GuestFiles.put(new File(device, "uevent"), "DRIVER=kgsl-3d0\nMODALIAS=platform:kgsl-3d0\n".getBytes(StandardCharsets.UTF_8));
            File subsystem = new File(device, "subsystem"), driver = new File(device, "driver");
            if (!Files.isSymbolicLink(subsystem.toPath())) android.system.Os.symlink("/sys/bus/platform", subsystem.getPath());
            if (!Files.isSymbolicLink(driver.toPath())) android.system.Os.symlink("/sys/bus/platform/drivers/msm_drm", driver.getPath());
            b.add(new File(base, "sys").getPath() + ":/sys/dev/char");
            b.add(dri.getPath() + ":/dev/dri");
            b.add(kgsl.getPath() + ":/dev/dri/" + node);
            if (new File("/sys/class/drm").list() == null) {
                File cls = new File(base, "class");
                cls.mkdirs();
                File link = new File(cls, node);
                if (!Files.isSymbolicLink(link.toPath())) android.system.Os.symlink("/sys/dev/char/" + mm, link.getPath());
                b.add(cls.getPath() + ":/sys/class/drm");
            }
        } catch (Exception e) {
            Log.w(TAG, "GPU 노드", e);
        }
    }

    static String libraryPath() {
        StringBuilder sb = new StringBuilder();
        for (String d : LIB_DIRS) { if (sb.length() > 0) sb.append(':'); sb.append(new File(root(), d).getPath()); }
        return sb.toString();
    }

    /** 게스트 프로그램(절대 게스트 경로)을 띄우는 호스트 argv. argv[0] 은 ld.so */
    public static String[] argv(String program, String argv0, String... args) {
        prepare();
        return argv0(program, argv0, args);
    }

    /** {@link #argv} 의 본체. 준비({@link #prepare}) 안에서도 부를 수 있게 따로 둔다 */
    private static String[] argv0(String program, String argv0, String... args) {
        File r = root();
        List<String> v = new ArrayList<>();
        v.add(new File(r, LOADER).getPath());
        v.add("--library-path");
        v.add(libraryPath());
        v.add("--argv0");
        v.add(argv0);
        v.add(new File(r, program.substring(1)).getPath());
        for (String a : args) v.add(a);
        return v.toArray(new String[0]);
    }

    /** 게스트 환경 변수 (훅 설정 + 기본 셸 환경). extra 는 "K=V" */
    public static Map<String, String> envMap(String program, String... extra) {
        prepare();
        return envMap0(program, extra);
    }

    /** {@link #envMap} 의 본체. 준비({@link #prepare}) 안에서도 부를 수 있게 따로 둔다 */
    private static Map<String, String> envMap0(String program, String... extra) {
        String r = root().getPath();
        Map<String, String> e = new LinkedHashMap<>();
        e.put("DDNATV_ROOT", r);
        e.put("DDNATV_REAL_EXE", r + program);
        e.put("DDNATV_HOSTNAME", HOSTNAME);
        e.put("DDNATV_BINDS", binds());
        e.put("LD_PRELOAD", r + "/" + HOOK);
        e.put("GLIBC_TUNABLES", "glibc.pthread.rseq=0");
        e.put("HOME", "/home/" + USER);
        e.put("USER", USER);
        e.put("LOGNAME", USER);
        e.put("SHELL", "/bin/bash");
        e.put("PATH", PATH);
        e.put("LANG", GuestLanguage.FIXED);   // 앱이 출력을 읽는 명령. 사람이 보는 터미널·데스크탑은 기기 언어 (env, GuiService.guestEnv)
        e.put(GuestLanguage.VARIABLE, GuestLanguage.code());   // Pocketop 스크립트의 글만 앱 언어로 (#12)
        e.put("TERM", "xterm-256color");
        e.put("COLORTERM", "truecolor");
        e.put("TMPDIR", "/tmp");
        // 시간대: 폰 설정을 따라간다 (게스트 시계가 UTC 로 나오던 것). POCKETOP_TZ = 앱이 준 값이라는 표시:
        // 셸은 TZ 가 이것과 같을 때만 바뀐 시간대로 고친다 (guest/assets/linux/pocketop-timezone, #61)
        e.put("TZ", java.util.TimeZone.getDefault().getID());
        e.put("POCKETOP_TZ", e.get("TZ"));
        // 게스트가 여는 주소는 Pocketop 을 거쳐 모니터의 게스트 브라우저 새 탭으로 (#139, #355): xdg-open 은 화면(DISPLAY·WAYLAND_DISPLAY)이
        // 없으면 BROWSER 를 쓴다. 데스크탑 안은 pocketop-desktop.sh 가 기본 브라우저(pocketop-browser)로 바로 바꾼다
        e.put("BROWSER", "/usr/local/bin/pocketop-open");
        for (String kv : extra) { int i = kv.indexOf('='); if (i > 0) e.put(kv.substring(0, i), kv.substring(i + 1)); }
        return e;
    }

    /** 폰 터미널 셸의 환경 ("K=V"): {@link #envMap} 에 기기 언어를 얹는다 */
    public static String[] env(String program, String... extra) {
        String[] all = new String[extra.length + 1];
        all[0] = "LANG=" + GuestLanguage.lang();
        System.arraycopy(extra, 0, all, 1, extra.length);
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, String> kv : envMap(program, all).entrySet()) out.add(kv.getKey() + "=" + kv.getValue());
        return out.toArray(new String[0]);
    }

    /** 게스트 홈의 호스트 경로 (pty 작업 디렉터리용) */
    /** 게스트 /run/pocketop (XDG_RUNTIME_DIR) 안 파일의 폰 쪽 자리: 앱 files/.wayland-rt 가 묶여 있다 ({@link #binds}) */
    public static File guestRun(String name) { return new File(new File(app.getFilesDir(), ".wayland-rt"), name); }

    public static String hostHome() { return new File(root(), "home/" + USER).getPath(); }

    /**
     * 파이프로 쓰는 게스트 프로세스 (ssh 등). program 은 실행 파일(ELF)만: ld.so 로 띄우므로 스크립트의 #! 를 읽지 못하고
     * "invalid ELF header" 127 로 끝난다. 스크립트는 {@code process("/usr/bin/bash", 스크립트, …)} 로 부른다 (tools/ci/guest-program-check.py 가 본다)
     */
    public static ProcessBuilder process(String program, String... args) {
        String name = program.substring(program.lastIndexOf('/') + 1);
        ProcessBuilder pb = new ProcessBuilder(argv(program, name, args));
        pb.directory(new File(hostHome()));
        pb.environment().clear();
        pb.environment().putAll(envMap(program));
        return pb;
    }
}
