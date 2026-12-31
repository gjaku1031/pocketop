package io.github.gjaku1031.pocketop.guest;

import android.content.Context;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.phonefiles.PhoneStorage;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.vt.LocalPty;
import io.github.gjaku1031.pocketop.vt.PtyProcess;

import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import java.util.function.Predicate;

/** 지금 판의 {@link Guest}: 우분투의 프로그램이 앱의 자식 프로세스로 돈다 ({@link LinuxRuntime}). 우분투의 파일은 앱 폴더 안에 있어 바로 연다 */
public final class HookGuest implements Guest {
    /** 주소 열기의 abstract 소켓. 게스트의 pocketop-open 이 이 이름에 붙는다 */
    public static final String OPEN = "pocketop-open";
    private static final int ANSWER_MS = 2_000;
    /** {@code wl_display.sync}: 물체 1, opcode 0 과 길이 12, 새 콜백 2 (리틀 엔디언). 컴포지터가 처리하면 콜백의 답이 온다 */
    private static final byte[] WL_SYNC = {1, 0, 0, 0, 0, 0, 12, 0, 2, 0, 0, 0};

    /**
     * 런타임에 앱을 넘기고 만든다. 앱이 뜰 때, 우분투를 쓰는 다른 것보다 먼저.
     *
     * @param c 아무 Context
     */
    public HookGuest(Context c) { LinuxRuntime.init(c); }

    @Override public boolean available() { return LinuxRuntime.available(); }
    @Override public boolean ready() { return LinuxRuntime.available() && LinuxRuntime.prepared(); }
    @Override public int generation() { return LinuxRuntime.generation(); }
    @Override public GuestState state() { return GuestState.read(LinuxRuntime.root(), LinuxRuntime.available()); }

    /**
     * 중첩 KWin 이 wayland-1 에서 답하는지. 연결만 해 보면 안 된다: wayland-1 을 여는 것은 kwin_wayland_wrapper 라
     * KWin 이 뜨기 전이나 멈춘 뒤에도 연결은 된다
     */
    @Override public boolean desktopUp() {
        File sock = LinuxRuntime.guestRun("wayland-1");
        if (!sock.exists()) return false;
        try (LocalSocket s = new LocalSocket()) {
            s.connect(new LocalSocketAddress(sock.getPath(), LocalSocketAddress.Namespace.FILESYSTEM));
            s.setSoTimeout(ANSWER_MS);
            s.getOutputStream().write(WL_SYNC);
            return s.getInputStream().read() >= 0;
        } catch (IOException e) {
            return false;
        }
    }

    @Override public Process start(GuestCommand c) throws IOException { return LinuxRuntime.builder(c).start(); }

    @Override public PtyProcess pty(GuestCommand c, int cols, int rows, int xpixel, int ypixel) throws IOException {
        ProcessBuilder pb = LinuxRuntime.builder(c);
        String[] env = pb.environment().entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).toArray(String[]::new);
        return LocalPty.start(pb.directory().getPath(), pb.command().toArray(new String[0]), null, env, cols, rows, xpixel, ypixel);
    }

    @Override public void endMarked(String variable, String value) {
        MarkedProcesses.end(new MarkedProcesses.Phone() {
            @Override public List<Integer> marked(Predicate<String> mark) { return MarkedProcesses.find(Paths.get("/proc"), variable, mark); }
            @Override public void signal(int pid, boolean kill) { android.os.Process.sendSignal(pid, kill ? android.os.Process.SIGNAL_KILL : 15); }
            @Override public void pause(long ms) { SystemClock.sleep(ms); }
        }, value::equals);
    }

    @Override public void syncTimeZone() { LinuxRuntime.syncTimeZone(); }

    @Override public void listen(String tag, String name, GuestStream.Handler handler) {
        // 거절하는 말은 게스트의 pocketop-open 이 터미널에 찍는다: 터미널 글은 영어만 (결정 128)
        (name.equals("open") ? GuestSocket.named(tag, OPEN, () -> Texts.inTerminal(() -> Texts.get(R.string.web_denied)), handler)
                : GuestSocket.file(tag, LinuxRuntime.guestRun(name + ".sock"), handler)).start();
    }

    @Override public byte[] read(String path, int max, boolean link) throws IOException {
        // /run/pocketop 은 rootfs 밖의 앱 폴더다
        if (path.startsWith(RUN + "/")) return read(LinuxRuntime.guestRun(path.substring(RUN.length() + 1)), max);
        return read(LinuxRuntime.root(), path, max, link);
    }

    static byte[] read(File root, String path, int max, boolean link) throws IOException {
        return read(link ? GuestFiles.linked(root, path) : GuestFiles.unlinked(root, path), max);
    }

    private static byte[] read(File f, int max) throws IOException {
        if (!f.isFile()) return null;
        if (f.length() > max) throw new IOException("너무 큼: " + f.length());
        return Files.readAllBytes(f.toPath());
    }

    @Override public void write(String path, byte[] data) throws IOException {
        File f = onPhone(path), dir = f.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("폴더를 만들지 못함: " + dir);
        Files.write(f.toPath(), data);
    }

    /** 폰 저장소는 게스트의 {@code /sdcard} 이고 ({@link LinuxRuntime#binds}), 그 밖은 rootfs 안이다. 링크는 풀지 않는다 */
    @Override public File onPhone(String path) { return onPhone(LinuxRuntime.root(), new File(PhoneStorage.SHARED), path); }

    @android.annotation.SuppressLint("SdCardPath")   // 게스트 안의 이름이다
    static File onPhone(File root, File shared, String path) {
        if (path.equals("/sdcard") || path.startsWith("/sdcard/")) return new File(shared, path.substring("/sdcard".length()));
        return new File(root, path.substring(1));
    }

    @Override public void secret(String name, byte[] data) throws IOException { GuestFiles.putSecret(LinuxRuntime.guestRun(name), data); }

    @Override public String note(String name) {
        File f = LinuxRuntime.guestRun(name);
        try {
            return f.isFile() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : null;
        } catch (IOException e) {
            return null;
        }
    }

    /** pulseaudio 의 module-pipe-source 가 읽는 파이프 */
    @Override public FileDescriptor microphone() throws IOException {
        try {
            // 막히지 않게 연다: 읽는 쪽(pulse)이 없으면 ENXIO 로 바로 실패한다 (기다리다 멈추지 않게)
            return Os.open(LinuxRuntime.guestRun("mic.fifo").getPath(), OsConstants.O_WRONLY | OsConstants.O_NONBLOCK | OsConstants.O_CLOEXEC, 0);
        } catch (ErrnoException e) {
            throw new IOException("mic.fifo", e);
        }
    }
}
