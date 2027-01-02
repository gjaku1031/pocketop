package io.github.gjaku1031.pocketop.gui;

import android.app.ActivityManager;
import android.content.Context;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import android.view.Surface;

import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.vm.GpuRoom;
import io.github.gjaku1031.pocketop.vm.VmClient;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 렌더러(libpocketop_venus.so) 하나와 그것이 그리는 화면. 네이티브는 {@code src/avf/cpp/desktop_jni.cpp} 다.
 * 게스트의 KWin 이 낸 장을 렌더러가 {@code AHardwareBuffer} 에 옮기고, 네이티브가 그 버퍼를 모니터 창에 올린다. 장마다 자바를 거치지 않는다
 */
final class RendererLink implements ScreenOwner.Link<Surface>, SecondScreen.Link<Surface> {
    /** {@link #nativeNext} 의 답 */
    private static final int LEFT = 0, PAINTED = 1, IDLE = 3, SECOND_PAINTED = 4;

    private final ActivityManager phone;
    private final VmClient machine;
    private final ScreenOwner<Surface> owner;
    private final GpuDriver driver;
    private final SecondScreen<Surface> second;
    /** 네이티브의 것. 0 이면 끝났다. this */
    private long handle;
    private Thread watcher;
    /** 우분투의 영상 해독 */
    private final VideoUse video;
    /** {@link #lend(ParcelFileDescriptor)} 안에 있는 스레드의 수. this */
    private int lending;
    /** 네이티브가 다 만들어졌다 */
    private volatile boolean running;
    /** 두 길을 견주려고 장마다의 때를 적을 폴더와, 지금 적고 있는지 */
    private final File frames;
    /** 렌더러의 화면을 갈아 끼우는 동안 쥔다: 모니터와 둘째가 겹치지 않게 */
    private final Object switching = new Object();
    private volatile boolean recording;
    /** 지금 편 창. this */
    private Surface onto;

    /**
     * 화면을 만든다. 아직 게스트와 말하지 않는다.
     *
     * @param c       아무 Context
     * @param phone   폰에 남은 메모리를 물을 곳
     * @param machine 게스트에 거는 길
     * @param owner   첫 장과 멈춤을 알릴 곳
     * @param second  둘째 화면의 첫 장을 알릴 곳
     * @param w       게스트 화면의 너비 (px)
     * @param h       높이
     * @param hz      게스트에 알릴 주사율
     * @param driver  고른 GPU 드라이버
     * @throws IOException 이 폰에서는 안 된다
     */
    RendererLink(Context c, ActivityManager phone, VmClient machine, ScreenOwner<Surface> owner, SecondScreen<Surface> second, int w, int h, float hz, GpuDriver driver) throws IOException {
        video = new VideoUse(codecs -> new VideoLink(c, this, codecs));
        this.phone = phone;
        this.machine = machine;
        this.owner = owner;
        this.driver = driver;
        frames = new File(c.getFilesDir(), "frames");
        this.second = second;
        byte[][] why = new byte[1][];
        try {
            System.loadLibrary("pocketopscreen");
            handle = nativeOpen(w, h, hz, why);
        } catch (UnsatisfiedLinkError e) {
            throw new IOException(e);
        }
        if (handle == 0) throw new IOException(text(why[0]));
    }

    @Override public void start() throws IOException {
        VmClient.Window window = machine.window();
        try (ParcelFileDescriptor memory = window.fd; ParcelFileDescriptor socket = machine.dialFd(Relay.GPU)) {
            boolean[] late = new boolean[1], own = new boolean[1];
            GpuDriver.Choice chosen = driver.use();
            byte[] why = nativeStart(handle, memory.getFd(), window.size, (long) GpuRoom.MOST_MB << 20, chosen.library, socket.getFd(), late, own);
            // 늦은 것은 게스트의 일이다
            if (chosen != GpuDriver.Choice.SYSTEM && !own[0] && !late[0]) driver.failed(GpuDriver.Why.UNUSABLE);
            if (why != null) throw late[0] ? new IOException(text(why)) : new ScreenOwner.Refused(text(why));
        }
        lend();
        running = true;
        watcher = new Thread(this::watch, "pocketop-link");
        watcher.start();
    }

    /** 렌더러가 우분투의 그림에 폰의 메모리를 얼마나 더 써도 되는지 알린다 */
    private void lend() {
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        phone.getMemoryInfo(m);
        nativeSpare(handle, GpuRoom.spareBytes(m.availMem));
    }

    private void watch() {
        for (int what; (what = nativeNext(handle)) != LEFT; ) {
            if (what == IDLE) {
                lend();
                recording = nativeRecord(handle, frames.getPath());
                continue;
            }
            if (what == PAINTED) {
                owner.painted(this);
                continue;
            }
            if (what == SECOND_PAINTED) {
                second.painted(this);
                continue;
            }
            Log.w(DesktopCodes.TAG, "렌더러가 멈춤: " + text(nativeStopped(handle)));
            owner.stopped(this);
            return;
        }
    }

    @Override public synchronized void show(Surface surface, ScreenFit fit, float wantedHz) {
        if (handle != 0) nativeShow(handle, surface, fit.left, fit.top, fit.scale, wantedHz, surface == onto);
        onto = surface;
    }

    @Override public synchronized void hide() {
        if (handle != 0) nativeShow(handle, null, 0, 0, 1, 0, false);
        onto = null;
    }

    @Override public synchronized void refresh(float hz) {
        if (handle != 0) nativeRefresh(handle, hz);
    }

    /** {@code this} 를 쥐지 않는다: 그동안 창이 없어지면 {@link #hide} 가 바로 떼어야 한다. {@link #close} 와 같은 스레드라 handle 은 그대로다 */
    @Override public void resize(int w, int h, float hz) throws IOException {
        long h0;
        synchronized (this) { h0 = handle; }
        byte[] why;
        synchronized (switching) { why = nativeResize(h0, w, h, hz); }
        if (why != null) throw new IOException(text(why));
    }

    @Override public synchronized void second(int w, int h) throws IOException {
        if (!running || handle == 0) return;
        byte[] why;
        synchronized (switching) { why = nativeSecond(handle, w, h); }
        if (why != null) throw new IOException(text(why));
    }

    @Override public synchronized void showSecond(Surface surface, int w, int h) {
        if (running && handle != 0) nativeShowSecond(handle, surface, w, h);
    }

    /**
     * 우분투의 영상 해독을 데스크탑이 쓰는 대로 잇거나 놓는다. 주인 스레드에서.
     *
     * @param codecs {@link VideoUse#settle}
     */
    void decode(String codecs) {
        if (running) video.settle(codecs);
    }

    /**
     * 해독된 그림을 쓸 쪽({@link VideoService})에 우분투의 자원을 빌려준다. 상대가 끊거나 렌더러가 멈출 때까지 돌아오지 않는다.
     *
     * @param socket 그쪽과 이어진 소켓. 부른 쪽이 닫는다
     */
    void lend(ParcelFileDescriptor socket) {
        long h;
        synchronized (this) {
            if (!running || handle == 0) return;   // 영상 해독이 이어지는 사이 닫혔다
            h = handle;
            lending++;
        }
        try {
            nativeLend(h, socket.getFd());
        } finally {
            synchronized (this) {
                lending--;
                notifyAll();
            }
        }
    }

    /** 게스트에 입력을 보낸 때를 적는다. 적는 중이 아니면 아무 일도 없다 */
    void touched() {
        if (!recording) return;
        synchronized (this) {
            if (handle != 0) nativeInput(handle);
        }
    }

    /** 지난번에 물은 뒤 낸 장들과 렌더러의 지금 */
    @NotShown("dumpsys 의 답")
    synchronized String stats() {
        if (!running || handle == 0) return "";
        byte[] more = nativeSecondStats(handle);
        return text(nativeStats(handle)) + (more == null ? "" : "\n둘째 화면: " + text(more));
    }

    @Override public boolean close() {
        video.close();
        boolean interrupted = false;
        if (watcher != null) {
            nativeLeave(handle);
            while (true) {
                try {
                    watcher.join();
                    break;
                } catch (InterruptedException e) {
                    interrupted = true;   // 살아 있는 watcher 밑에서 네이티브를 없앨 수 없다
                }
            }
        }
        long h;
        synchronized (this) {
            h = handle;
            handle = 0;
        }
        boolean stopped = nativeStop(h);
        if (stopped) {
            synchronized (this) {
                while (lending > 0) {   // 멈춘 렌더러의 lend 는 곧 돌아온다. 막 들어가던 것도
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
            }
            nativeFree(h);
        }
        if (interrupted) Thread.currentThread().interrupt();
        return stopped;
    }

    private static String text(byte[] utf8) { return new String(utf8, StandardCharsets.UTF_8); }

    private static native long nativeOpen(int w, int h, float hz, byte[][] why);
    private static native byte[] nativeStart(long handle, int windowFd, long size, long mostOutside, String driver, int socket, boolean[] outLate, boolean[] outOwn);
    private static native void nativeShow(long handle, Surface surface, int left, int top, float scale, float wantedHz, boolean same);
    private static native byte[] nativeResize(long handle, int w, int h, float hz);
    private static native byte[] nativeSecond(long handle, int w, int h);
    private static native void nativeShowSecond(long handle, Surface surface, int w, int h);
    private static native byte[] nativeSecondStats(long handle);
    private static native void nativeRefresh(long handle, float hz);
    private static native void nativeLend(long handle, int socket);
    private static native void nativeSpare(long handle, long bytes);
    private static native int nativeNext(long handle);
    private static native byte[] nativeStopped(long handle);
    private static native void nativeLeave(long handle);
    private static native byte[] nativeStats(long handle);
    private static native boolean nativeRecord(long handle, String folder);
    private static native void nativeInput(long handle);
    private static native boolean nativeStop(long handle);
    private static native void nativeFree(long handle);
}
